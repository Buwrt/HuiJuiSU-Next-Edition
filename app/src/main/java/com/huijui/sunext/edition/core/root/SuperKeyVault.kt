package com.huijui.sunext.edition.core.root

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * SuperKey 安全存储。
 *
 * SuperKey 的权限高于普通 root：任何本地进程只要猜中它就能直接调用
 * SuperCall 提权。因此这里：
 *  · 用 AndroidKeyStore 的 AES-256-GCM 密钥加密后再落盘；
 *  · 拒绝空值、短口令、以及 "su" 等已知默认密钥；
 *  · 源码里不内置任何默认 SuperKey。
 *
 * 修补 boot 镜像时写入内核的密钥，必须与这里保存的密钥一致。
 */
internal object SuperKeyVault {

    private const val KEY_ALIAS = "huijui_kp_superkey_v1"
    private const val PREFS = "huijui_kp_vault"
    private const val KEY_CIPHER = "cipher"
    private const val KEY_IV = "iv"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private val WEAK_KEYS = setOf(
        "su", "superkey", "12345678", "password", "huijuisu",
        "apatch", "admin", "00000000", "kernelpatch"
    )
    private val ALLOWED = Regex("""[A-Za-z0-9_.-]+""")

    @Volatile
    private var attached: Context? = null

    /** 建议在 Application.onCreate 显式调用；未调用时使用只读兜底。 */
    fun attach(context: Context) {
        attached = context.applicationContext
    }

    /**
     * 无显式 attach 时的兜底。仅用于读取已保存的密钥，不会创建或写入。
     * 若被系统隐藏 API 策略拦截，返回 null，Root 通道会安全降级而不是崩溃。
     */
    private fun context(): Context? = attached ?: runCatching {
        Class.forName("android.app.ActivityThread")
            .getMethod("currentApplication")
            .invoke(null) as? Context
    }.getOrNull()?.applicationContext?.also { attached = it }

    /** 返回错误原因；null 表示密钥可用。 */
    fun validate(key: String): String? = when {
        key.isEmpty() -> "SuperKey 不能为空"
        key.length < 8 -> "SuperKey 至少 8 位"
        key.length > 63 -> "SuperKey 不能超过 63 位"
        key.lowercase() in WEAK_KEYS -> "拒绝使用默认或弱 SuperKey"
        !ALLOWED.matches(key) -> "SuperKey 仅允许字母、数字、下划线、点、连字符"
        else -> null
    }

    fun put(context: Context? = null, key: String): Boolean {
        validate(key)?.let { return false }
        val ctx = (context ?: context()) ?: return false
        val secret = secretKey() ?: return false
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secret)
            val cipherText = cipher.doFinal(key.toByteArray(Charsets.UTF_8))
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString(KEY_CIPHER, Base64.encodeToString(cipherText, Base64.NO_WRAP))
                .commit()
        }.getOrDefault(false)
    }

    fun get(context: Context? = null): String? {
        val ctx = (context ?: context()) ?: return null
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val iv = prefs.getString(KEY_IV, null) ?: return null
        val cipherText = prefs.getString(KEY_CIPHER, null) ?: return null
        val secret = secretKey() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, secret,
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP))
            )
            String(cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)), Charsets.UTF_8)
        }.getOrNull()?.takeIf { validate(it) == null }
    }

    fun clear(context: Context? = null) {
        val ctx = (context ?: context()) ?: return
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun secretKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        generator.generateKey()
    }.getOrNull()
}
