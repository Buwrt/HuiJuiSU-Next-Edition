# Active HUI ABI 2 native client

CMake builds this directory's hui_su.c and hui_root_client.c into the hui_su executable (libhui_su.so on Android) and links this client into hsud. The adjacent native/hui_root directory is a separate prototype; its CLI and test suite do not validate the executable selected by CMake.

The client validates the exact HUI ABI/build identity. GET_POLICY responses must match the requested full UID and epoch, with the correct ABI, structure size, boolean value and cleared reserved fields. Bound GET_INFO responses need a recorded nonzero signer digest; unbound responses cannot carry signer metadata. The digest remains recorded provenance, not independent APK signature verification.

The helper never calls another su. Authorization, epoch and confinement checks remain in the HUI module. A successful Linux credential test does not implement Android APK verification, init integration, SELinux policy, app seccomp handling or reboot persistence.

## Host regressions

Run from the repository root. These tests neither load a module nor request a credential change.

    mkdir -p work/hui-root-continue-20261128/native
    gcc -std=c11 -O2 -Wall -Wextra -Werror -Wl,--wrap=ioctl \
      -o work/hui-root-continue-20261128/native/test_client \
      core/root/native/root/tests/test_client.c core/root/native/root/hui_root_client.c
    work/hui-root-continue-20261128/native/test_client
    gcc -std=c11 -g -Wall -Wextra -Werror -fsanitize=address,undefined -Wl,--wrap=ioctl \
      -o work/hui-root-continue-20261128/native/test_client_sanitize \
      core/root/native/root/tests/test_client.c core/root/native/root/hui_root_client.c
    work/hui-root-continue-20261128/native/test_client_sanitize
    gcc -static -O2 -Wall -Wextra -Werror \
      -o work/hui-root-continue-20261128/native/hui_su_host \
      core/root/native/root/hui_su.c core/root/native/root/hui_root_client.c
    python3 core/root/native/root/tests/test_cli.py \
      work/hui-root-continue-20261128/native/hui_su_host

The mocked ioctl suite checks valid responses, malformed responses, outgoing request initialization, preserved transport errors and unchanged caller outputs after invalid policy responses. Parser regressions exercise the actual packaged helper's options, arity, numeric overflow, sign/whitespace rejection, boolean and signer input.

## Real helper in isolated ARM64 QEMU

Build the helper with aarch64-linux-gnu-gcc:

    aarch64-linux-gnu-gcc -static -O2 -Wall -Wextra -Werror \
      -o work/hui-root-continue-20261128/native/hui_su \
      core/root/native/root/hui_su.c core/root/native/root/hui_root_client.c

Use tests/run_helper_qemu.py with explicit matching --kernel, --module, --config, --symvers, --helper and --out paths, and --mode credentials or --mode selinux-denial. This requires qemu-system-aarch64 and the ARM64 GCC toolchain. The initramfs contains only the HUI module, helper and test init; networking is disabled.

The harness creates a test-only mode-0666 device node, then drops to distinct test UIDs. This permits the tests to reach the module's authorization checks. It does not install that mode or create an Android access policy on any device.

Both modes actually execute the helper. Coverage includes unbound and unauthorized denial, manager policy writes/readback, cross-UID and cross-Android-user denial, stale epochs, no_new_privs, seccomp, revocation/readback and module unload after descriptors close. The credentials mode additionally observes real/effective/saved UID/GID zero and CAP_SYS_ADMIN in the executed program, and checks program exit-status propagation. The SELinux mode requires the helper to refuse the grant without executing that program.

The credentials mode explicitly selects lsm=capability for a Linux-only positive test. The SELinux mode retains the kernel's default LSM and requires a denial. Neither is Android userspace or a boot-image/flash test. Reports retain false Android/device/flash verification flags, input hashes, source hashes, command, test names and kernel-fault scan results.

The existing kernel/tests/run_hui_root_qemu.py is complementary. In that older harness --helper adds a positive execution assertion only in credentials mode; its SELinux branch tests kernel ioctls without running the helper. Do not describe the old SELinux result as helper execution coverage.
