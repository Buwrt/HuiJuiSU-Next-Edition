# HUI native Root development client

Original HUI userspace code for the canonical `core/root/uapi/hui_root.h` ABI. This uses no KernelSU/SukiSU source, headers, implementation, library or external `su`. It is a Linux/QEMU prototype, not an Android-ready provider.

Build from the repository root:

```sh
bash core/root/native/hui_root/build-static.sh
```

The default output is `work/hui-root-qemu-20261128/hui-root-helper`, compiled with `aarch64-linux-gnu-gcc -static`. `HUI_ROOT_CC` may select another compiler; the optional first argument selects the output file. No Gradle, CMake or Android packaging integration is added.

The `/dev/hui_root` node stays mode 0600. A trusted root harness opens the actual device, performs canonical one-time bootstrap itself, and passes an inherited O_RDWR character-device FD after dropping to the test UID. The helper duplicates `--fd=N` with CLOEXEC and closes the passed descriptor. Each ioctl remains authenticated by the kernel using the actual current credentials. FD possession is not authorization. The helper intentionally has no bootstrap command.

```sh
hui-root-helper --fd=3 info
hui-root-helper --fd=3 state
hui-root-helper --fd=3 policy-get 10002
hui-root-helper --fd=3 policy-set 10002 allow
hui-root-helper --fd=3 policy-revoke 10002
hui-root-helper --fd=3 grant-exec -- /bin/id
```

These commands require an actual inherited device FD. Policy operations are manager-only and use complete UIDs. This prototype does not verify Android package-to-UID identity or APK signatures. The bootstrap signer digest is reported as recorded, not client-verified. Policy writes are followed by authoritative readback; errors after a mutation disclose that a change may have applied. Policies exist for the current module lifetime only; reboot persistence has not been implemented.

`info` and `state` never elevate. `grant-exec` requests credentials only in its dedicated single-threaded native process, then verifies all real/effective/saved UIDs/GIDs are zero, supplementary groups are exactly [0], effective/permitted/bounding capabilities equal the kernel full mask, and inheritable/ambient sets are empty. Only then does it execute an absolute argv with a cleared environment and extra inherited FDs closed. It does not alter a JVM/ART process or claim that revoking an entry demotes previously elevated arbitrary processes.

Before a grant it refuses active seccomp, no_new_privs, active SELinux (including permissive), unknown confinement and multiple threads. It never disables these restrictions. Missing SELinux state is not assumed to mean disabled: `/sys/kernel/security/lsm` must affirm SELinux absence. The kernel independently enforces its restrictions. Android SELinux/app seccomp and a signature-verifying trusted broker remain unimplemented integration requirements.

Machine output uses JSON lines. Queries and policy results go to stdout. Errors and `grant_verified` go to stderr; the executed program keeps its stdout/stderr. Exit 2: invalid arguments; 3: transport/protocol/other failure; 4: authorization or credential refusal; 5: unsupported confinement; 126/127: execution failure. An executed program otherwise supplies its own exit status. `android_ready` is always false. A `grant_verified` event proves the helper credential check, not program success; also require the program exit status and independently observed credentials.

The negative CLI tests can run with a separately built host binary without loading a module or requesting a grant:

```sh
HUI_ROOT_CC=gcc bash core/root/native/hui_root/build-static.sh work/hui-root-qemu-20261128/hui-root-helper-host
python3 core/root/native/hui_root/test_cli.py work/hui-root-qemu-20261128/hui-root-helper-host
```

The host tests cover malformed input and invalid/non-device descriptors only. Real authorization, denial, revocation, isolation and module lifecycle require the isolated QEMU harness. A refusal under stock target LSM/seccomp is a valid negative result, not successful Root; do not weaken the kernel environment to turn it into a claimed device result.
