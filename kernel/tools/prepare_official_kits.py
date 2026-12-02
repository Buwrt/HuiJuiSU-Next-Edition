#!/usr/bin/env python3
"""Fetch official GKI build inputs; never call a partial download successful.

This downloads inputs, not a ready target kernel or a compatible device module.
Individual artifacts are validated before .part is atomically promoted. A failed
required input is retained as a partial attempt and makes the process exit 1.
"""
import argparse
import concurrent.futures
import gzip
import hashlib
import http.client
import json
import re
import tarfile
import time
import urllib.error
import urllib.request
from pathlib import Path

FAMILIES = ['android12-5.10', 'android13-5.10', 'android13-5.15',
            'android14-5.15', 'android14-6.1', 'android15-6.6']
REQUIRED = ('source.tar.gz', 'kernel-headers.tar.gz', 'vmlinux.symvers')
OPTIONAL = ('modules_prepare_outdir.tar.gz', 'Image.gz', 'toolchain_version')


def validate(path, name=None):
    name = name or path.name
    if not path.is_file() or not path.stat().st_size:
        raise ValueError('empty or missing artifact')
    if name.endswith('.tar.gz'):
        # Read gzip to its real EOF so truncated trailers/CRC errors are caught.
        with gzip.open(path, 'rb') as stream:
            while stream.read(1024 * 1024):
                pass
        with tarfile.open(path, 'r:gz') as archive:
            if next(iter(archive), None) is None:
                raise ValueError('empty tar archive')
    elif name.endswith('.gz'):
        with gzip.open(path, 'rb') as stream:
            while stream.read(1024 * 1024):
                pass
    elif name.endswith('.symvers'):
        first = path.open().readline()
        if not re.match(r'^0x[0-9a-fA-F]+\s+\S+\s+\S+', first):
            raise ValueError('not a symbol CRC table')
    elif name == 'toolchain_version':
        if not re.fullmatch(r'r[0-9]+[a-z0-9.\-]*', path.read_text().strip()):
            raise ValueError('not an Android clang revision')
    elif name.endswith('.html'):
        if 'ci.android.com/builds/submitted/' not in path.read_text():
            raise ValueError('not a GKI release listing')


def fetch(url, path, attempts=3, timeout=60):
    try:
        validate(path)
        return path
    except (OSError, ValueError, EOFError, tarfile.TarError):
        pass
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + '.part')
    error = None
    for attempt in range(attempts):
        deadline = time.monotonic() + max(timeout * 2, 30)
        offset = tmp.stat().st_size if tmp.exists() else 0
        request = urllib.request.Request(url, headers={'Range': 'bytes=%d-' % offset} if offset else {})
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                content_type = response.headers.get('Content-Type', '')
                if 'html' in content_type and not path.name.endswith('.html'):
                    raise ValueError('HTML response for binary artifact')
                status = response.status
                content_range = response.headers.get('Content-Range', '')
                append = offset > 0 and status == 206
                if append and not content_range.startswith('bytes %d-' % offset):
                    raise ValueError('server returned a different byte range')
                received = 0
                length = response.headers.get('Content-Length')
                with tmp.open('ab' if append else 'wb') as out:
                    while True:
                        if time.monotonic() > deadline:
                            raise TimeoutError('artifact transfer exceeded its time budget')
                        try:
                            data = response.read(256 * 1024)
                        except http.client.IncompleteRead as exc:
                            out.write(exc.partial)
                            raise
                        if not data:
                            break
                        out.write(data)
                        received += len(data)
                if length is not None and received != int(length):
                    raise ValueError('incomplete Content-Length: %d / %s' % (received, length))
            validate(tmp, path.name)
            tmp.replace(path)
            return path
        except urllib.error.HTTPError as exc:
            error = exc
            # A completed previous .part can cause a Range-not-satisfiable.
            if exc.code == 416 and tmp.exists():
                try:
                    validate(tmp, path.name)
                    tmp.replace(path)
                    return path
                except (OSError, ValueError, EOFError, tarfile.TarError):
                    tmp.unlink()
            elif exc.code == 404:
                break
        except (OSError, ValueError, EOFError, http.client.HTTPException, tarfile.TarError) as exc:
            error = exc
        if attempt + 1 < attempts:
            time.sleep(min(2 ** attempt, 4))
    raise RuntimeError('%s: %s' % (url, error))


def prepare(family, root, attempts=3, timeout=60):
    out = root / family
    out.mkdir(parents=True, exist_ok=True)
    release_url = 'https://source.android.com/docs/core/architecture/kernel/gki-' + family.replace('.', '_') + '-release-builds'
    report = {'branch': family, 'release_url': release_url, 'artifacts': [],
              'failures': [], 'required_complete': False, 'ready_for_module_build': False}
    try:
        page = fetch(release_url, out / 'release.html', attempts, timeout).read_text()
        pair = None
        # Pair source tag and build ID in the same table row, rather than
        # independently picking unrelated first matches from the whole page.
        for row in re.findall(r'<tr\b[^>]*>(.*?)</tr>', page, flags=re.S | re.I):
            builds = re.findall(r'https://ci.android.com/builds/submitted/(\d+)/kernel_aarch64/latest', row)
            tags = re.findall(r'https://android.googlesource.com/kernel/common/\+/refs/tags/([^"<>/]+)', row)
            if builds and tags:
                pair = builds[0], tags[0]
                break
        if not pair:
            raise ValueError('no source tag and build ID paired in a release table row')
        bid, tag = pair
        report.update(build_id=bid, tag=tag)
        urls = {'source.tar.gz': 'https://android.googlesource.com/kernel/common/+archive/refs/tags/%s.tar.gz' % tag}
        urls.update({name: 'https://ci.android.com/builds/submitted/%s/kernel_aarch64/latest/raw/%s' % (bid, name)
                     for name in REQUIRED[1:] + OPTIONAL})
        for name, url in urls.items():
            try:
                dest = fetch(url, out / name, attempts, timeout)
                report['artifacts'].append({'file': name, 'url': url, 'size': dest.stat().st_size,
                                            'sha256': hashlib.sha256(dest.read_bytes()).hexdigest()})
                print(family, 'validated', name, dest.stat().st_size, flush=True)
            except Exception as exc:
                report['failures'].append({'file': name, 'required': name in REQUIRED, 'error': str(exc)})
                print(family, 'FAILED', name, str(exc), flush=True)
        present = {r['file'] for r in report['artifacts']}
        report['required_complete'] = set(REQUIRED) <= present
        report['status'] = 'downloaded_required' if report['required_complete'] else 'partial'
        report['next_step'] = 'Prepare exact source/config/compiler/output and verify symbol CRCs before module building. Download completeness is not device compatibility.'
    except Exception as exc:
        report.update(status='failed', error=str(exc))
    (out / 'provenance.json').write_text(json.dumps(report, indent=2) + '\n')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--families', nargs='+', choices=FAMILIES, default=FAMILIES)
    parser.add_argument('--output', type=Path, default=Path(__file__).resolve().parents[2] / 'work' / 'official-kits')
    parser.add_argument('--attempts', type=int, default=3)
    parser.add_argument('--timeout', type=int, default=60)
    parser.add_argument('--workers', type=int, default=2)
    args = parser.parse_args()
    if args.attempts < 1 or args.timeout < 1 or not 1 <= args.workers <= 3:
        parser.error('positive attempts/timeout and 1-3 workers are required')
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.workers) as pool:
        reports = list(pool.map(lambda family: prepare(family, args.output, args.attempts, args.timeout), args.families))
    print(json.dumps([{'branch': r['branch'], 'status': r['status'], 'required_complete': r['required_complete']} for r in reports]))
    return 0 if all(r['required_complete'] for r in reports) else 1


if __name__ == '__main__':
    raise SystemExit(main())
