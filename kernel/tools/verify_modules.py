#!/usr/bin/env python3
"""Validate HUI ELF/ABI metadata without executing a target binary.

Does not assert device compatibility: the target kernel must also match its
symbol CRCs, config, toolchain and signing policy. No flags bypass these checks.
"""
import argparse
import hashlib
import json
import re
import struct
import sys
from pathlib import Path

BRANCHES = (
    "android12-5.10", "android13-5.10", "android13-5.15", "android14-5.15",
    "android14-6.1", "android15-6.6", "android16-6.12", "android17-6.18",
)


def asset_name(branch):
    return "hui_" + branch.replace("-", "_") + ".ko"


def sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def version_entries(basic, extended_crcs, extended_names):
    """Decode the actual symbol/CRC pairs for both Linux modversion formats."""
    entries = {}

    def add(name, crc):
        if not name or not crc:
            raise ValueError("empty symbol name or zero symbol CRC")
        if name in entries and entries[name] != crc:
            raise ValueError("conflicting symbol CRC: " + name)
        entries[name] = crc

    if len(basic) % 64:
        raise ValueError("invalid AArch64 __versions entry size")
    for at in range(0, len(basic), 64):
        encoded = basic[at + 8:at + 64]
        if b"\0" not in encoded:
            raise ValueError("unterminated __versions symbol name")
        add(encoded.split(b"\0", 1)[0].decode("ascii"),
            struct.unpack_from("<Q", basic, at)[0])
    if bool(extended_crcs) != bool(extended_names):
        raise ValueError("extended symbol CRC/name table is incomplete")
    if extended_crcs:
        if len(extended_crcs) % 4 or not extended_names.endswith(b"\0"):
            raise ValueError("invalid extended symbol CRC/name table")
        names = extended_names.split(b"\0")
        # The generated C string has an explicit NUL after each name plus its
        # implicit final string terminator. ELF padding may add further NULs.
        while names and not names[-1]:
            names.pop()
        if len(names) != len(extended_crcs) // 4:
            raise ValueError("extended symbol CRC/name count differs")
        for at, name in enumerate(names):
            add(name.decode("ascii"), struct.unpack_from("<I", extended_crcs, at * 4)[0])
    return entries


def inspect_module(path, branch=None, symvers=None, kernel_release=None, allow_development_root=False):
    path = Path(path)
    result = {"file": path.name, "branch": branch, "errors": []}
    try:
        raw = path.read_bytes()
        result.update(bytes=len(raw), sha256=hashlib.sha256(raw).hexdigest())
        if len(raw) < 64 or raw[:6] != b"\x7fELF\x02\x01":
            raise ValueError("expected an ELF64 little-endian module")
        kind, machine = struct.unpack_from("<HH", raw, 16)
        if (kind, machine) != (1, 183):
            raise ValueError("expected ET_REL AArch64, not an executable or another architecture")
        shoff = struct.unpack_from("<Q", raw, 40)[0]
        shentsize, shnum, shstrndx = struct.unpack_from("<HHH", raw, 58)
        if shentsize != 64 or not 0 < shstrndx < shnum or shoff + shnum * 64 > len(raw):
            raise ValueError("invalid ELF section table")
        headers = [struct.unpack_from("<IIQQQQIIQQ", raw, shoff + i * 64) for i in range(shnum)]

        def section_data(index):
            h = headers[index]
            if h[1] == 8:  # SHT_NOBITS has no file payload
                return b""
            if h[4] + h[5] > len(raw):
                raise ValueError("ELF section exceeds the file bounds")
            return raw[h[4]:h[4] + h[5]]

        def cstring(blob, offset):
            if offset >= len(blob):
                raise ValueError("invalid ELF string offset")
            end = blob.find(b"\0", offset)
            if end < 0:
                raise ValueError("unterminated ELF string")
            return blob[offset:end].decode("utf-8", "replace")

        def string_table(index):
            if not 0 < index < shnum or headers[index][1] != 3:  # SHT_STRTAB
                raise ValueError("invalid ELF string table link or type")
            data = section_data(index)
            if not data or data[0] != 0 or data[-1] != 0:
                raise ValueError("invalid ELF string table contents")
            return data

        names = string_table(shstrndx)
        sections = {cstring(names, h[0]): i for i, h in enumerate(headers)}
        if ".modinfo" not in sections:
            raise ValueError("missing .modinfo")
        for required in (".text", ".gnu.linkonce.this_module"):
            if required not in sections or not section_data(sections[required]):
                raise ValueError("missing nonempty kernel module section " + required)
        metadata = {}
        for item in section_data(sections[".modinfo"]).split(b"\0"):
            if b"=" in item:
                key, value = item.split(b"=", 1)
                metadata[key.decode("ascii", "replace")] = value.decode("utf-8", "replace")
        vermagic = metadata.get("vermagic", "")
        release = vermagic.split(" ")[0]
        result.update(vermagic=vermagic, kernel_release=release,
                      mode=metadata.get("hui_mode"), protocol=metadata.get("hui_protocol"),
                      capabilities=metadata.get("hui_capabilities"),
                      root_provider=metadata.get("hui_root_provider", "unknown"),
                      target_kmi=metadata.get("hui_target_kmi", "unspecified"),
                      module_name=metadata.get("name", "unknown"))
        if not release or not re.match(r"^\d+\.\d+\.\d+", release):
            result["errors"].append("missing or malformed kernel release in vermagic")
        if branch and not release.startswith(branch.split("-", 1)[1] + "."):
            result["errors"].append("vermagic does not match branch Linux family")
        if kernel_release and release != kernel_release:
            result["errors"].append("vermagic does not match exact prepared kernel release")
        if branch and metadata.get("hui_target_kmi") != branch:
            result["errors"].append("compiled HUI target KMI does not match requested branch")
        development_root = metadata.get("hui_root_provider") == "hui-root-dev"
        if development_root and allow_development_root:
            if (metadata.get("hui_mode") != "HUI" or metadata.get("hui_protocol") != "2" or
                    metadata.get("hui_root_abi") != "2" or
                    metadata.get("hui_root_development") != "1" or
                    metadata.get("hui_capabilities") != "status,affinity,root_dev"):
                result["errors"].append("incomplete HUI development Root capability metadata")
            result["development_root"] = True
            result["android_confinement_supported"] = False
        else:
            if metadata.get("hui_mode") != "HUI" or metadata.get("hui_protocol") != "1":
                result["errors"].append("not a rebuilt HUI protocol v1 module")
            if metadata.get("hui_root_provider") != "none":
                result["errors"].append("missing honest root-provider capability metadata")
        versions = sections.get("__versions")
        ext_versions = sections.get("__version_ext_crcs")
        version_data = section_data(versions) if versions is not None else b""
        extended_data = section_data(ext_versions) if ext_versions is not None else b""
        if "modversions" in vermagic and not version_data and not extended_data:
            result["errors"].append("MODVERSIONS module has no symbol CRC section")
        ext_names = sections.get("__version_ext_names")
        name_data = section_data(ext_names) if ext_names is not None else b""
        versioned = version_entries(version_data, extended_data, name_data)
        if versioned:
            result["versioned_symbols"] = len(versioned)
        # The kernel loader requires exactly one symbol table, even when a
        # stripped file still has plausible .modinfo and symbol CRC sections.
        symbol_tables = [i for i, h in enumerate(headers) if h[1] == 2]  # SHT_SYMTAB
        if len(symbol_tables) != 1:
            raise ValueError("expected exactly one ELF symbol table (SHT_SYMTAB)")
        index = symbol_tables[0]
        header = headers[index]
        symbols, strings = section_data(index), string_table(header[6])
        if header[9] != 24 or not symbols or len(symbols) % 24:
            raise ValueError("invalid ELF symbol table entry size or length")
        if not 0 < header[7] <= len(symbols) // 24:
            raise ValueError("invalid ELF symbol table local-symbol boundary")
        if symbols[:24] != bytes(24):
            raise ValueError("invalid ELF symbol table null entry")
        imports = []
        for at in range(0, len(symbols), 24):
            name, info, other, ndx, value, size = struct.unpack_from("<IBBHQQ", symbols, at)
            symbol_name = cstring(strings, name)
            if name and ndx == 0 and info >> 4 != 2:  # undefined, excluding STB_WEAK
                imports.append(symbol_name)
        result["undefined_symbols"] = sorted(set(imports))
        if "modversions" in vermagic:
            unversioned = sorted(set(imports) - versioned.keys())
            if unversioned:
                result["errors"].append("imported symbols missing CRCs: " + ", ".join(unversioned))
        if symvers:
            exports = {}
            for line in Path(symvers).read_text().splitlines():
                columns = line.split()
                if len(columns) >= 2:
                    exports[columns[1]] = int(columns[0], 16)
            missing = sorted(set(imports) - exports.keys())
            if missing:
                result["errors"].append("symbols not exported by target: " + ", ".join(missing))
            for symbol, crc in versioned.items():
                if symbol not in exports:
                    result["errors"].append("versioned symbol not exported by target: " + symbol)
                elif crc != exports[symbol]:
                    result["errors"].append("symbol CRC mismatch: " + symbol)
            result["symvers_sha256"] = sha256(symvers)
    except (OSError, ValueError, UnicodeError, struct.error) as error:
        result["errors"].append(str(error))
    result["valid"] = not result["errors"]
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--assets", type=Path, help="validate the eight APK assets")
    source.add_argument("--module", type=Path, help="validate one freshly built module")
    parser.add_argument("--branch", choices=BRANCHES)
    parser.add_argument("--symvers", type=Path, help="exact target exported symbols and CRCs")
    parser.add_argument("--kernel-release", help="exact target include/config/kernel.release value")
    parser.add_argument("--allow-development-root", action="store_true",
                        help="allow explicitly marked development Root for --module only")
    parser.add_argument("--write-manifest", type=Path)
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()
    if args.allow_development_root and not args.module:
        parser.error("--allow-development-root is only valid with --module; APK assets remain protocol 1")
    if args.module and not args.branch:
        parser.error("--module requires --branch")
    if args.assets:
        modules = [inspect_module(args.assets / asset_name(b), b) for b in BRANCHES]
        groups = {}
        for module in modules:
            if module.get("sha256"):
                groups.setdefault(module["sha256"], []).append(module)
        for group in groups.values():
            if len(group) > 1:
                for module in group:
                    module["errors"].append("identical binary relabelled across branches: " + ", ".join(m["branch"] for m in group))
                    module["valid"] = False
    else:
        modules = [inspect_module(args.module, args.branch, args.symvers, args.kernel_release,
                                  args.allow_development_root)]
    report = {"schema": 1, "mode": "HUI", "device_verified": False,
              "compatibility": "Exact target release, symbol CRCs, config and signing policy required; Android version alone is insufficient.",
              "valid": all(m["valid"] for m in modules), "modules": modules}
    if args.write_manifest:
        args.write_manifest.parent.mkdir(parents=True, exist_ok=True)
        args.write_manifest.write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n")
    if args.json:
        print(json.dumps(report, indent=2, ensure_ascii=False))
    else:
        for module in modules:
            print(("OK " if module["valid"] else "FAIL ") + module["file"] + " " + module.get("kernel_release", ""))
            for error in module["errors"]:
                print("  " + error)
    return 0 if report["valid"] else 1


if __name__ == "__main__":
    sys.exit(main())
