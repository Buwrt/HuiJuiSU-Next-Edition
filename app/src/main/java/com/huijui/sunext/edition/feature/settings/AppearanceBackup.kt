package com.huijui.sunext.edition.feature.settings

import com.huijui.sunext.edition.AppIdentity
import java.io.StringReader
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Properties

/** A closed, portable allowlist. It contains no device state, media or filesystem locations. */
data class AppearanceBackup(
    val accent: String = "GREEN",
    val material: String = "GLASS",
    val animation: String = "SPRING",
    val animationScale: Float = 1f,
    val cornerRadius: Float = 24f,
    val wallpaperDim: Float = 0.2f,
    val wallpaperScale: String = "ZOOM",
    val language: String = "ZH_CN",
    val coreDim: Float = 0.48f,
    val coreBlur: Float = 0f,
    val corePalette: String = "moonlight",
    val coreCompact: Boolean = false
)

object AppearanceBackupCodec {
    const val MAX_BYTES = 64 * 1024
    private const val FORMAT = "huijui123.appearance"
    private val keys = setOf("format", "schema", "app.accent", "app.material", "app.animation",
        "app.animationScale", "app.cornerRadius", "app.wallpaperDim", "app.wallpaperScale",
        "app.language", "core.dim", "core.blur", "core.palette", "core.compact")
    private val accents = setOf("GREEN", "CYBER_BLUE", "FLAME_RED", "PURE_WHITE")
    private val materials = setOf("LIQUID_GLASS", "SOFT_GLASS", "GLASS", "SOLID", "NONE")
    private val animations = setOf("SPRING", "SMOOTH", "NONE")
    private val scales = setOf("FIT", "FILL", "ZOOM")
    private val languages = setOf("ZH_CN", "ZH_TW", "EN", "JA", "KO", "RU", "ZAKO")
    private val palettes = setOf("moonlight", "glacier", "rose")

    fun validate(value: AppearanceBackup): AppearanceBackup = value.also {
        require(it.accent in accents) { "备份中的主色无效" }
        require(it.material in materials) { "备份中的材质无效" }
        require(it.animation in animations) { "备份中的动画样式无效" }
        require(it.wallpaperScale in scales) { "备份中的壁纸缩放方式无效" }
        require(it.language in languages) { "备份中的语言无效" }
        require(it.corePalette in palettes) { "备份中的核心配色无效" }
        checkRange(it.animationScale, 0.5f..2f, "动画速度")
        checkRange(it.cornerRadius, 0f..40f, "卡片圆角")
        checkRange(it.wallpaperDim, 0f..0.9f, "全局遮罩")
        checkRange(it.coreDim, 0.25f..0.85f, "核心遮罩")
        checkRange(it.coreBlur, 0f..24f, "核心模糊")
    }

    fun encode(value: AppearanceBackup): ByteArray {
        val safe = validate(value)
        val properties = Properties().apply {
            setProperty("format", FORMAT); setProperty("schema", "1")
            setProperty("app.accent", safe.accent); setProperty("app.material", safe.material)
            setProperty("app.animation", safe.animation); setProperty("app.animationScale", safe.animationScale.toString())
            setProperty("app.cornerRadius", safe.cornerRadius.toString()); setProperty("app.wallpaperDim", safe.wallpaperDim.toString())
            setProperty("app.wallpaperScale", safe.wallpaperScale); setProperty("app.language", safe.language)
            setProperty("core.dim", safe.coreDim.toString()); setProperty("core.blur", safe.coreBlur.toString())
            setProperty("core.palette", safe.corePalette); setProperty("core.compact", safe.coreCompact.toString())
        }
        val writer = StringWriter()
        properties.store(writer, "${AppIdentity.NAME_EN} appearance settings")
        return writer.toString().toByteArray(Charsets.UTF_8).also {
            require(it.size <= MAX_BYTES) { "外观备份超过 64 KiB" }
        }
    }

    fun decode(bytes: ByteArray): AppearanceBackup {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES) { "请选择非空且不超过 64 KiB 的外观备份" }
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try { decoder.decode(ByteBuffer.wrap(bytes)).toString() }
            catch (_: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("备份必须是 UTF-8 文本") }
        val properties = object : Properties() {
            override fun put(key: Any, value: Any): Any? {
                require(!containsKey(key)) { "备份包含重复字段：${key.toString().take(80)}" }
                return super.put(key, value)
            }
        }
        try { properties.load(StringReader(text)) }
        catch (failure: IllegalArgumentException) { throw IllegalArgumentException("备份格式无效：${failure.message}", failure) }
        require(properties.stringPropertyNames() == keys) { "备份字段不完整，或包含不支持的字段" }
        require(properties.getProperty("format") == FORMAT) { "这不是${AppIdentity.NAME}的外观备份" }
        require(properties.getProperty("schema") == "1") { "暂不支持此备份版本" }
        fun number(key: String): Float = properties.getProperty(key).toFloatOrNull()
            ?: throw IllegalArgumentException("备份数值无效：$key")
        val compact = when (properties.getProperty("core.compact")) {
            "true" -> true
            "false" -> false
            else -> throw IllegalArgumentException("备份中的紧凑卡片开关无效")
        }
        return validate(AppearanceBackup(
            accent = properties.getProperty("app.accent"), material = properties.getProperty("app.material"),
            animation = properties.getProperty("app.animation"), animationScale = number("app.animationScale"),
            cornerRadius = number("app.cornerRadius"), wallpaperDim = number("app.wallpaperDim"),
            wallpaperScale = properties.getProperty("app.wallpaperScale"), language = properties.getProperty("app.language"),
            coreDim = number("core.dim"), coreBlur = number("core.blur"),
            corePalette = properties.getProperty("core.palette"), coreCompact = compact
        ))
    }

    private fun checkRange(value: Float, range: ClosedFloatingPointRange<Float>, label: String) {
        require(value.isFinite() && value in range) { "备份中的${label}超出允许范围" }
    }
}
