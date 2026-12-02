"""Downloader checks do not use the network or large real source archives."""
import gzip
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import prepare_official_kits as kits


class DownloadVerificationTests(unittest.TestCase):
    def test_truncated_gzip_is_not_a_complete_artifact(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'Image.gz'
            path.write_bytes(gzip.compress(bytes(range(256)) * 1000)[:-6])
            with self.assertRaises((EOFError, OSError)):
                kits.validate(path)

    def test_small_toolchain_artifact_is_validated_and_reused(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'toolchain_version'
            path.write_text('r487747c\n')
            with patch.object(kits.urllib.request, 'urlopen') as request:
                self.assertEqual(path, kits.fetch('https://invalid.test', path, attempts=1))
                request.assert_not_called()

    def test_failed_transfer_cannot_publish_artifact(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'Image.gz'
            with patch.object(kits.urllib.request, 'urlopen', side_effect=OSError('offline')):
                with self.assertRaises(RuntimeError):
                    kits.fetch('https://invalid.test', path, attempts=1)
            self.assertFalse(path.exists())

    def test_missing_source_is_partial_and_recorded_as_required_failure(self):
        page = ('<tr><td>https://ci.android.com/builds/submitted/123/kernel_aarch64/latest</td>'
                '<td>https://android.googlesource.com/kernel/common/+/refs/tags/android-test</td></tr>')

        def fake_fetch(url, path, *args):
            if path.name == 'release.html':
                path.write_text(page)
                return path
            raise OSError('simulated transfer failure')

        with tempfile.TemporaryDirectory() as directory:
            with patch.object(kits, 'fetch', side_effect=fake_fetch), patch('builtins.print'):
                report = kits.prepare('android14-6.1', Path(directory), 1, 1)
            self.assertEqual('partial', report['status'])
            self.assertFalse(report['required_complete'])
            self.assertFalse(report['ready_for_module_build'])
            self.assertEqual(set(kits.REQUIRED), {r['file'] for r in report['failures'] if r['required']})


if __name__ == '__main__':
    unittest.main()
