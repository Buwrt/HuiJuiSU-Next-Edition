/* SPDX-License-Identifier: GPL-2.0-or-later */
/*
 * 历史兼容探测（只读，已降级）。
 *
 * 血统说明：HuiJuiSU Next Edition 的上游是 bmax121/APatch，内核级 Root
 * 由 KernelPatch 的 kpimg 注入 boot 内核镜像提供，经 SuperCall 认证。
 * KernelSU / SukiSU 仅作为「设备上是否存在其它管理器」的兼容参考，
 * 既不是本项目上游，也不再作为 Root 提供者。
 *
 * 因此本文件只保留存活探测，彻底移除原先的 escalateRoot 主动提权；
 * 所有提权、授权与 KPM 操作统一走 app/src/main/cpp/huijui_kp_bridge.cpp。
 */

#include <jni.h>
#include <unistd.h>
#include <sys/syscall.h>
#include <sys/ioctl.h>
#include <android/log.h>
#include <cstring>
#include <cstdint>

#define TAG "HuiJuiCompat"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)

/* 仅用于判断 legacy KSU 驱动是否在线，不做任何凭据变更 */
static const uint32_t KSU_INSTALL_MAGIC1 = 0xDEADBEEF;
static const uint32_t KSU_INSTALL_MAGIC2 = 0xCAFEBABE;
#define KSU_IOCTL_GET_INFO _IOR('K', 2, struct ksu_get_info_cmd)

struct ksu_get_info_cmd {
    uint32_t version;
    uint32_t flags;
    uint32_t features;
    uint32_t uapi_version;
};

static int get_ksu_fd() {
    int fd = -1;
    syscall(__NR_reboot, KSU_INSTALL_MAGIC1, KSU_INSTALL_MAGIC2, 0, &fd);
    return fd;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_huijui_sunext_edition_core_HuiJuiKsuBridge_checkKsuAlive(JNIEnv *, jobject) {
    int fd = get_ksu_fd();
    if (fd < 0) return JNI_FALSE;
    struct ksu_get_info_cmd info{};
    int ret = ioctl(fd, KSU_IOCTL_GET_INFO, &info);
    close(fd);
    if (ret < 0) return JNI_FALSE;
    LOGI("检测到 legacy KSU 兼容驱动在线（仅兼容识别，不作为 Root 提供者）");
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_huijui_sunext_edition_core_HuiJuiKsuBridge_escalateRoot(JNIEnv *, jobject) {
    /* 主动提权已迁移到 KernelPatch SuperCall，这里永远拒绝，避免双后端抢授权。 */
    LOGI("已拒绝 legacy KSU 提权请求；请使用 KernelPatch 主通道");
    return JNI_FALSE;
}
