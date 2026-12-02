#!/usr/bin/env bash
# Build only against explicitly supplied, already built target kernels.
# Example:
# KMI_ANDROID16_612_TREE=/path/to/common ./kernel/build_all_kmi.sh android16-6.12
# Optional: KMI_ANDROID16_612_OUT=/path/to/kernel-output HUI_LLVM=-14 BUILD_JOBS=4
set -euo pipefail
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [ "${HUI_ROOT_DEVELOPMENT:-0}" = "1" ]; then
    DEST="${HUI_MODULE_OUTPUT:-$REPO/kernel/outputs_root_development}"
    verify_root_args=(--allow-development-root)
else
    DEST="${HUI_MODULE_OUTPUT:-$REPO/kernel/outputs_built}"
    verify_root_args=()
fi
branches=(android12-5.10 android13-5.10 android13-5.15 android14-5.15 android14-6.1 android15-6.6 android16-6.12 android17-6.18)
if [ "$#" -gt 0 ]; then branches=("$@"); fi
mkdir -p "$DEST"
built=0
skipped=0
failed=0
for branch in "${branches[@]}"; do
    case "$branch" in
        android12-5.10|android13-5.10|android13-5.15|android14-5.15|android14-6.1|android15-6.6|android16-6.12|android17-6.18) ;;
        *) echo "Unknown target: $branch" >&2; exit 2 ;;
    esac
    key="KMI_${branch^^}"
    key="${key//-/_}"
    key="${key//./}"
    tree_var="${key}_TREE"
    out_var="${key}_OUT"
    tree="${!tree_var:-}"
    out="${!out_var:-$tree}"
    if [ -z "$tree" ]; then
        echo "[skip] $branch: set $tree_var to the exact prepared target source"
        skipped=$((skipped + 1)); continue
    fi
    tree="$(realpath "$tree")"
    out="$(realpath "$out")"
    if [ ! -s "$out/include/config/kernel.release" ] || [ ! -s "$out/Module.symvers" ] || [ ! -s "$out/.config" ]; then
        echo "[fail] $branch: need kernel.release, .config and nonempty Module.symvers from the same complete target build" >&2
        failed=$((failed + 1)); continue
    fi
    if ! grep -qx 'CONFIG_MODULES=y' "$out/.config"; then
        echo "[fail] $branch: target disables modules" >&2
        failed=$((failed + 1)); continue
    fi
    # Read literal metadata without executing a kernel config. A nested header
    # scaffold must not inherit the manager repository's unrelated Git branch.
    if ! python3 - "$tree" "$branch" <<'PY_BRANCH'
import re, subprocess, sys
from pathlib import Path

tree, requested = Path(sys.argv[1]).resolve(), sys.argv[2]
assignment = re.compile(r"^[ \t]*(?:export[ \t]+)?BRANCH=(.*)$")
literal = re.compile(
    r"(?:\"([^\"$`\\]*)\"|'([^']*)'|([A-Za-z0-9_.+-]+))(?:[ \t]+#.*)?[ \t]*$"
)
declarations = []
for name in ("build.config.constants", "build.config.common"):
    config = tree / name
    if not config.is_file():
        continue
    for number, line in enumerate(config.read_text().splitlines(), 1):
        match = assignment.match(line)
        if not match:
            continue
        value = literal.fullmatch(match.group(1))
        if not value:
            sys.exit(f"[fail] {requested}: nonliteral BRANCH in {name}:{number}")
        branch = next(part for part in value.groups() if part is not None)
        declarations.append((f"{name}:{number}", branch))

source_branch = ""
root = subprocess.run(["git", "-C", str(tree), "rev-parse", "--show-toplevel"],
                      capture_output=True, text=True)
if root.returncode == 0 and Path(root.stdout.strip()).resolve() == tree:
    branch = subprocess.run(["git", "-C", str(tree), "branch", "--show-current"],
                            capture_output=True, text=True)
    if branch.returncode == 0:
        source_branch = branch.stdout.strip()

# Each explicit identity must agree. A correct Git branch cannot override a
# conflicting config, and a config cannot override a conflicting Git branch.
identities = declarations + ([("git", source_branch)] if source_branch else [])
conflicts = [f"{origin}={value}" for origin, value in identities if value != requested]
if conflicts:
    sys.exit(f"[fail] {requested}: conflicting source branch metadata ({', '.join(conflicts)})")
if not identities:
    sys.exit(f"[fail] {requested}: source branch metadata does not prove requested KMI")
PY_BRANCH
    then
        failed=$((failed + 1)); continue
    fi
    release="$(cat "$out/include/config/kernel.release")"
    case "$release" in "${branch#*-}".*) ;; *) echo "[fail] $branch: mismatched release $release" >&2; failed=$((failed + 1)); continue ;; esac
    build_dir="$DEST/$branch/build"
    mkdir -p "$build_dir"
    # Keep generated files isolated per target. Never clean the source or a user's kernel tree.
    cp "$REPO/kernel/src/Makefile" "$REPO/kernel/src/hui_main.c" \
        "$REPO/kernel/src/hui_root.c" "$REPO/kernel/src/hui_root.h" "$build_dir/"
    cp "$REPO/core/root/uapi/hui_root.h" "$build_dir/hui_root_uapi.h"
    printf '\nccflags-y += -DHUI_TARGET_KMI=\\"%s\\"\n' "$branch" >> "$build_dir/Makefile"
    args=(-C "$tree" "M=$build_dir" ARCH=arm64 "LLVM=${HUI_LLVM:-1}" "HUI_ROOT_DEVELOPMENT=${HUI_ROOT_DEVELOPMENT:-0}" "-j${BUILD_JOBS:-4}")
    if [ "$out" != "$tree" ]; then args+=("O=$out"); fi
    echo "[build] $branch: $release"
    if ! make "${args[@]}" modules >"$DEST/$branch/build.log" 2>&1; then
        tail -50 "$DEST/$branch/build.log" >&2
        failed=$((failed + 1)); continue
    fi
    filename="hui_${branch/-/_}.ko"
    candidate="$build_dir/hui_all.ko"
    manifest="$DEST/$branch/$filename.json"
    if ! python3 "$REPO/kernel/tools/verify_modules.py" --module "$candidate" --branch "$branch" \
        --kernel-release "$release" --symvers "$out/Module.symvers" "${verify_root_args[@]}" --write-manifest "$manifest"; then
        failed=$((failed + 1)); continue
    fi
    cp "$candidate" "$DEST/$branch/$filename"
    python3 - "$manifest" "$tree" "$out" "$filename" "$REPO/kernel/src/hui_main.c" "$REPO/kernel/src/hui_root.c" "$REPO/kernel/src/hui_root.h" "$REPO/core/root/uapi/hui_root.h" <<'PY'
import hashlib, json, re, subprocess, sys
from pathlib import Path
manifest, tree, out, filename, source, *root_sources = sys.argv[1:]
p = Path(manifest)
r = json.loads(p.read_text())
r['modules'][0]['file'] = filename
r['target_config_sha256'] = hashlib.sha256((Path(out)/'.config').read_bytes()).hexdigest()
r['source_sha256'] = hashlib.sha256(Path(source).read_bytes()).hexdigest()
r['sources_sha256'] = {Path(p).name if p != root_sources[-1] else 'uapi/hui_root.h': hashlib.sha256(Path(p).read_bytes()).hexdigest() for p in [source, *root_sources]}
r['development_root'] = r['modules'][0].get('root_provider') == 'hui-root-dev'
config = (Path(out)/'.config').read_text()
constants = Path(tree)/'build.config.constants'
match = re.search(r'^KMI_GENERATION=(.*)$', constants.read_text(), re.M) if constants.is_file() else None
r['target_kmi_generation'] = match.group(1).strip().strip(chr(34)) if match else None
match = re.search(r'^CONFIG_CC_VERSION_TEXT=(.*)$', config, re.M)
r['target_compiler'] = match.group(1).strip().strip(chr(34)) if match else None
r['target_cfi'] = any(line in config.splitlines() for line in ['CONFIG_CFI_CLANG=y', 'CONFIG_CFI=y'])
r['target_module_sig_force'] = 'CONFIG_MODULE_SIG_FORCE=y' in config.splitlines()
r['target_source_commit'] = None
try:
    git_root = subprocess.check_output(['git', '-C', tree, 'rev-parse', '--show-toplevel'], text=True, stderr=subprocess.DEVNULL).strip()
    if Path(git_root).resolve() == Path(tree).resolve():
        r['target_source_commit'] = subprocess.check_output(['git', '-C', tree, 'rev-parse', 'HEAD'], text=True, stderr=subprocess.DEVNULL).strip()
except subprocess.CalledProcessError:
    pass
p.write_text(json.dumps(r, indent=2) + '\n')
PY
    built=$((built + 1))
done
printf 'Built %d / skipped %d / failed %d\n' "$built" "$skipped" "$failed"
if [ "$failed" -ne 0 ] || [ "$built" -eq 0 ]; then exit 1; fi
