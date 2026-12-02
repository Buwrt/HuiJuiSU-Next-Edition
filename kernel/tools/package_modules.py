#!/usr/bin/env python3
"""Package a complete verified eight-target HUI matrix; reject stale assets."""
import argparse
import hashlib
import json
import shutil
import tempfile
import zipfile
from pathlib import Path
from verify_modules import BRANCHES, asset_name, inspect_module


def collect(source, branches=BRANCHES):
    modules = []
    hashes = set()
    for branch in branches:
        name = asset_name(branch)
        module = source / branch / name
        manifest = source / branch / (name + ".json")
        metadata = inspect_module(module, branch)
        if not metadata["valid"]:
            raise ValueError(name + ": " + "; ".join(metadata["errors"]))
        provenance = json.loads(manifest.read_text())
        declared = provenance["modules"][0]
        if not provenance.get("valid") or declared.get("sha256") != metadata["sha256"]:
            raise ValueError(name + ": invalid or stale provenance manifest")
        if declared.get("kernel_release") != metadata["kernel_release"] or declared.get("target_kmi") != branch:
            raise ValueError(name + ": manifest target identity differs from actual module")
        if not provenance.get("target_source_commit") or not provenance.get("target_config_sha256") or not declared.get("symvers_sha256"):
            raise ValueError(name + ": missing source/config/exported-CRC provenance")
        if metadata["sha256"] in hashes:
            raise ValueError(name + ": duplicate binary relabelled across KMI branches")
        hashes.add(metadata["sha256"])
        modules.append((module, manifest, metadata, provenance))
    return modules


def publish_managed(output, staged):
    """Replace only our known matrix artifacts; roll back an interrupted publish."""
    managed = {name for branch in BRANCHES
               for name in (asset_name(branch), asset_name(branch) + ".json")}
    managed.update(("hui_modules.json", "SHA256SUMS"))
    artifacts = sorted(staged.iterdir(), key=lambda path: path.name)
    if any(path.name not in managed or not path.is_file() for path in artifacts):
        raise ValueError("unexpected artifact in staged HUI matrix")
    existing = [output / name for name in sorted(managed)
                if (output / name).exists() or (output / name).is_symlink()]
    # Refuse directory collisions before moving any existing output.
    if any(not path.is_file() and not path.is_symlink() for path in existing):
        raise ValueError("managed HUI output is not a file")
    backup = Path(tempfile.mkdtemp(prefix=".hui-backup-", dir=output))
    moved, installed = [], []
    keep_backup = False
    try:
        for path in existing:
            path.replace(backup / path.name)
            moved.append(path.name)
        for artifact in artifacts:
            artifact.replace(output / artifact.name)
            installed.append(artifact.name)
    except BaseException as failure:
        rollback_errors = []
        for name in reversed(installed):
            try:
                (output / name).unlink()
            except OSError as error:
                rollback_errors.append(str(error))
        for name in reversed(moved):
            try:
                (backup / name).replace(output / name)
            except OSError as error:
                rollback_errors.append(str(error))
        if rollback_errors:
            keep_backup = True
            raise OSError("HUI publish rollback incomplete; original artifacts retained at " +
                          str(backup) + ": " + "; ".join(rollback_errors)) from failure
        raise
    finally:
        if not keep_backup:
            shutil.rmtree(backup)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=Path(__file__).resolve().parents[1] / "outputs_built")
    parser.add_argument("--output", type=Path, required=True, help="destination directory, e.g. APK exploit assets or a release folder")
    parser.add_argument("--archive", type=Path, help="also write a standalone ZIP")
    parser.add_argument("--branches", nargs="+", choices=BRANCHES, help="explicit subset; omitted requires the complete eight-target matrix")
    args = parser.parse_args()
    branches = tuple(dict.fromkeys(args.branches or BRANCHES))
    try:
        modules = collect(args.source, branches)
    except (OSError, ValueError, KeyError, IndexError) as error:
        parser.exit(1, "HUI matrix packaging rejected: " + str(error) + "\n")
    # Validate the entire matrix before touching the destination.
    args.output.mkdir(parents=True, exist_ok=True)
    index = {"schema": 1, "mode": "HUI", "protocol": 1, "root_provider": "none",
             "device_verified": False,
             "complete_matrix": set(branches) == set(BRANCHES),
             "missing_targets": [b for b in BRANCHES if b not in branches],
             "compatibility": "Only the explicitly listed source/KMI targets are included; exact target ABI/config/signing policy required. This archive does not cover every vendor kernel.",
             "modules": [metadata for _, _, metadata, _ in modules]}
    with tempfile.TemporaryDirectory(prefix=".hui-matrix-", dir=args.output) as stage:
        stage = Path(stage)
        for module, manifest, metadata, provenance in modules:
            shutil.copy2(module, stage / module.name)
            shutil.copy2(manifest, stage / manifest.name)
        (stage / "hui_modules.json").write_text(json.dumps(index, indent=2) + "\n")
        (stage / "SHA256SUMS").write_text("".join(metadata["sha256"] + "  " + module.name + "\n" for module, _, metadata, _ in modules))
        publish_managed(args.output, stage)
    if args.archive:
        args.archive.parent.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(args.archive, "w", zipfile.ZIP_DEFLATED) as archive:
            for module, manifest, _, _ in modules:
                archive.write(args.output / module.name, module.name)
                archive.write(args.output / manifest.name, manifest.name)
            for name in ("hui_modules.json", "SHA256SUMS"):
                archive.write(args.output / name, name)
    print("Packaged " + str(len(modules)) + " verified HUI targets to " + str(args.output))


if __name__ == "__main__":
    main()
