"""Branch preflight regressions run the real entry point without compiling kernels."""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "kernel/build_all_kmi.sh"
BRANCH = "android13-5.10"


class SourceBranchPreflightTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.repo = self.root / "manager"
        self.kernel = self.repo / "kernel"
        self.tree = self.root / "source"
        (self.kernel / "src").mkdir(parents=True)
        (self.tree / "include/config").mkdir(parents=True)
        shutil.copy2(SCRIPT, self.kernel / "build_all_kmi.sh")
        (self.kernel / "src/Makefile").write_text("obj-m += hui_all.o\n")
        (self.kernel / "src/hui_main.c").write_text("/* preflight fixture */\n")
        (self.kernel / "src/hui_root.c").write_text("/* Root fixture */\n")
        (self.kernel / "src/hui_root.h").write_text("/* internal fixture */\n")
        (self.repo / "core/root/uapi").mkdir(parents=True)
        (self.repo / "core/root/uapi/hui_root.h").write_text("/* UAPI fixture */\n")
        (self.tree / ".config").write_text("CONFIG_MODULES=y\n")
        (self.tree / "Module.symvers").write_text("0x1234 fixture vmlinux EXPORT_SYMBOL\n")
        (self.tree / "include/config/kernel.release").write_text("5.10.269-fixture\n")
        self.binary = self.root / "bin"
        self.binary.mkdir()
        self.build_marker = self.root / "make-was-called"
        make = self.binary / "make"
        make.write_text('#!/bin/sh\n: > "$BUILD_MARKER"\nexit 29\n')
        make.chmod(0o755)

    def config(self, text, name="build.config.constants"):
        (self.tree / name).write_text(text)

    def git_branch(self, directory, branch):
        subprocess.run(["git", "init", "--quiet", "--initial-branch", branch, str(directory)],
                       check=True, capture_output=True)

    def run_build(self, branch=BRANCH):
        env = os.environ.copy()
        key = "KMI_" + branch.upper().replace("-", "_").replace(".", "") + "_TREE"
        env.update({key: str(self.tree), "HUI_MODULE_OUTPUT": str(self.root / "outputs"),
                    "PATH": str(self.binary) + os.pathsep + env["PATH"],
                    "BUILD_MARKER": str(self.build_marker)})
        return subprocess.run(["bash", str(self.kernel / "build_all_kmi.sh"), branch],
                              env=env, text=True, capture_output=True)

    def assert_preflight(self, accepted, branch=BRANCH):
        result = self.run_build(branch)
        # The make stub deliberately fails. Reaching it proves acceptance; no
        # verifier, module binary or kernel source mutation is needed here.
        self.assertNotEqual(0, result.returncode)
        self.assertEqual(accepted, self.build_marker.exists(), result.stdout + result.stderr)
        self.assertEqual(accepted, "[build]" in result.stdout, result.stdout + result.stderr)
        return result

    def test_literal_branch_forms_reach_the_build(self):
        for value in (BRANCH, f'"{BRANCH}"', f"'{BRANCH}'"):
            with self.subTest(value=value):
                self.build_marker.unlink(missing_ok=True)
                self.config(f"BRANCH={value}\n")
                self.assert_preflight(True)

    def test_android12_branch_can_be_declared_in_common(self):
        self.config('BRANCH=android12-5.10\nKMI_GENERATION=9\n', "build.config.common")
        self.assert_preflight(True, "android12-5.10")

    def test_agreeing_constants_common_and_git_are_accepted(self):
        self.config(f'BRANCH={BRANCH}\n')
        self.config(f'  export BRANCH="{BRANCH}" # official target\n', "build.config.common")
        self.git_branch(self.tree, BRANCH)
        self.assert_preflight(True)

    def test_conflicting_config_declarations_are_rejected(self):
        self.config(f'BRANCH={BRANCH}\n')
        self.config('BRANCH=android12-5.10\n', "build.config.common")
        result = self.assert_preflight(False)
        self.assertIn("conflicting source branch metadata", result.stderr)

    def test_matching_git_cannot_override_conflicting_config(self):
        self.git_branch(self.tree, BRANCH)
        self.config('BRANCH=android12-5.10\n')
        self.assert_preflight(False)

    def test_matching_config_cannot_override_conflicting_git(self):
        self.git_branch(self.tree, "android12-5.10")
        self.config(f'BRANCH={BRANCH}\n')
        self.assert_preflight(False)

    def test_source_git_branch_alone_can_prove_target(self):
        self.git_branch(self.tree, BRANCH)
        self.assert_preflight(True)

    def test_outer_git_branch_is_not_source_provenance(self):
        self.git_branch(self.root, BRANCH)
        result = self.assert_preflight(False)
        self.assertIn("does not prove requested KMI", result.stderr)

    def test_outer_conflicting_git_branch_does_not_override_source_config(self):
        self.git_branch(self.root, "manager-development")
        self.config(f'BRANCH={BRANCH}\n')
        self.assert_preflight(True)

    def test_self_reported_provenance_without_branch_remains_insufficient(self):
        (self.tree / "provenance.json").write_text('{"branch": "android13-5.10"}\n')
        self.assert_preflight(False)

    def test_dynamic_assignment_is_rejected_without_execution(self):
        self.git_branch(self.tree, BRANCH)
        marker = self.root / "must-not-execute"
        self.config(f'BRANCH=$(touch {marker})\n')
        result = self.assert_preflight(False)
        self.assertIn("nonliteral BRANCH", result.stderr)
        self.assertFalse(marker.exists())

    def test_other_config_shell_statements_are_never_executed(self):
        marker = self.root / "must-not-execute"
        self.config(f'BRANCH={BRANCH}\ntouch {marker}\n')
        self.assert_preflight(True)
        self.assertFalse(marker.exists())

    def render_manifest(self):
        # Execute the actual embedded manifest writer in isolation, without
        # inventing a module or replacing the ELF verifier in a build.
        source = SCRIPT.read_text()
        start = source.index("import hashlib, json, re, subprocess, sys\n")
        end = source.index("\nPY\n", start)
        manifest = self.root / "manifest.json"
        manifest.write_text('{"modules": [{"file": "fixture.ko"}]}\n')
        subprocess.run([sys.executable, "-", str(manifest), str(self.tree), str(self.tree),
                        "hui_android13_5.10.ko", str(self.kernel / "src/hui_main.c"),
                        str(self.kernel / "src/hui_root.c"), str(self.kernel / "src/hui_root.h"),
                        str(self.repo / "core/root/uapi/hui_root.h")],
                       input=source[start:end], text=True, capture_output=True, check=True)
        return json.loads(manifest.read_text())

    def commit_fixture(self, directory):
        subprocess.run(["git", "-C", str(directory), "-c", "user.name=Fixture",
                        "-c", "user.email=fixture@example.invalid", "commit", "--quiet",
                        "--allow-empty", "-m", "fixture"], check=True, capture_output=True)
        return subprocess.check_output(["git", "-C", str(directory), "rev-parse", "HEAD"],
                                       text=True).strip()

    def test_manifest_does_not_inherit_outer_repository_commit(self):
        self.git_branch(self.root, BRANCH)
        self.commit_fixture(self.root)
        self.assertIsNone(self.render_manifest()["target_source_commit"])

    def test_manifest_records_the_actual_source_repository_commit(self):
        self.git_branch(self.tree, BRANCH)
        commit = self.commit_fixture(self.tree)
        self.assertEqual(commit, self.render_manifest()["target_source_commit"])

    def test_shell_suffix_cannot_smuggle_a_literal_branch(self):
        marker = self.root / "must-not-execute"
        self.config(f'BRANCH={BRANCH}; touch {marker}\n')
        self.assert_preflight(False)
        self.assertFalse(marker.exists())


if __name__ == "__main__":
    unittest.main()
