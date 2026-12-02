#!/usr/bin/env python3
"""Negative CLI tests: no HUI device, module load or privilege grant is used."""
import errno
import json
import os
import pathlib
import subprocess
import sys
import tempfile
import unittest

BINARY = str(pathlib.Path(sys.argv.pop(1)).resolve()) if len(sys.argv) > 1 else ""

class HelperNegativeTests(unittest.TestCase):
    def run_helper(self, *arguments, pass_fds=()):
        result = subprocess.run([BINARY, *arguments], capture_output=True, text=True,
                                pass_fds=pass_fds, timeout=3, check=False)
        self.assertNotIn('"event":"grant_verified"', result.stderr)
        return result

    def failure(self, result, code, stage, error):
        self.assertEqual(result.returncode, code, result.stderr)
        self.assertEqual(result.stdout, "")
        lines = [json.loads(line) for line in result.stderr.splitlines() if line.startswith("{")]
        self.assertTrue(lines, result.stderr)
        self.assertEqual(lines[-1]["stage"], stage)
        self.assertEqual(lines[-1]["errno"], error)
        self.assertIs(lines[-1]["ok"], False)
        self.assertIs(lines[-1]["android_ready"], False)

    def test_help_is_non_elevating(self):
        self.assertEqual(self.run_helper("--help").returncode, 0)

    def test_malformed_fds(self):
        for value in ("", "-1", "+3", "2", "2147483648", "3x", "3\n"):
            with self.subTest(value=value):
                self.failure(self.run_helper("--fd=" + value, "info"), 2, "fd_argument", errno.EINVAL)

    def test_invalid_uids(self):
        for value in ("0", "9999", "-10002", "+10002", "2147483648", "10002x"):
            with self.subTest(value=value):
                self.failure(self.run_helper("policy-get", value), 2, "uid_argument", errno.EINVAL)

    def test_policy_does_not_accept_arbitrary_strings(self):
        self.failure(self.run_helper("policy-set", "10002", "yes"), 2, "policy_argument", errno.EINVAL)

    def test_no_self_bootstrap_command(self):
        self.failure(self.run_helper("bootstrap", "10001"), 2, "arguments", errno.EINVAL)

    def test_relative_exec_is_refused_before_transport(self):
        self.failure(self.run_helper("grant-exec", "--", "id"), 2, "arguments", errno.EINVAL)

    def test_extra_query_arguments(self):
        self.failure(self.run_helper("info", "unexpected"), 2, "arguments", errno.EINVAL)

    def test_closed_fd(self):
        self.failure(self.run_helper("--fd=99999999", "state"), 3, "transport_or_identity", errno.EBADF)

    def test_regular_file_cannot_impersonate_device(self):
        with tempfile.TemporaryFile() as source:
            fd = source.fileno()
            self.failure(self.run_helper("--fd=" + str(fd), "info", pass_fds=(fd,)),
                         3, "transport_or_identity", errno.ENOTTY)

    def test_other_character_device_is_not_hui(self):
        fd = os.open("/dev/null", os.O_RDWR)
        try:
            self.failure(self.run_helper("--fd=" + str(fd), "info", pass_fds=(fd,)),
                         3, "transport_or_identity", errno.ENOTTY)
        finally:
            os.close(fd)

if __name__ == "__main__":
    if not BINARY:
        raise SystemExit("Usage: test_cli.py HOST_HELPER_BINARY")
    unittest.main()
