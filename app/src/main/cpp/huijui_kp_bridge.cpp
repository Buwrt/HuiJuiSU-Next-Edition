/* SPDX-License-Identifier: GPL-2.0-or-later */
/*
 * HuiJuiSU Next Edition —— KernelPatch / APatch 内核级 Root 主通道。
 *
 * 上游：bmax121/APatch 的 app/src/main/cpp/apjni.cpp（协议与命令码）
 * 本项目使用自己的包名 com.huijui.sunext.edition，界面与工程骨架保持原样。
 *
 * 安全约定（重要）：
 *  1. 所有 SuperCall 必须由用户提供、长度 >= 8、且不等于 "su" 的 SuperKey 认证；
 *  2. 绝不实现 APatch 里「key 为空则回退 sc_ready("su")」的兼容分支；
 *  3. 绝不把 SuperKey 写死、写进日志、写进任何默认配置；
 *  4. KPM 加载/卸载/控制只转发内核，不在用户态伪造结果。
 */

#include <jni.h>
#include <android/log.h>
#include <unistd.h>
#include <cstring>
#include <cstdlib>
#include <cstdio>
#include <cctype>
#include <string>
#include <vector>

#include "supercall.h"

#define TAG "HuiJuiKP"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

class JStr {
public:
    JStr(JNIEnv *env, jstring s) : env_(env), ref_(s),
        ptr_(s ? env->GetStringUTFChars(s, nullptr) : nullptr) {}
    ~JStr() { if (ref_ && ptr_) env_->ReleaseStringUTFChars(ref_, ptr_); }
    const char *c() const { return ptr_ ? ptr_ : ""; }
    bool ok() const { return ptr_ && ptr_[0]; }
    JStr(const JStr &) = delete;
    JStr &operator=(const JStr &) = delete;
private:
    JNIEnv *env_;
    jstring ref_;
    const char *ptr_;
};

/** 与 core/root/uapi/supercall.h 的 kp_key_ok 保持一致，JNI 入口再守一道。 */
bool keyOk(const char *key) {
    if (!key || !key[0]) return false;
    size_t n = strlen(key);
    if (n < 8 || n >= SUPERCALL_KEY_MAX_LEN) return false;
    if (strcmp(key, "su") == 0 || strcmp(key, "superkey") == 0 ||
        strcmp(key, "12345678") == 0 || strcmp(key, "password") == 0) return false;
    return true;
}

const char *checkedKey(JStr &s) {
    const char *k = s.c();
    if (!keyOk(k)) {
        LOGE("拒绝调用：SuperKey 缺失、过短或为已知弱密钥");
        return nullptr;
    }
    return k;
}

void fillProfile(struct su_profile *p, uid_t uid, uid_t to_uid, const char *sctx) {
    memset(p, 0, sizeof(*p));
    p->uid = uid;
    p->to_uid = to_uid;
    const char *ctx = (sctx && sctx[0]) ? sctx : ALL_ALLOW_SCONTEXT_MAGISK;
    snprintf(p->scontext, sizeof(p->scontext), "%s", ctx);
}

}  // namespace

extern "C" {

static jboolean kpReady(JNIEnv *env, jobject, jstring key) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    return s && sc_ready(s) ? JNI_TRUE : JNI_FALSE;
}

static jlong kpVersion(JNIEnv *env, jobject, jstring key) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    return s ? (jlong)sc_kp_ver(s) : 0;
}

static jlong kpSu(JNIEnv *env, jobject, jstring key, jint to_uid, jstring sctx) {
    JStr k(env, key), c(env, sctx);
    const char *s = checkedKey(k);
    if (!s) return -EINVAL;
    struct su_profile p{};
    fillProfile(&p, getuid(), (uid_t)to_uid, c.c());
    return (jlong)sc_su(s, &p);
}

static jlong kpGrantSu(JNIEnv *env, jobject, jstring key, jint uid, jint to_uid, jstring sctx) {
    JStr k(env, key), c(env, sctx);
    const char *s = checkedKey(k);
    if (!s) return -EINVAL;
    struct su_profile p{};
    fillProfile(&p, (uid_t)uid, (uid_t)to_uid, c.c());
    return (jlong)sc_su_grant_uid(s, &p);
}

static jlong kpRevokeSu(JNIEnv *env, jobject, jstring key, jint uid) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    return s ? (jlong)sc_su_revoke_uid(s, (uid_t)uid) : -EINVAL;
}

static jintArray kpSuUids(JNIEnv *env, jobject, jstring key) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    if (!s) return env->NewIntArray(0);
    long num = sc_su_uid_nums(s);
    if (num <= 0 || num > 100000) return env->NewIntArray(0);
    std::vector<uid_t> uids((size_t)num, 0);
    long n = sc_su_allow_uids(s, uids.data(), (int)num);
    if (n <= 0 || n > num) return env->NewIntArray(0);
    jintArray out = env->NewIntArray((jsize)n);
    std::vector<jint> tmp((size_t)n);
    for (long i = 0; i < n; i++) tmp[(size_t)i] = (jint)uids[(size_t)i];
    env->SetIntArrayRegion(out, 0, (jsize)n, tmp.data());
    return out;
}

static jlong kpLoadKpm(JNIEnv *env, jobject, jstring key, jstring path, jstring args) {
    JStr k(env, key), p(env, path), a(env, args);
    const char *s = checkedKey(k);
    if (!s || !p.ok()) return -EINVAL;
    return (jlong)sc_kpm_load(s, p.c(), a.ok() ? a.c() : "", nullptr);
}

static jlong kpUnloadKpm(JNIEnv *env, jobject, jstring key, jstring name) {
    JStr k(env, key), n(env, name);
    const char *s = checkedKey(k);
    if (!s || !n.ok()) return -EINVAL;
    return (jlong)sc_kpm_unload(s, n.c(), nullptr);
}

/** 返回 "<rc>|<内核回显>"，避免一次 control 被重复执行。 */
static jstring kpControlKpm(JNIEnv *env, jobject, jstring key, jstring name, jstring args) {
    JStr k(env, key), n(env, name), a(env, args);
    const char *s = checkedKey(k);
    char buf[4096] = {0};
    long rc = -EINVAL;
    if (s && n.ok() && a.ok()) rc = sc_kpm_control(s, n.c(), a.c(), buf, sizeof(buf));
    char out[4200];
    snprintf(out, sizeof(out), "%ld|%s", rc, buf);
    return env->NewStringUTF(out);
}

static jlong kpKpmNums(JNIEnv *env, jobject, jstring key) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    return s ? (jlong)sc_kpm_nums(s) : -EINVAL;
}

static jstring kpKpmList(JNIEnv *env, jobject, jstring key) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    char buf[4096] = {0};
    if (s) sc_kpm_list(s, buf, sizeof(buf));
    return env->NewStringUTF(buf);
}

static jstring kpKpmInfo(JNIEnv *env, jobject, jstring key, jstring name) {
    JStr k(env, key), n(env, name);
    const char *s = checkedKey(k);
    char buf[1024] = {0};
    if (s && n.ok()) sc_kpm_info(s, n.c(), buf, sizeof(buf));
    return env->NewStringUTF(buf);
}

static jlong kpSetSuperKey(JNIEnv *env, jobject, jstring key, jstring next) {
    JStr k(env, key), n(env, next);
    const char *s = checkedKey(k);
    if (!s || !keyOk(n.c())) return -EINVAL;
    return (jlong)sc_skey_set(s, n.c());
}

static jlong kpSafemode(JNIEnv *env, jobject, jstring key) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    return s ? (jlong)sc_su_get_safemode(s) : -EINVAL;
}

static jlong kpControlFeature(JNIEnv *env, jobject, jstring key, jstring name, jint state) {
    JStr k(env, key), n(env, name);
    const char *s = checkedKey(k);
    if (!s || !n.ok()) return -EINVAL;
    return (jlong)sc_control_feature(s, n.c(), (int)state);
}

/* ---------- 内核级隐藏：排除名单 / su 路径 / 全放行 scontext ---------- */

static jlong kpSetExclude(JNIEnv *env, jobject, jstring key, jint uid, jint exclude) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    if (!s || uid < 0) return -EINVAL;
    return (jlong)sc_set_ap_mod_exclude(s, (uid_t)uid, exclude ? 1 : 0);
}

static jint kpGetExclude(JNIEnv *env, jobject, jstring key, jint uid) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    if (!s || uid < 0) return 0;
    return (jint)sc_get_ap_mod_exclude(s, (uid_t)uid);
}

/** 返回排除名单里的 uid 数组；内核返回的是已列出的 id 个数。 */
static jlongArray kpListExclude(JNIEnv *env, jobject, jstring key) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    if (!s) return env->NewLongArray(0);
    long ids[256] = {0};
    long n = sc_kstorage_list_ids(s, KSTORAGE_EXCLUDE_LIST_GROUP, ids, 256);
    if (n <= 0 || n > 256) return env->NewLongArray(0);
    jlongArray out = env->NewLongArray((jsize)n);
    std::vector<jlong> tmp((size_t)n);
    for (long i = 0; i < n; i++) tmp[(size_t)i] = (jlong)ids[i];
    env->SetLongArrayRegion(out, 0, (jsize)n, tmp.data());
    return out;
}

static jstring kpSuGetPath(JNIEnv *env, jobject, jstring key) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    char buf[SU_PATH_MAX_LEN] = {0};
    if (s) sc_su_get_path(s, buf, (int)sizeof(buf));
    return env->NewStringUTF(buf);
}

static jlong kpSuResetPath(JNIEnv *env, jobject, jstring key, jstring path) {
    JStr k(env, key), p(env, path);
    const char *s = checkedKey(k);
    if (!s || !p.ok()) return -EINVAL;
    // 路径只放行 /system/bin 与 /system/usr 下的安全字符，避免把任意字符串塞进内核
    const char *v = p.c();
    if (strncmp(v, "/system/bin/", 12) != 0 && strncmp(v, "/system/usr/", 12) != 0) return -EINVAL;
    if (strlen(v) >= SU_PATH_MAX_LEN) return -EINVAL;
    for (const char *c = v; *c; ++c) {
        if (!(std::isalnum((unsigned char)*c) || *c == '/' || *c == '_' || *c == '.' || *c == '-'))
            return -EINVAL;
    }
    return (jlong)sc_su_reset_path(s, v);
}

static jstring kpGetAllAllowSctx(JNIEnv *env, jobject, jstring key) {
    JStr k(env, key);
    const char *s = checkedKey(k);
    char buf[SUPERCALL_SCONTEXT_LEN + 1] = {0};
    if (s) sc_su_get_all_allow_sctx(s, buf, (int)sizeof(buf));
    return env->NewStringUTF(buf);
}

/** 传空串清空「全放行 scontext」，收紧到只剩 su 名单授权。 */
static jlong kpSetAllAllowSctx(JNIEnv *env, jobject, jstring key, jstring sctx) {
    JStr k(env, key), c(env, sctx);
    const char *s = checkedKey(k);
    if (!s) return -EINVAL;
    if (c.c()[0] && strlen(c.c()) > SUPERCALL_SCONTEXT_LEN) return -EINVAL;
    return (jlong)sc_su_reset_all_allow_sctx(s, c.c());
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK || !env) {
        return JNI_ERR;
    }
    jclass clazz = env->FindClass("com/huijui/sunext/edition/core/root/KernelPatchNatives");
    if (!clazz) {
        LOGE("找不到 KernelPatchNatives 类");
        return JNI_ERR;
    }
    static const JNINativeMethod methods[] = {
        {"nativeReady",             "(Ljava/lang/String;)Z",                       reinterpret_cast<void *>(&kpReady)},
        {"nativeKernelPatchVersion","(Ljava/lang/String;)J",                       reinterpret_cast<void *>(&kpVersion)},
        {"nativeSu",                "(Ljava/lang/String;ILjava/lang/String;)J",     reinterpret_cast<void *>(&kpSu)},
        {"nativeGrantSu",           "(Ljava/lang/String;IILjava/lang/String;)J",   reinterpret_cast<void *>(&kpGrantSu)},
        {"nativeRevokeSu",          "(Ljava/lang/String;I)J",                       reinterpret_cast<void *>(&kpRevokeSu)},
        {"nativeSuUids",            "(Ljava/lang/String;)[I",                       reinterpret_cast<void *>(&kpSuUids)},
        {"nativeLoadKpm",           "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)J", reinterpret_cast<void *>(&kpLoadKpm)},
        {"nativeUnloadKpm",         "(Ljava/lang/String;Ljava/lang/String;)J",       reinterpret_cast<void *>(&kpUnloadKpm)},
        {"nativeControlKpm",        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", reinterpret_cast<void *>(&kpControlKpm)},
        {"nativeKpmNums",           "(Ljava/lang/String;)J",                        reinterpret_cast<void *>(&kpKpmNums)},
        {"nativeKpmList",           "(Ljava/lang/String;)Ljava/lang/String;",        reinterpret_cast<void *>(&kpKpmList)},
        {"nativeKpmInfo",           "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", reinterpret_cast<void *>(&kpKpmInfo)},
        {"nativeSetSuperKey",       "(Ljava/lang/String;Ljava/lang/String;)J",       reinterpret_cast<void *>(&kpSetSuperKey)},
        {"nativeSuGetSafemode",     "(Ljava/lang/String;)J",                        reinterpret_cast<void *>(&kpSafemode)},
        {"nativeControlFeature",    "(Ljava/lang/String;Ljava/lang/String;I)J",      reinterpret_cast<void *>(&kpControlFeature)},
        {"nativeSetExclude",        "(Ljava/lang/String;II)J",                       reinterpret_cast<void *>(&kpSetExclude)},
        {"nativeGetExclude",        "(Ljava/lang/String;I)I",                        reinterpret_cast<void *>(&kpGetExclude)},
        {"nativeListExclude",       "(Ljava/lang/String;)[J",                        reinterpret_cast<void *>(&kpListExclude)},
        {"nativeSuGetPath",         "(Ljava/lang/String;)Ljava/lang/String;",        reinterpret_cast<void *>(&kpSuGetPath)},
        {"nativeSuResetPath",       "(Ljava/lang/String;Ljava/lang/String;)J",       reinterpret_cast<void *>(&kpSuResetPath)},
        {"nativeGetAllAllowSctx",   "(Ljava/lang/String;)Ljava/lang/String;",        reinterpret_cast<void *>(&kpGetAllAllowSctx)},
        {"nativeSetAllAllowSctx",   "(Ljava/lang/String;Ljava/lang/String;)J",       reinterpret_cast<void *>(&kpSetAllAllowSctx)},
    };
    if (env->RegisterNatives(clazz, methods, sizeof(methods) / sizeof(methods[0])) < 0) {
        LOGE("注册 KernelPatch native 方法失败");
        return JNI_ERR;
    }
    LOGI("KernelPatch SuperCall 通道已就绪（KPM 支持已启用）");
    return JNI_VERSION_1_6;
}

}  // extern "C"
