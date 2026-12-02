// SPDX-License-Identifier: GPL-2.0-only
// HUI ABI 2 identity probes only. Credential changes belong to a fresh helper.
#include <jni.h>
#include <dlfcn.h>
#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <unistd.h>
#include "../root/hui_root_client.h"

static int hj_info(struct hui_root_info *info)
{
    int fd = hui_root_open();
    if (fd < 0) return fd;
    int result = hui_root_read_info(fd, info);
    close(fd);
    return result;
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_huijui_sunext_edition_core_root_HuijuiKernel_nativeSnapshot(JNIEnv *env, jclass)
{
    // error, ABI, flags, manager UID, epoch, count, limit, self-policy, confinement
    jlong values[9] = {0, 0, 0, 0, 0, 0, 0, -1, 0};
    struct hui_root_info info;
    int fd = hui_root_open();
    int error = fd < 0 ? fd : hui_root_read_info(fd, &info);
    if (error >= 0) {
        values[1] = info.request.abi_version;
        values[2] = info.state_flags;
        values[3] = info.manager_uid;
        values[4] = static_cast<jlong>(info.epoch);
        values[5] = info.policy_count;
        values[6] = info.max_policies;
        if (info.state_flags & HUI_ROOT_STATE_CALLER_MANAGER) {
            __u32 allowed = 0;
            error = hui_root_read_policy(fd, info.epoch, info.manager_uid, &allowed);
            if (!error) values[7] = allowed;
        }
        int seccomp = prctl(PR_GET_SECCOMP, 0, 0, 0, 0);
        int nnp = prctl(PR_GET_NO_NEW_PRIVS, 0, 0, 0, 0);
        // Unknown confinement is not evidence that this process can be granted.
        values[8] = (seccomp != 0 ? 1 : 0) | (nnp != 0 ? 2 : 0);
    }
    if (fd >= 0) close(fd);
    values[0] = error;
    jlongArray result = env->NewLongArray(9);
    if (result) env->SetLongArrayRegion(result, 0, 9, values);
    return result;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_huijui_sunext_edition_core_root_HuijuiKernel_nativeHelperPath(JNIEnv *env, jclass)
{
    Dl_info loaded;
    char resolved[PATH_MAX], helper[PATH_MAX];
    if (!dladdr(reinterpret_cast<void *>(hj_info), &loaded) || !loaded.dli_fname ||
        !realpath(loaded.dli_fname, resolved)) return nullptr;
    char *slash = strrchr(resolved, '/');
    if (!slash) return nullptr;
    *slash = 0;
    int size = snprintf(helper, sizeof(helper), "%s/libhui_su.so", resolved);
    if (size < 0 || static_cast<size_t>(size) >= sizeof(helper) || access(helper, X_OK)) return nullptr;
    return env->NewStringUTF(helper);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_huijui_sunext_edition_core_root_HuijuiKernel_nativeEscalate(JNIEnv *, jclass)
{
    return -EOPNOTSUPP;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_huijui_sunext_edition_core_root_HuijuiKernel_nativeSetAppUid(JNIEnv *, jclass, jint)
{
    // An application-supplied signer hash is not a trusted bootstrap.
    return -EOPNOTSUPP;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_huijui_sunext_edition_core_root_HuijuiKernel_nativeUid(JNIEnv *, jclass)
{
    return static_cast<jint>(getuid());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_huijui_sunext_edition_core_root_HuijuiKernel_nativeIsRoot(JNIEnv *, jclass)
{
    return getuid() == 0 && geteuid() == 0 ? JNI_TRUE : JNI_FALSE;
}
