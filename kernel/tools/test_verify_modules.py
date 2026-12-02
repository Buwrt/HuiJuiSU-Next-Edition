"""Regression checks use the real rebuilt HUI ELF as an inert byte fixture."""
import shutil
import struct
import subprocess
import tempfile
import unittest
from pathlib import Path
from verify_modules import inspect_module, version_entries

ROOT = Path(__file__).resolve().parents[2]
FIXTURE = ROOT / "app/src/main/assets/exploit/hui_android16_6.12.ko"


class ModuleVerificationTests(unittest.TestCase):
    def inspect_bytes(self, data, **kwargs):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "candidate.ko"
            path.write_bytes(data)
            return inspect_module(path, "android16-6.12", **kwargs)

    def test_real_rebuilt_module_has_honest_capabilities(self):
        result = inspect_module(FIXTURE, "android16-6.12")
        self.assertTrue(result["valid"], result["errors"])
        self.assertEqual("HUI", result["mode"])
        self.assertEqual("none", result["root_provider"])
        self.assertGreater(result["versioned_symbols"], 0)

    def test_filename_is_insufficient_to_identify_module(self):
        result = self.inspect_bytes(b"vermagic=6.12.52-android16\0hui_mode=HUI\0" * 20)
        self.assertFalse(result["valid"])

    def test_truncated_elf_is_rejected_without_exception(self):
        raw = FIXTURE.read_bytes()
        for size in (0, 6, 63, 64, 1024, len(raw) - 1):
            with self.subTest(size=size):
                self.assertFalse(self.inspect_bytes(raw[:size])["valid"])

    def test_wrong_architecture_is_rejected(self):
        raw = bytearray(FIXTURE.read_bytes())
        struct.pack_into("<H", raw, 18, 62)  # x86_64
        self.assertFalse(self.inspect_bytes(raw)["valid"])

    def symbol_table_fixture(self):
        raw = bytearray(FIXTURE.read_bytes())
        section_start = struct.unpack_from("<Q", raw, 40)[0]
        section_count = struct.unpack_from("<H", raw, 60)[0]
        symbol_header = next(section_start + i * 64 for i in range(section_count)
                             if struct.unpack_from("<I", raw, section_start + i * 64 + 4)[0] == 2)
        return raw, section_start, section_count, symbol_header

    def test_strip_all_module_is_rejected(self):
        strip = shutil.which("llvm-strip") or shutil.which("llvm-strip-21")
        if not strip:
            self.skipTest("llvm-strip is unavailable; byte-fixture structure regressions still run")
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / "stripped.ko"
            shutil.copy2(FIXTURE, target)
            subprocess.run([strip, "--strip-all", str(target)], check=True, capture_output=True)
            result = inspect_module(target, "android16-6.12")
            self.assertFalse(result["valid"])
            self.assertIn("expected exactly one ELF symbol table (SHT_SYMTAB)", result["errors"])

    def test_missing_or_duplicate_symbol_tables_are_rejected(self):
        for duplicate in (False, True):
            with self.subTest(duplicate=duplicate):
                raw, start, count, sym = self.symbol_table_fixture()
                if duplicate:
                    other = next(start + i * 64 for i in range(1, count)
                                 if start + i * 64 != sym)
                    struct.pack_into("<I", raw, other + 4, 2)
                else:
                    struct.pack_into("<I", raw, sym + 4, 1)
                result = self.inspect_bytes(raw)
                self.assertFalse(result["valid"])
                self.assertIn("expected exactly one ELF symbol table (SHT_SYMTAB)", result["errors"])

    def test_empty_or_partial_symbol_tables_are_rejected(self):
        for size in (0, 23, 25):
            with self.subTest(size=size):
                raw, _, _, sym = self.symbol_table_fixture()
                struct.pack_into("<Q", raw, sym + 32, size)
                result = self.inspect_bytes(raw)
                self.assertFalse(result["valid"])
                self.assertIn("invalid ELF symbol table entry size or length", result["errors"])

    def test_symbol_table_link_must_identify_a_string_table(self):
        raw, start, count, sym = self.symbol_table_fixture()
        for link in (0, count, (sym - start) // 64):
            with self.subTest(link=link):
                candidate = bytearray(raw)
                struct.pack_into("<I", candidate, sym + 40, link)
                result = self.inspect_bytes(candidate)
                self.assertFalse(result["valid"])
                self.assertIn("invalid ELF string table link or type", result["errors"])

    def test_symbol_string_table_requires_nonempty_terminated_contents(self):
        for mutation in ("empty", "first-byte", "last-byte"):
            with self.subTest(mutation=mutation):
                raw, start, _, sym = self.symbol_table_fixture()
                link = struct.unpack_from("<I", raw, sym + 40)[0]
                header = start + link * 64
                offset, length = struct.unpack_from("<QQ", raw, header + 24)
                if mutation == "empty":
                    struct.pack_into("<Q", raw, header + 32, 0)
                else:
                    raw[offset if mutation == "first-byte" else offset + length - 1] = 65
                result = self.inspect_bytes(raw)
                self.assertFalse(result["valid"])
                self.assertIn("invalid ELF string table contents", result["errors"])

    def test_symbol_entry_layout_and_null_entry_are_validated(self):
        for mutation in ("entry-size", "local-boundary", "null-entry"):
            with self.subTest(mutation=mutation):
                raw, _, _, sym = self.symbol_table_fixture()
                if mutation == "entry-size":
                    struct.pack_into("<Q", raw, sym + 56, 16)
                elif mutation == "local-boundary":
                    struct.pack_into("<I", raw, sym + 44, 0xffffffff)
                else:
                    offset = struct.unpack_from("<Q", raw, sym + 24)[0]
                    raw[offset + 8] = 1
                result = self.inspect_bytes(raw)
                self.assertFalse(result["valid"])
                self.assertTrue(any("invalid ELF symbol table" in e for e in result["errors"]))

    def test_defined_symbol_name_offsets_are_also_validated(self):
        raw, start, _, sym = self.symbol_table_fixture()
        offset = struct.unpack_from("<Q", raw, sym + 24)[0]
        link = struct.unpack_from("<I", raw, sym + 40)[0]
        string_size = struct.unpack_from("<Q", raw, start + link * 64 + 32)[0]
        # A defined/local symbol used to bypass all string-offset checks.
        struct.pack_into("<I", raw, offset + 24, string_size)
        result = self.inspect_bytes(raw)
        self.assertFalse(result["valid"])
        self.assertIn("invalid ELF string offset", result["errors"])

    def test_exact_kernel_release_is_required_when_supplied(self):
        result = inspect_module(FIXTURE, "android16-6.12", kernel_release="6.12.52-other-kernel")
        self.assertFalse(result["valid"])
        self.assertIn("vermagic does not match exact prepared kernel release", result["errors"])

    def test_exported_symbol_absence_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            symvers = Path(directory) / "Module.symvers"
            symvers.write_text("0x12345678 fake_export vmlinux EXPORT_SYMBOL\n")
            result = inspect_module(FIXTURE, "android16-6.12", symvers=symvers)
            self.assertFalse(result["valid"])
            self.assertTrue(any("not exported" in e for e in result["errors"]))

    def test_extended_modversions_preserves_names_and_crcs(self):
        names = b"a_very_long_export_name\0another_export\0\0"
        crcs = struct.pack("<II", 0x12345678, 0x87654321)
        self.assertEqual({"a_very_long_export_name": 0x12345678,
                          "another_export": 0x87654321}, version_entries(b"", crcs, names))

    def test_extended_modversions_rejects_incomplete_or_zero_tables(self):
        for crcs, names in [(b"\1\0\0\0", b""),
                             (b"", b"symbol\0"),
                             (b"\1\0\0\0", b"symbol"),
                             (struct.pack("<II", 1, 2), b"symbol\0"),
                             (struct.pack("<I", 0), b"symbol\0")]:
            with self.subTest(crcs=crcs, names=names), self.assertRaises(ValueError):
                version_entries(b"", crcs, names)

    def test_modversions_rejects_conflicting_crc_in_other_format(self):
        basic = struct.pack("<Q", 0x1234) + b"symbol\0".ljust(56, b"\0")
        with self.assertRaisesRegex(ValueError, "conflicting"):
            version_entries(basic, struct.pack("<I", 0x5678), b"symbol\0")

    def test_same_linux_family_is_not_a_different_android_target(self):
        # Family checks alone cannot establish KMI provenance. Assets audit also
        # rejects duplicate binary relabelling; exact device release remains required.
        result = inspect_module(FIXTURE, "android15-6.6")
        self.assertFalse(result["valid"])


if __name__ == "__main__":
    unittest.main()
