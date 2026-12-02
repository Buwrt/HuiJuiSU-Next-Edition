"""Regression coverage for matrix replacement without stale APK candidates."""
import json
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from package_modules import publish_managed
from verify_modules import asset_name

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets/exploit"
SCRIPT = ROOT / "kernel/tools/package_modules.py"
BRANCHES = ("android16-6.12", "android17-6.18")


class MatrixPackagingTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.source, self.output = self.root / "source", self.root / "output"
        for branch in BRANCHES:
            destination = self.source / branch
            destination.mkdir(parents=True)
            name = asset_name(branch)
            for filename in (name, name + ".json"):
                shutil.copy2(ASSETS / filename, destination / filename)

    def package(self, branches=BRANCHES):
        return subprocess.run([sys.executable, str(SCRIPT), "--source", str(self.source),
                               "--output", str(self.output), "--branches", *branches],
                              text=True, capture_output=True)

    def snapshot(self):
        return {str(path.relative_to(self.output)): path.read_bytes()
                for path in self.output.rglob("*") if path.is_file()}

    def test_smaller_subset_removes_previously_packaged_module_and_sidecar(self):
        self.assertEqual(0, self.package().returncode)
        result = self.package(BRANCHES[:1])
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual([asset_name(BRANCHES[0])],
                         sorted(path.name for path in self.output.glob("*.ko")))
        self.assertFalse((self.output / (asset_name(BRANCHES[1]) + ".json")).exists())
        index = json.loads((self.output / "hui_modules.json").read_text())
        self.assertEqual([asset_name(BRANCHES[0])], [m["file"] for m in index["modules"]])
        self.assertIn(BRANCHES[1], index["missing_targets"])
        self.assertFalse(index["complete_matrix"])
        self.assertNotIn(asset_name(BRANCHES[1]), (self.output / "SHA256SUMS").read_text())

    def test_unmanaged_assets_and_directories_are_preserved(self):
        self.assertEqual(0, self.package().returncode)
        unrelated = {"hsud_cli": b"native helper", "custom.ko": b"vendor artifact",
                     "hui_android17_6.18.ko.bak": b"manual backup",
                     "nested/data.bin": b"keep nested file"}
        for name, contents in unrelated.items():
            target = self.output / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(contents)
        self.assertEqual(0, self.package(BRANCHES[:1]).returncode)
        for name, contents in unrelated.items():
            self.assertEqual(contents, (self.output / name).read_bytes())

    def test_invalid_input_preserves_entire_previous_directory(self):
        self.assertEqual(0, self.package().returncode)
        before = self.snapshot()
        (self.source / BRANCHES[0] / asset_name(BRANCHES[0])).write_bytes(b"bad ELF")
        result = self.package(BRANCHES[:1])
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(before, self.snapshot())
        self.assertFalse(any(p.name.startswith(".hui-") for p in self.output.iterdir()))

    def test_stale_provenance_preserves_entire_previous_directory(self):
        self.assertEqual(0, self.package().returncode)
        before = self.snapshot()
        path = self.source / BRANCHES[0] / (asset_name(BRANCHES[0]) + ".json")
        manifest = json.loads(path.read_text())
        manifest["modules"][0]["sha256"] = "0" * 64
        path.write_text(json.dumps(manifest))
        self.assertNotEqual(0, self.package(BRANCHES[:1]).returncode)
        self.assertEqual(before, self.snapshot())

    def test_publish_error_restores_previous_managed_and_unmanaged_files(self):
        self.assertEqual(0, self.package().returncode)
        (self.output / "hsud_cli").write_bytes(b"untouched helper")
        before = self.snapshot()
        staged = self.root / "staged"
        staged.mkdir()
        (staged / "SHA256SUMS").write_text("new checksums")
        (staged / "hui_modules.json").write_text("new index")
        original_replace = Path.replace

        def fail_second_publish(path, target):
            if path == staged / "hui_modules.json":
                raise OSError("injected publish failure")
            return original_replace(path, target)

        with patch.object(Path, "replace", fail_second_publish):
            with self.assertRaisesRegex(OSError, "injected publish failure"):
                publish_managed(self.output, staged)
        self.assertEqual(before, self.snapshot())
        self.assertFalse(any(p.name.startswith(".hui-") for p in self.output.iterdir()))

    def test_managed_directory_collision_is_rejected_before_mutation(self):
        self.assertEqual(0, self.package().returncode)
        collision = self.output / asset_name("android12-5.10")
        collision.mkdir()
        (collision / "keep.txt").write_text("not a module file")
        before = self.snapshot()
        result = self.package(BRANCHES[:1])
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(before, self.snapshot())
        self.assertTrue(collision.is_dir())


if __name__ == "__main__":
    unittest.main()
