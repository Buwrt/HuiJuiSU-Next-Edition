#!/usr/bin/env python3
"""Self-contained regression tests for the native hsud repack command.

Usage:
  python3 core/root/native/tests/test_repack.py --tool /absolute/path/to/hsud

All inputs are synthetic, nonbootable fixtures. All writes stay in the newly
created --out directory (default: work/hui-root-continue-20261128/repack-tests-*).
No device, mount, signing key, existing firmware image or root framework is used.
Only the Python standard library is required.
"""

import argparse
import gzip
import hashlib
import json
import os
from pathlib import Path
import stat
import struct
import subprocess
import sys
import tempfile
import traceback
import zlib

PAGE = 4096
REPO = Path(__file__).resolve().parents[4]
SANITIZER_MARKERS = ("ERROR: AddressSanitizer", "SUMMARY: AddressSanitizer",
                     "UndefinedBehaviorSanitizer", "runtime error:", "LeakSanitizer")


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def aligned(data):
    return data + b"\0" * ((-len(data)) % PAGE)


def cpio(entries):
    """Create a newc archive independently from the native CPIO implementation."""
    output = bytearray()
    for ino, (name, mode, data) in enumerate(
            [*entries, ("TRAILER!!!", 0, b"")], 1):
        name_bytes = name.encode("utf-8") + b"\0"
        fields = (ino, mode, 0, 0, 1, 0, len(data), 0, 0, 0, 0, len(name_bytes), 0)
        output += b"070701" + "".join("%08x" % field for field in fields).encode("ascii")
        output += name_bytes
        output += b"\0" * ((-len(output)) % 4)
        output += data
        output += b"\0" * ((-len(output)) % 4)
    return bytes(output)


def parse_cpio(data):
    pos, entries = 0, {}
    while pos + 110 <= len(data):
        require(data[pos:pos + 6] == b"070701", "invalid newc magic")
        fields = [int(data[pos + 6 + i * 8:pos + 14 + i * 8], 16) for i in range(13)]
        size, namesize = fields[6], fields[11]
        require(namesize > 0, "empty newc name")
        name_start = pos + 110
        require(name_start + namesize <= len(data), "truncated newc name")
        name = data[name_start:name_start + namesize - 1].decode("utf-8")
        data_start = (name_start + namesize + 3) & ~3
        require(data_start + size <= len(data), "truncated newc data")
        pos = (data_start + size + 3) & ~3
        if name == "TRAILER!!!":
            return entries
        require(name not in entries, "duplicate fixture CPIO entry")
        entries[name] = {"mode": fields[1], "uid": fields[2], "gid": fields[3],
                         "data": data[data_start:data_start + size]}
    raise AssertionError("missing newc trailer")


def make_boot(version=4, ramdisk=None, kernel=b"", signature=b""):
    if ramdisk is None:
        ramdisk = gzip.compress(cpio(stock_entries()), mtime=0)
    header = bytearray(PAGE)
    header[:8] = b"ANDROID!"
    struct.pack_into("<4I", header, 8, len(kernel), len(ramdisk), 0x12345678,
                     1580 if version == 3 else 1584)
    struct.pack_into("<I", header, 40, version)
    command = b"hui.repack.regression=synthetic"
    header[44:44 + len(command)] = command
    if version == 4:
        struct.pack_into("<I", header, 1580, len(signature))
    return bytes(header) + aligned(kernel) + aligned(ramdisk) + aligned(signature)


def stock_entries():
    return [
        ("init", stat.S_IFREG | 0o750, b"SYNTHETIC-UNBOOTABLE-STOCK-INIT\n"),
        ("fstab.probe", stat.S_IFREG | 0o640,
         b"/dev/block/system /system ext4 ro wait,avb,fileencryption=aes-256-xts\n"),
        ("sepolicy", stat.S_IFREG | 0o600, b"OPAQUE-SYNTHETIC-POLICY\0\xff"),
    ]


def boot_parts(image):
    require(image[:8] == b"ANDROID!", "boot magic changed")
    kernel_size, ramdisk_size, os_version, header_size = struct.unpack_from("<4I", image, 8)
    version = struct.unpack_from("<I", image, 40)[0]
    ramdisk_at = PAGE + ((kernel_size + PAGE - 1) // PAGE) * PAGE
    require(ramdisk_at + ramdisk_size <= len(image), "declared ramdisk exceeds output")
    raw = image[ramdisk_at:ramdisk_at + ramdisk_size]
    if raw[:2] == b"\x1f\x8b":
        decoder = zlib.decompressobj(wbits=31)
        unpacked = decoder.decompress(raw) + decoder.flush()
        require(decoder.eof, "gzip did not reach end")
        require(not decoder.unused_data, "header ramdisk_size includes bytes past gzip stream")
    else:
        unpacked = raw
    return {
        "version": version, "header_size": header_size, "os_version": os_version,
        "kernel_size": kernel_size, "ramdisk_size": ramdisk_size,
        "kernel": image[PAGE:PAGE + kernel_size], "ramdisk": unpacked,
        "cmdline": image[44:1580],
        "signature_size": struct.unpack_from("<I", image, 1580)[0] if version == 4 else 0,
    }


def with_avb(base, offset=None, size=256, metadata_magic=b"AVB0"):
    """Append minimal AVB metadata and footer; never remove AVB from any input."""
    meta = bytearray(256)
    meta[:4] = metadata_magic
    struct.pack_into(">II", meta, 4, 1, 0)
    meta_at = len(aligned(base))
    data = aligned(base) + bytes(meta)
    # Keep metadata and footer separate to expose bad offsets/sizes reliably.
    data += b"\0" * 128
    footer = struct.pack(">4sIIQQQ28s", b"AVBf", 1, 0, len(base),
                         meta_at if offset is None else offset, size, b"\0" * 28)
    return data + footer


def fingerprint(path):
    info = path.stat()
    return {"sha256": sha(path.read_bytes()), "size": info.st_size,
            "mode": stat.S_IMODE(info.st_mode), "mtime_ns": info.st_mtime_ns,
            "device": info.st_dev, "inode": info.st_ino}


class Runner:
    def __init__(self, tool, out):
        self.tool, self.out = tool, out
        self.calls, self.results = [], []

    def invoke(self, args, cwd, expected=0):
        completed = subprocess.run([str(self.tool), *map(str, args)],
                                   cwd=cwd, stdin=subprocess.DEVNULL,
                                   capture_output=True, timeout=30)
        stdout = completed.stdout.decode("utf-8", errors="replace")
        stderr = completed.stderr.decode("utf-8", errors="replace")
        self.calls.append({"cwd": str(cwd.relative_to(self.out)), "args": list(map(str, args)),
                           "returncode": completed.returncode,
                           "stdout": stdout, "stderr": stderr})
        require(not any(marker in stdout + stderr for marker in SANITIZER_MARKERS),
                "sanitizer diagnostic: " + stderr)
        require(completed.returncode == expected,
                "unexpected exit %s (wanted %s): %s" %
                (completed.returncode, expected, stderr))
        return completed

    def case(self, name, operation):
        directory = self.out / name
        directory.mkdir()
        try:
            details = operation(directory)
            self.results.append({"name": name, "pass": True, "details": details})
            print("PASS", name, flush=True)
        except Exception as error:
            self.results.append({"name": name, "pass": False, "error": str(error),
                                 "traceback": traceback.format_exc()})
            print("FAIL", name, str(error), flush=True)

    def roundtrip(self, directory, version, modify):
        kernel = b"SYNTHETIC-NONBOOTABLE-KERNEL\n" * 240 if version == 3 else b""
        original_cpio = cpio(stock_entries())
        source_bytes = make_boot(version, gzip.compress(original_cpio, mtime=0), kernel)
        source = directory / "source.img"
        source.write_bytes(source_bytes)
        before = fingerprint(source)
        work = directory / "unpack"
        work.mkdir()
        self.invoke(["unpack", "-h", source], work)
        require((work / "ramdisk.cpio").read_bytes() == original_cpio,
                "native unpack changed fixture CPIO")
        expected = original_cpio
        if modify:
            large = b"".join(hashlib.sha256(struct.pack("<I", i)).digest()
                             for i in range(400))
            expected = cpio(stock_entries() + [("new-fixture-data", stat.S_IFREG | 0o640, large)])
            (work / "ramdisk.cpio").write_bytes(expected)
        target = directory / "output.img"
        self.invoke(["repack", source, target], work)
        require(fingerprint(source) == before, "source modified during repack")
        output = target.read_bytes()
        parts, old = boot_parts(output), boot_parts(source_bytes)
        require(parts["version"] == version, "header version changed")
        require(parts["header_size"] == (1580 if version == 3 else 1584),
                "wrong boot header_size")
        require(parts["kernel_size"] == len(kernel) and parts["kernel"] == kernel,
                "kernel size/content changed")
        require(parts["os_version"] == old["os_version"], "OS version changed")
        require(parts["cmdline"] == old["cmdline"], "command line changed")
        require(parts["signature_size"] == 0, "unexpected boot signature")
        require(parts["ramdisk"] == expected, "repacked ramdisk differs from expected content")
        require(parse_cpio(parts["ramdisk"]) == parse_cpio(expected), "CPIO content differs")
        if modify:
            require(parts["ramdisk_size"] > old["ramdisk_size"], "ramdisk header not updated")
            require(len(output) > len(source_bytes), "fixture did not exercise image growth")
        verify = directory / "verify"
        verify.mkdir()
        self.invoke(["unpack", "-h", target], verify)
        require((verify / "ramdisk.cpio").read_bytes() == expected,
                "native re-unpack differs from independent header/decompression check")
        return {"source_sha256": before["sha256"], "output_sha256": sha(output),
                "version": version, "source_bytes": len(source_bytes), "output_bytes": len(output),
                "old_ramdisk_bytes": old["ramdisk_size"], "new_ramdisk_bytes": parts["ramdisk_size"],
                "source_unchanged": True, "independent_header_and_cpio_check": True}

    def protected(self, directory, image, diagnostic="AVB/boot signature"):
        source = directory / "source.img"
        source.write_bytes(image)
        before = fingerprint(source)
        work = directory / "work"
        work.mkdir()
        # Both absent and pre-existing output must survive the same guard.
        absent = directory / "absent.img"
        done = self.invoke(["repack", source, absent], work, expected=1)
        require(not absent.exists(), "rejected repack created an output")
        require(diagnostic in done.stderr.decode(errors="replace"), "missing explicit refusal")
        require(fingerprint(source) == before, "guard changed source")
        existing = directory / "existing.img"
        existing.write_bytes(b"PREEXISTING-DESTINATION-MUST-SURVIVE\n")
        existing.chmod(0o600)
        target_before = fingerprint(existing)
        self.invoke(["repack", source, existing], work, expected=1)
        require(fingerprint(existing) == target_before, "rejected repack changed existing target")
        require(fingerprint(source) == before, "guard changed source")
        return {"source_unchanged": True, "absent_output_not_created": True,
                "existing_output_unchanged": True, "exit_codes": [1, 1]}

    def malformed(self, directory, image):
        source = directory / "source.img"
        source.write_bytes(image)
        before = fingerprint(source)
        work = directory / "work"
        work.mkdir()
        done = self.invoke(["unpack", "-h", source], work, expected=1)
        require("Invalid boot image:" in done.stderr.decode(errors="replace"),
                "missing explicit malformed-image error")
        require(not any(work.iterdir()), "invalid unpack wrote partial components")
        for existed in (False, True):
            target = directory / ("existing.img" if existed else "absent.img")
            if existed:
                target.write_bytes(b"EXISTING-OUTPUT-MUST-SURVIVE")
                target.chmod(0o600)
            old = fingerprint(target) if existed else None
            self.invoke(["repack", source, target], work, expected=1)
            require(fingerprint(target) == old if existed else not target.exists(),
                    "invalid repack changed/created output")
        require(fingerprint(source) == before, "malformed input was modified")
        return {"source_unchanged": True, "partial_unpack_not_created": True,
                "existing_output_unchanged": True, "absent_output_not_created": True}

    def decode_refused(self, directory, image, diagnostic):
        source = directory / "source.img"
        source.write_bytes(image)
        before = fingerprint(source)
        work = directory / "work"
        work.mkdir()
        done = self.invoke(["unpack", "-h", source], work, expected=1)
        require(diagnostic in done.stderr.decode(errors="replace"),
                "missing explicit decode refusal")
        require(not (work / "ramdisk.cpio").exists(),
                "failed decoder left a partial ramdisk")
        require(fingerprint(source) == before, "decode failure changed source")
        return {"source_unchanged": True, "partial_ramdisk_removed": True,
                "diagnostic": diagnostic}

    def layout(self, directory, image, expected_cpio):
        source = directory / "source.img"
        source.write_bytes(image)
        before = fingerprint(source)
        work = directory / "work"
        work.mkdir()
        self.invoke(["unpack", "-h", source], work)
        require((work / "ramdisk.cpio").read_bytes() == expected_cpio,
                "valid layout ramdisk differs")
        target = directory / "output.img"
        self.invoke(["repack", source, target], work)
        verify = directory / "verify"
        verify.mkdir()
        self.invoke(["unpack", "-h", target], verify)
        require((verify / "ramdisk.cpio").read_bytes() == expected_cpio,
                "layout roundtrip ramdisk differs")
        require(fingerprint(source) == before, "layout roundtrip changed source")
        return {"source_unchanged": True, "ramdisk_roundtrip": True}

    def alias(self, directory, alias_type):
        source = directory / "source.img"
        source.write_bytes(make_boot())
        before = fingerprint(source)
        target = source
        argument = source
        if alias_type == "hardlink":
            target = directory / "target-hardlink.img"
            os.link(source, target)
        elif alias_type == "symlink":
            target = directory / "target-symlink.img"
            target.symlink_to(source.name)
        elif alias_type == "source-symlink":
            argument = directory / "source-link.img"
            argument.symlink_to(source.name)
        elif alias_type == "relative-alias":
            target = directory / "work" / ".." / "source.img"
        work = directory / "work"
        work.mkdir()
        done = self.invoke(["repack", argument, target], work, expected=1)
        require("same image" in done.stderr.decode(errors="replace"), "missing alias refusal")
        require(fingerprint(source) == before, "alias repack changed source")
        require(fingerprint(target) == before, "alias target changed")
        if alias_type == "symlink":
            require(target.is_symlink() and os.readlink(target) == source.name,
                    "destination symlink replaced")
        return {"source_unchanged": True, "target_unchanged": True, "exit_code": 1}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tool", type=Path, required=True,
                        help="Linux x86-64 native hsud executable (ASan/UBSan build recommended)")
    parser.add_argument("--out", type=Path, help="New or empty directory for all fixture files and logs")
    args = parser.parse_args()
    tool = args.tool.resolve(strict=True)
    require(tool.is_file() and os.access(tool, os.X_OK), "tool is not executable")
    tool_data = tool.read_bytes()
    require(tool_data[:6] == b"\x7fELF\x02\x01" and
            struct.unpack_from("<H", tool_data, 18)[0] == 62,
            "tool must be a little-endian Linux x86-64 ELF")
    if args.out is None:
        base = REPO / "work/hui-root-continue-20261128"
        base.mkdir(parents=True, exist_ok=True)
        output = Path(tempfile.mkdtemp(prefix="repack-tests-", dir=base))
    else:
        output = args.out.resolve()
        output.mkdir(parents=True, exist_ok=True)
        require(not any(output.iterdir()), "--out must be empty")
    runner = Runner(tool, output)
    for version in (3, 4):
        for modify in (False, True):
            runner.case("unsigned-v%d-%s" % (version, "modified" if modify else "roundtrip"),
                        lambda directory, v=version, m=modify: runner.roundtrip(directory, v, m))
    base = make_boot()
    metadata_at = len(aligned(base))
    avb_variants = [
        ("valid", with_avb(base)),
        ("offset-zero", with_avb(base, offset=0)),
        ("offset-after-eof", with_avb(base, offset=len(base) + 100000)),
        ("offset-overflow", with_avb(base, offset=(1 << 64) - 16)),
        ("size-zero", with_avb(base, size=0)),
        ("size-small", with_avb(base, size=255)),
        ("size-after-eof", with_avb(base, size=100000)),
        ("size-overflow", with_avb(base, size=(1 << 64) - 1)),
        ("offset-into-footer", with_avb(base, offset=metadata_at + 256 + 128)),
        ("wrong-metadata-magic", with_avb(base, metadata_magic=b"NOPE")),
    ]
    for label, image in avb_variants:
        runner.case("avb-" + label,
                    lambda directory, data=image: runner.protected(directory, data))
    # Exercise an AVB footer on v3 as well as v4.
    runner.case("avb-v3-valid",
                lambda directory: runner.protected(directory, with_avb(make_boot(3))))
    for size in (32, PAGE):
        image = make_boot(4, signature=b"S" * size)
        runner.case("v4-signature-%d" % size,
                    lambda directory, data=image: runner.protected(directory, data))
    for kind in ("same-path", "hardlink", "symlink", "source-symlink", "relative-alias"):
        runner.case("alias-" + kind,
                    lambda directory, alias=kind: runner.alias(directory, alias))
    # Header/section spans must fail before any output is created. These
    # fixtures contain no executable kernel or init and never access a device.
    def changed(image, offset, value):
        data = bytearray(image)
        struct.pack_into("<I", data, offset, value)
        return bytes(data)

    minimal = make_boot()
    vendor = bytearray(PAGE)
    vendor[:8] = b"VNDRBOOT"
    struct.pack_into("<II", vendor, 8, 4, PAGE)
    raw_cpio = cpio(stock_entries())
    struct.pack_into("<I", vendor, 24, len(raw_cpio))
    struct.pack_into("<I", vendor, 2096, 2128)
    vendor_image = bytes(vendor) + aligned(raw_cpio)
    legacy = bytearray(PAGE)
    legacy[:8] = b"ANDROID!"
    struct.pack_into("<I", legacy, 16, len(raw_cpio))
    struct.pack_into("<I", legacy, 36, PAGE)
    legacy_image = bytes(legacy) + aligned(raw_cpio)
    malformed = [
        ("empty", b""),
        ("one-byte", b"A"),
        ("no-header", b"\0" * PAGE),
        ("magic-at-end", b"\0" * (PAGE - 3) + b"ANDROID!"),
        ("v4-magic-only", b"ANDROID!"),
        ("v4-version-only", minimal[:44]),
        ("v4-short-header", minimal[:1583]),
        ("v3-short-header", make_boot(3)[:1579]),
        ("v4-short-page", minimal[:1584]),
        ("v4-header-size-small", changed(minimal, 20, 1583)),
        ("v4-header-size-large", changed(minimal, 20, PAGE + 1)),
        ("v4-kernel-overflow", changed(minimal, 8, 0xffffffff)),
        ("v4-ramdisk-overflow", changed(minimal, 12, 0xffffffff)),
        ("v4-signature-overflow", changed(minimal, 1580, 0xffffffff)),
        ("v4-short-ramdisk", minimal[:PAGE + 8]),
        ("v4-short-padding", minimal[:-1]),
        ("legacy-zero-page", changed(legacy_image, 36, 0)),
        ("legacy-non-power-page", changed(legacy_image, 36, 513)),
        ("legacy-short-v1", changed(legacy_image, 40, 1)[:1632]),
        ("legacy-short-v2", changed(legacy_image, 40, 2)[:1648]),
        ("vendor-short-version", b"VNDRBOOT"),
        ("vendor-unknown-version", changed(vendor_image, 8, 5)),
        ("vendor-short-v4", vendor_image[:2127]),
        ("vendor-zero-page", changed(vendor_image, 12, 0)),
        ("vendor-non-power-page", changed(vendor_image, 12, 513)),
        ("vendor-ramdisk-overflow", changed(vendor_image, 24, 0xffffffff)),
        ("vendor-table-overflow", changed(vendor_image, 2112, 0xffffffff)),
        ("vendor-bootconfig-overflow", changed(vendor_image, 2124, 0xffffffff)),
        ("dhtb-wrapper-short", b"DHTB\1\0\0\0"),
        ("chromeos-wrapper-short", b"CHROMEOS"),
        ("blob-wrapper-short", b"-SIGNED-BY-SIGNBLOB-"),
        ("mtk-kernel-short", make_boot(kernel=b"\x88\x16\x88\x58")),
        ("mtk-ramdisk-short", make_boot(ramdisk=b"\x88\x16\x88\x58")),
    ]
    zimage = bytearray(256)
    zimage[36:40] = b"\x18\x28\x6f\x01"
    malformed += [
        ("zimage-header-short", make_boot(kernel=bytes(zimage[:40]))),
        ("zimage-reversed-extent", make_boot(kernel=changed(bytes(zimage), 40, 128))),
        ("zimage-large-extent", make_boot(kernel=changed(bytes(zimage), 44, 0xffffffff))),
    ]
    for label, image in malformed:
        runner.case("malformed-" + label,
                    lambda directory, data=image: runner.malformed(directory, data))
    valid_layouts = [
        ("legacy-v0", legacy_image),
        ("vendor-v4", vendor_image),
        ("vendor-v3", changed(changed(vendor_image, 8, 3), 2096, 2112)),
        ("v4-dtb-magic-at-kernel-end", make_boot(ramdisk=raw_cpio,
                                                kernel=b"X" * 63 + b"\xd0\x0d\xfe\xed")),
        ("v4-full-command-line", minimal[:44] + b"C" * 1536 + minimal[1580:]),
    ]
    for label, image in valid_layouts:
        runner.case("valid-layout-" + label,
                    lambda directory, data=image: runner.layout(directory, data, raw_cpio))
    # Compress incrementally so the test generator itself never allocates the
    # full 256 MiB payload. Native unpack must stop writing at its output cap.
    compressor = zlib.compressobj(level=1, wbits=31)
    chunks = []
    zero_chunk = b"\0" * (1024 * 1024)
    for _ in range(256):
        chunks.append(compressor.compress(zero_chunk))
    chunks.append(compressor.compress(b"X"))
    chunks.append(compressor.flush())
    runner.case("decode-output-limit",
                lambda directory: runner.decode_refused(
                    directory, make_boot(ramdisk=b"".join(chunks)),
                    "exceeds 256 MiB limit"))
    for label, compressed in [
            ("lz4-block-overflow", b"\x02\x21\x4c\x18" + struct.pack("<I", 0xffffffff)),
            ("lz4-frame-truncated", b"\x04\x22\x4d\x18")]:
        runner.case("decode-" + label,
                    lambda directory, data=compressed: runner.decode_refused(
                        directory, make_boot(ramdisk=data), "ramdisk"))
    member = gzip.compress(cpio(stock_entries()), mtime=0)
    checksum_bad = bytearray(member)
    checksum_bad[-8] ^= 0x80
    decode_invalid = [
        ("gzip-concatenated", member + gzip.compress(cpio([
            ("must-not-be-lost", stat.S_IFREG | 0o600, b"SECOND-MEMBER")]), mtime=0)),
        ("gzip-trailing-junk", member + b"TRAILING-MUST-NOT-BE-IGNORED"),
        ("gzip-trailing-zero", member + b"\0"),
        ("gzip-truncated-trailer", member[:-1]),
        ("gzip-missing-trailer", member[:-8]),
        ("gzip-truncated-deflate", member[:len(member) // 2]),
        ("gzip-wrong-checksum", bytes(checksum_bad)),
        ("gzip-header-only", member[:10]),
    ]
    for label, compressed in decode_invalid:
        runner.case("decode-" + label,
                    lambda directory, data=compressed: runner.decode_refused(
                        directory, make_boot(ramdisk=data), "ramdisk"))
    summary = {
        "tool": str(tool), "tool_sha256": sha(tool_data), "output": str(output),
        "total": len(runner.results), "passed": sum(r["pass"] for r in runner.results),
        "failed": sum(not r["pass"] for r in runner.results), "results": runner.results,
        "scope": "Synthetic offline fixtures only; no device, signing, policy or firmware-image changes.",
    }
    (output / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    (output / "calls.json").write_text(json.dumps(runner.calls, indent=2), encoding="utf-8")
    print(json.dumps({k: summary[k] for k in ("output", "total", "passed", "failed")}))
    return 1 if summary["failed"] else 0


if __name__ == "__main__":
    sys.exit(main())
