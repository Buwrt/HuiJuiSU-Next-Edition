# HUI LKM build and compatibility

The active module is `hui_all.ko`, built from `src/hui_main.c`. It exposes HUI
protocol v1 through `/proc/hui_heartbeat`, and root-only explicit CPU-affinity
control through `/proc/hui_boost`. It does **not** supply a superuser engine,
KernelSU compatibility, SELinux changes, application authorization, hiding or
signature bypass. A loaded heartbeat must never be displayed as a root grant.

## Reproducible target build

Build against the source, output configuration and `Module.symvers` from the
**same complete target kernel build**. `modules_prepare` alone does not generate
the required exported symbol CRCs. Toolchain, CFI and module signing requirements
also need to match the device. `vermagic` is a necessary check, not a proof of
compatibility. Android version alone cannot choose a kernel module.

```sh
KMI_ANDROID16_612_TREE=/path/to/exact/kernel/source \
KMI_ANDROID16_612_OUT=/path/to/exact/kernel/output \
HUI_LLVM=1 BUILD_JOBS=4 \
bash kernel/build_all_kmi.sh android16-6.12
```

If source and output are the same directory, omit the `_OUT` variable. Each
branch needs its own explicit variable, e.g. `KMI_ANDROID12_510_TREE` and
`KMI_ANDROID13_510_TREE` are different targets. No binary is relabelled between
Android KMI branches. Missing targets are skipped, and a build with no verified
outputs or any failed target returns nonzero. The script never downloads a
kernel tree or modifies its config. It reads literal `BRANCH` declarations from
`build.config.constants` and `build.config.common` without executing them, and
rejects conflicting declarations or an explicit conflicting source Git branch.
A nested recovered-header tree cannot inherit the manager repository's Git
branch or commit. A tree without adequate branch metadata remains rejected;
source identity must not be fabricated to satisfy the preflight.

Outputs go to `outputs_built/<branch>/hui_android<version>_<linux>.ko` and its
`.ko.json` manifest. This matches the APK asset naming. The manifest records
hashes of the module, active source, target config and symbol table, the target
source commit, exact kernel release, and `device_verified: false`.

Supported build targets are `android12-5.10`, `android13-5.10`, `android13-5.15`,
`android14-5.15`, `android14-6.1`, `android15-6.6`, `android16-6.12` and
`android17-6.18`. These are source targets, not verified device coverage.
The CI workflow builds each target and uploads candidates with provenance. It
does not automatically replace APK assets or publish a universal release.

## Verification

```sh
python3 kernel/tools/verify_modules.py --assets app/src/main/assets/exploit
python3 kernel/tools/verify_modules.py --module path/hui_all.ko \
  --branch android16-6.12 --kernel-release '<exact kernel release>' \
  --symvers /path/to/target/Module.symvers --json
```

Verification checks ELF64/AArch64/ET_REL, real `.modinfo`, branch family,
protocol and compiled target-KMI metadata, and both basic and extended symbol
version CRCs. With the exact target `Module.symvers`, every imported symbol and
its CRC must match that export table. It also requires exactly one nonempty,
well-formed ELF symbol table and valid linked string tables; a module stripped
with `llvm-strip --strip-all` is rejected. Duplicate binaries across APK KMI
names are rejected. Neither modules nor kernel files are edited during
verification.

The kernel tool regression suite passed all **42 tests** on 2026-11-27,
including real temporary stripped-module rejection, source-branch conflicts,
manifest commit provenance, download validation and transactional packaging:

```sh
python3 -m unittest discover -s kernel/tools -p 'test_*.py' -v
```

## Protocol

Read `/proc/hui_heartbeat` for `MODE: HUI`, `PROTOCOL: 1`,
`CAPABILITIES: status,affinity`, `ROOT_PROVIDER: none` and `KERNEL_RELEASE`.

`/proc/hui_boost` is mode 0200 and requires `CAP_SYS_NICE`. A command contains an
explicit PID and CPU list, for example `1234 0-3`, with at most one final LF.
Embedded NUL bytes, CR and additional lines are rejected. It accepts only subsets of the target
process's lock-protected logical affinity snapshot and active CPUs. HUI writers
are serialized; external taskset/cpuset writers may still race after the
snapshot because the exported setter has no atomic compare-and-set interface. Invalid PIDs, kernel threads, empty or
offline CPU masks, and invalid input fail with errno; success is reported only
when the scheduler accepts the change. The module does not guess big cores and
does not automatically restore affinities on unload; use the system affinity
control to restore a process if needed. Production affinity policy belongs in
a user-space controller with a reversible policy and lifecycle tracking.

## Optional boot image preparation

`core/root/native/huijuiinit/huijuiinit.c` supports the `/kernelsu.ko` path used
by `ksud boot-patch`, plus older HUI image layouts. It uses normal
`finit_module(flags=0)`, attempts the stock `/init.real` handoff regardless of
module load failure, and preserves the original init arguments and environment.
It does not launch an assumed daemon or modify mount/security state. A timeout
bounds userspace waiting, but cannot guarantee recovery from a kernel bug.
Images prepared with this wrapper have not been boot tested; always retain the
original boot image and a working recovery path. This source support is not a
claim that any patched image is safe for an arbitrary device.

## Candidate matrix (2026-11-27)

All eight source/KMI targets now have distinct rebuilt HUI protocol-v1 candidate
modules and provenance manifests under `outputs_built/`. Strict full-matrix
packaging has also published all eight into `app/src/main/assets/exploit/` and
a standalone archive. The packaged index has `complete_matrix: true` and
`missing_targets: []`. Each candidate was checked against its exact target
kernel release and nonempty exported-symbol CRC table. All retain
`device_verified: false`, `root_provider: none` and the
`status,affinity` capabilities. None has completed target-device loading or
reboot verification.

| KMI source target | Exact target kernel release | Actual module compiler |
| --- | --- | --- |
| android12-5.10 | `5.10.269-android12-9-g222b41edc3a2-ab16633388` | Android clang 12.0.5 / r416183b |
| android13-5.10 | `5.10.269-android13-4-ga4c2f82969bc-ab16633389` | Android clang 14.0.7 / r450784e |
| android13-5.15 | `5.15.211-android13-8-00022-g0b6028f1f30d-ab16251464` | Android clang 14.0.7 / r450784e |
| android14-5.15 | `5.15.216-android14-11-gafaaa030ccf4-ab16498032` | Android clang 17.0.2 / r487747c |
| android14-6.1 | `6.1.176-android14-11-g79480508eb1e-ab16362431` | Android clang 17.0.2 / r487747c |
| android15-6.6 | `6.6.143-android15-8-g170954b20ad9-ab16498190-4k` | Android clang 18.0.0 / r510928 |
| android16-6.12 | `6.12.52-4k-g105b5745f1d7` | Ubuntu clang 21.1.8 |
| android17-6.18 | `6.18.33-4k-gde2e48c1344c` | Ubuntu clang 21.1.8 |

The matrix is eight explicit source targets. It does not establish support for
every vendor kernel running Android 12-17, nor does it complete an independent
Root authorization engine. Device configuration, CFI, symbol CRCs, signing policy
and a load/reboot/recovery test remain separate acceptance requirements. The
optional non-GKI device profiles in `devices.json` remain deferred.

## Source and toolchain provenance

The six Android 12-15 candidates were built as **external modules**, using
preserved official CI configuration, generated target headers and exported
symbol CRCs together with Kbuild source from the exact official tag/commit.
These are recovered external-module build trees; this does not claim six newly
built complete GKI kernel images. Sidecars record the official build IDs,
source commits/tags, source/config/module/symbol-table hashes, compiler details
and relevant input-recovery evidence. Earlier incomplete `.part` downloads
were not treated as complete source archives or used to claim coverage.

- Android 12 / 5.10 uses the target's Android clang 12.0.5 `r416183b`.
- Both Android 13 targets use the target's Android clang 14.0.7 `r450784e`.
  Android 13 / 5.10 adds `-Wno-unused-but-set-variable` only for the HUI
  translation unit, preserving the intended upstream warning suppression after
  the module Makefile re-enables `-Wall`. The official target ABI configuration,
  CFI and full LTO are retained; the actual command is in its sidecar.
- Both Android 14 targets use the exact official Android clang 17.0.2
  `r487747c` / build 10087095. The actual compiler first line matches the
  target CONFIG_CC_VERSION_TEXT byte for byte. Downloaded prebuilts are checked
  against their official Git blob objects.
- Android 15 / 6.6 uses the exact Android clang 18.0.0 `r510928` prebuilt.
  Its actual and target compiler first lines match, with LLVM source commit
  `477610d4d0d988e69dbc3fae4fe86bff3f07f2b5`.
- Android 16 / 6.12 and Android 17 / 6.18 use locally prepared source kernels
  and their matching generated configuration/export tables, compiled with
  Ubuntu clang 21.1.8. They are local target builds, not claims of matching an
  arbitrary stock vendor build. The recorded source commits are
  `105b5745f1d771060aa9fb7f75821f69bb2298fd` and
  `de2e48c1344c213f8095a07238994f89725dfcbc`, respectively. Android 17 completed
  its full `vmlinux` build; its generated `vmlinux.symvers` was copied unchanged
  to `Module.symvers` for external-module modpost. Every HUI import was checked
  against that exact export table, without relying on additional in-tree modules.

Where the official prepared inputs contain no `vmlinux`, Kbuild may skip
optional module BTF generation. This is recorded in the corresponding sidecar;
it is not a device compatibility result. Seven earlier unverified APK binaries
remain quarantined in `legacy-unverified/`, with their original audit and
hashes. They are not part of the eight rebuilt candidates.

## Strict matrix packaging

Omitting `--branches` requires all eight rebuilt targets and their valid,
matching provenance manifests before changing the output directory:

```sh
python3 kernel/tools/package_modules.py \
  --output work/hui-full-matrix --archive work/hui-full-matrix.zip
```

A successful full package records `complete_matrix: true` and
`missing_targets: []`. The flag describes the eight rows above, not universal
Android or device coverage. An explicit `--branches` subset instead records
`complete_matrix: false` and lists its missing targets. Packaging preserves
unmanaged files, removes stale managed targets, and stages verification before
replacement, with rollback on publication failure.

Packaging rechecks the ELF identity and manifest/module hash consistency;
individual exact-target `--symvers` verification is the source of the CRC
validation evidence. Keep those per-target sidecars and logs with the archive.
The reusable `tools/prepare_official_kits.py` downloader validates content length,
gzip EOF/CRC and artifact format, resumes only acknowledged HTTP byte ranges,
and returns nonzero for missing required inputs. Downloading a kit is separate
from preparing a target build and testing it on a device.


## QEMU runtime acceptance (2026-11-27)

All eight repaired modules were loaded using `finit_module(flags=0)` in their
matching ARM64 kernels under QEMU TCG. Exact module/image/config/source hashes,
commands, console logs and results are retained in `work/ko-runtime-followup/`.
Each target passed protocol and scheduler affinity checks, malformed-input
rejection, capability checks (including an inherited open FD), 128 rounds of
concurrent disjoint requests with zero violations, safe proc access during
unload, and 20 load/read/unload cycles. No kernel Oops, panic or CFI failure
was observed. Original-module baseline logs reproduce NUL/multiline acceptance
and the concurrent-writer issue that motivated this repair.

These tests use an initramfs with no Android userspace or loaded Android SELinux
policy. The original kernel configuration retains CFI/LTO; no force-module
flags or command-line bypass of module/CFI/signature checks is used. Runtime
security state is recorded as observed, including unavailable signature sysfs
parameters. `qemu_verified: true` is separate from `device_verified: false`.
Physical-device signing, SELinux enforcing policy, reboot/recovery and sustained
hardware operation remain outside this QEMU acceptance.
