/* SPDX-License-Identifier: GPL-2.0-or-later */
/*
 * Copyright (C) 2023 bmax121. All Rights Reserved.
 *
 * 上游：https://github.com/bmax121/APatch （app/src/main/cpp/supercall.h）
 *
 * 本文件提供 KernelPatch SuperCall 的用户态内联封装。所有调用都必须显式
 * 携带 SuperKey；本项目不提供任何「空 key 回退到 su」的逻辑——那正是
 * FolkPatch 4.3~V5.0-KP-0.13.8 硬编码默认超级密钥导致本地提权的原因。
 */
#ifndef _HUIJUI_KP_SUPERCALL_H_
#define _HUIJUI_KP_SUPERCALL_H_

#include <unistd.h>
#include <sys/syscall.h>
#include <stdbool.h>
#include <stddef.h>
#include <string.h>
#include <errno.h>

#include "scdefs.h"
#include "kp_version.h"

/* 版本码必须与注入到 boot 内核的 kpimg 完全一致，否则内核会拒绝 SuperCall */
static inline long kp_ver_and_cmd(long cmd)
{
    uint32_t version_code = (MAJOR << 16) + (MINOR << 8) + PATCH;
    return ((long)version_code << 32) | (0x1158 << 16) | (cmd & 0xFFFF);
}

static inline bool kp_key_ok(const char *key)
{
    if (!key || !key[0]) return false;
    size_t n = strlen(key);
    if (n < 8 || n >= SUPERCALL_KEY_MAX_LEN) return false;
    if (strcmp(key, "su") == 0) return false;
    return true;
}

static inline long sc_hello(const char *key)
{
    if (!kp_key_ok(key)) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_HELLO));
}

static inline bool sc_ready(const char *key)
{
    return sc_hello(key) == SUPERCALL_HELLO_MAGIC;
}

static inline uint32_t sc_kp_ver(const char *key)
{
    if (!kp_key_ok(key)) return 0;
    return (uint32_t)syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KERNELPATCH_VER));
}

static inline uint32_t sc_k_ver(const char *key)
{
    if (!kp_key_ok(key)) return 0;
    return (uint32_t)syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KERNEL_VER));
}

static inline long sc_get_build_time(const char *key, char *buf, size_t len)
{
    if (!kp_key_ok(key) || !buf) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_BUILD_TIME), buf, len);
}

/** 把当前线程切换为 root 身份（APatch 的应用线程原地提权，无需另起 su 进程） */
static inline long sc_su(const char *key, struct su_profile *profile)
{
    if (!kp_key_ok(key) || !profile) return -EINVAL;
    if (strlen(profile->scontext) >= SUPERCALL_SCONTEXT_LEN) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU), profile);
}

static inline long sc_su_grant_uid(const char *key, struct su_profile *profile)
{
    if (!kp_key_ok(key) || !profile) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_GRANT_UID), profile);
}

static inline long sc_su_revoke_uid(const char *key, uid_t uid)
{
    if (!kp_key_ok(key)) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_REVOKE_UID), uid);
}

static inline long sc_su_uid_nums(const char *key)
{
    if (!kp_key_ok(key)) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_NUMS));
}

static inline long sc_su_allow_uids(const char *key, uid_t *buf, int num)
{
    if (!kp_key_ok(key) || !buf || num <= 0) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_LIST), buf, num);
}

static inline long sc_su_uid_profile(const char *key, uid_t uid, struct su_profile *out)
{
    if (!kp_key_ok(key) || !out) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_PROFILE), uid, out);
}

static inline long sc_su_get_path(const char *key, char *out, int len)
{
    if (!kp_key_ok(key) || !out || len <= 0) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_GET_PATH), out, len);
}

static inline long sc_su_reset_path(const char *key, const char *path)
{
    if (!kp_key_ok(key) || !path || !path[0]) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_RESET_PATH), path);
}

static inline long sc_su_get_safemode(const char *key)
{
    if (!kp_key_ok(key)) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_GET_SAFEMODE));
}

/* ---------- 内核级隐藏：su 路径 / 全放行 scontext ---------- */

/**
 * 收紧「无需授权即可提权的 SELinux 上下文」。
 * 传空串表示清空全放行上下文：此后任何进程都不能仅凭 scontext 绕过 su 名单。
 * 这是 APatch / FolkPatch 默认没有主动收紧的一项，能缩小检测面与攻击面。
 */
static inline long sc_su_get_all_allow_sctx(const char *key, char *out, int len)
{
    if (!kp_key_ok(key) || !out || len <= 0) return -EINVAL;
    (void)len;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_GET_ALLOW_SCTX), out);
}

static inline long sc_su_reset_all_allow_sctx(const char *key, const char *sctx)
{
    if (!kp_key_ok(key) || !sctx) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SU_SET_ALLOW_SCTX), sctx);
}

/* ---------- 内核级隐藏：KStorage 排除名单（group 1） ---------- */

/**
 * 内核侧 per-uid 排除名单。did = uid，data = int(1)。
 * 官方 user/supercall.h 的 sc_kstorage_remove 漏传 did（只传了 gid），
 * 与内核 call_kstorage_remove(gid, did) 不匹配；这里按内核实现补齐 did。
 */
static inline long sc_kstorage_write(const char *key, int gid, long did,
                                     void *data, int offset, int dlen)
{
    if (!kp_key_ok(key) || !data || dlen <= 0) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KSTORAGE_WRITE),
                   gid, did, data, (((long)offset << 32) | (long)dlen));
}

static inline long sc_kstorage_read(const char *key, int gid, long did,
                                    void *out, int offset, int dlen)
{
    if (!kp_key_ok(key) || !out || dlen <= 0) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KSTORAGE_READ),
                   gid, did, out, (((long)offset << 32) | (long)dlen));
}

static inline long sc_kstorage_list_ids(const char *key, int gid, long *ids, int ids_len)
{
    if (!kp_key_ok(key) || !ids || ids_len <= 0) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KSTORAGE_LIST_IDS),
                   gid, ids, ids_len);
}

static inline long sc_kstorage_remove(const char *key, int gid, long did)
{
    if (!kp_key_ok(key)) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KSTORAGE_REMOVE), gid, did);
}

static inline long sc_set_ap_mod_exclude(const char *key, uid_t uid, int exclude)
{
    if (exclude) {
        int v = 1;
        return sc_kstorage_write(key, KSTORAGE_EXCLUDE_LIST_GROUP, (long)uid,
                                 &v, 0, (int)sizeof(v));
    }
    return sc_kstorage_remove(key, KSTORAGE_EXCLUDE_LIST_GROUP, (long)uid);
}

static inline int sc_get_ap_mod_exclude(const char *key, uid_t uid)
{
    int v = 0;
    long rc = sc_kstorage_read(key, KSTORAGE_EXCLUDE_LIST_GROUP, (long)uid,
                               &v, 0, (int)sizeof(v));
    if (rc < 0) return 0;
    return v;
}

/* ---------- KPM：内核补丁模块 ---------- */

static inline long sc_kpm_load(const char *key, const char *path, const char *args, void *reserved)
{
    if (!kp_key_ok(key) || !path || !path[0]) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KPM_LOAD), path, args, reserved);
}

static inline long sc_kpm_unload(const char *key, const char *name, void *reserved)
{
    if (!kp_key_ok(key) || !name || !name[0]) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KPM_UNLOAD), name, reserved);
}

static inline long sc_kpm_control(const char *key, const char *name, const char *args,
                                  char *out_msg, long outlen)
{
    if (!kp_key_ok(key) || !name || !name[0] || !args || !args[0]) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KPM_CONTROL),
                   name, args, out_msg, outlen);
}

static inline long sc_kpm_nums(const char *key)
{
    if (!kp_key_ok(key)) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KPM_NUMS));
}

static inline long sc_kpm_list(const char *key, char *buf, int len)
{
    if (!kp_key_ok(key) || !buf || len <= 0) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KPM_LIST), buf, len);
}

static inline long sc_kpm_info(const char *key, const char *name, char *buf, int len)
{
    if (!kp_key_ok(key) || !name || !name[0] || !buf || len <= 0) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_KPM_INFO), name, buf, len);
}

/* ---------- SuperKey 轮换与内核特性 ---------- */

static inline long sc_skey_get(const char *key, char *out, int outlen)
{
    if (!kp_key_ok(key) || !out || outlen < SUPERCALL_KEY_MAX_LEN) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SKEY_GET), out, outlen);
}

static inline long sc_skey_set(const char *key, const char *new_key)
{
    if (!kp_key_ok(key) || !kp_key_ok(new_key)) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SKEY_SET), new_key);
}

static inline long sc_skey_root_enable(const char *key, bool enable)
{
    if (!kp_key_ok(key)) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_SKEY_ROOT_ENABLE), (long)enable);
}

static inline long sc_control_feature(const char *key, const char *name, int state)
{
    if (!kp_key_ok(key) || !name || !name[0]) return -EINVAL;
    return syscall(__NR_supercall, key, kp_ver_and_cmd(SUPERCALL_CONTROL_FEATURE), name, (long)state);
}

#endif /* _HUIJUI_KP_SUPERCALL_H_ */
