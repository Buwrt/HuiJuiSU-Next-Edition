package com.huijui.sunext.edition.core.root

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 多镜像刷入调度。
 *
 * 🔴 重构前「刷入镜像」是**必然失败**的，原因是外部依赖根本不存在：
 *
 *   旧代码两步都调 `huijui_boot`：
 *     HuijuiShell.exec("huijui_boot detect '<img>'")
 *     HuijuiShell.execStreaming("huijui_boot flash '<img>' '<part>'")
 *
 *   但整个工程里没有任何地方产出这个二进制 —— `core/root/native/CMakeLists.txt`
 *   只 build 了 `hsud / huijuisud / huijuiinit / hsud_cli`，
 *   `boot_tool/huijui_boot.c` 只是一份没接进构建的源码，assets 里也没有。
 *   于是每次刷入都是 `sh: huijui_boot: not found`，被包装成"刷入失败"。
 *
 * 现在两步都改用工程内已有的能力：
 *   识别 → 与检测页面共用有界 AOSP 镜像头校验，按镜像内容区分 boot/init_boot/vendor_boot
 *   写入 → `InstallIo.writeImage()`，dd + conv=fsync + sync + 全长回读 SHA-256
 *
 * 四阶段结构、预检、备份、失败回滚全部保留。
 */
object HuijuiFlashManager {

    data class FlashTask(
        val uri: Uri,
        val fileName: String,
        val taskId: String
    )
    data class FlashResult(
        val fileName: String,
        val targetPartition: String,
        val success: Boolean,
        val log: String,
        val taskId: String
    )

    private sealed class PrepareOutcome {
        abstract val original: FlashTask
        abstract val targetPartition: String

        data class Ok(
            override val original: FlashTask,
            override val targetPartition: String,
            val localFile: File,
            val warning: String = "",
            val backup: PartitionBackupManager.BackupResult? = null
        ) : PrepareOutcome()

        data class Fail(
            override val original: FlashTask,
            override val targetPartition: String,
            val reason: String
        ) : PrepareOutcome()
    }

    suspend fun flashMultipleImages(
        context: Context,
        tasks: List<FlashTask>,
        advancedMode: Boolean = false,
        onTranslated: (FlashLogTranslator.TranslatedLine) -> Unit = {}
    ): List<FlashResult> = withContext(Dispatchers.IO) {
        if (tasks.isEmpty()) return@withContext emptyList()
        if (tasks.any { it.taskId.isBlank() } || tasks.map { it.taskId }.distinct().size != tasks.size) {
            return@withContext tasks.map { FlashResult(it.fileName, "blocked", false, "任务标识缺失或重复，未执行刷入", it.taskId) }
        }

        // ===== Phase 0: 环境预检 =====
        val initialLayout = PartitionDetector.detect()
        val preflight = FlashGuard.preflightEnvironment(context, advancedMode, initialLayout)
        if (!preflight.passed) {
            val log = buildString {
                append("🛡️ 预检未通过：\n")
                preflight.errors.forEach { append("· $it\n") }
            }
            onTranslated(FlashLogTranslator.TranslatedLine.Result(false, log))
            return@withContext tasks.map { FlashResult(it.fileName, "blocked", false, log, taskId = it.taskId) }
        }

        val cacheDir = File(context.cacheDir, "flash_images").apply { mkdirs() }

        // ===== Phase 1: 并行准备 =====
        onTranslated(FlashLogTranslator.TranslatedLine.Text("正在检查 ${tasks.size} 个镜像…"))
        val prepared = tasks.map { task ->
            async { prepareOne(context, task, cacheDir, initialLayout) }
        }.awaitAll()

        val oks = prepared.filterIsInstance<PrepareOutcome.Ok>()
        val fails = prepared.filterIsInstance<PrepareOutcome.Fail>()

        if (fails.isNotEmpty()) {
            oks.forEach { runCatching { it.localFile.delete() } }
            val failNames = fails.joinToString { it.original.fileName }
            onTranslated(
                FlashLogTranslator.TranslatedLine.Result(
                    false, "同批次有文件准备失败（$failNames），全部拒绝"
                )
            )
            return@withContext prepared.map {
                when (it) {
                    is PrepareOutcome.Ok -> FlashResult(
                        it.original.fileName, it.targetPartition, false,
                        "同批次有文件准备失败，全部拒绝", taskId = it.original.taskId
                    )
                    is PrepareOutcome.Fail -> FlashResult(
                        it.original.fileName, it.targetPartition, false, it.reason,
                        taskId = it.original.taskId
                    )
                }
            }
        }

        val duplicateTargets = oks.groupingBy { it.targetPartition }.eachCount().filterValues { it > 1 }.keys
        if (duplicateTargets.isNotEmpty()) {
            oks.forEach { runCatching { it.localFile.delete() } }
            val reason = "同批次多个镜像指向同一分区（${duplicateTargets.joinToString()}），全部拒绝；请每个分区只选择一个镜像"
            onTranslated(FlashLogTranslator.TranslatedLine.Result(false, reason))
            return@withContext tasks.map { FlashResult(it.fileName, "blocked", false, reason, it.taskId) }
        }

        // Keep one coordinator lock from backup through commit/rollback. Every write
        // uses the exact node that was backed up; A/B images never fall back to an
        // unsuffixed alias.
        PartitionOperationCoordinator.mutex.withLock {
            val operationLayout = PartitionDetector.detect()
            val backedUp = mutableListOf<PrepareOutcome.Ok>()
            var backupFailure: String? = null
            for (ok in oks) {
                val expected = initialLayout.resolve(ok.targetPartition).entry
                val target = operationLayout.resolve(ok.targetPartition)
                val entry = target.entry
                if (entry == null || expected == null || operationLayout.slot != initialLayout.slot ||
                    entry.canonicalPath != expected.canonicalPath || entry.sizeBytes != expected.sizeBytes ||
                    entry.readOnly != false) {
                    backupFailure = target.error ?: "镜像准备期间分区布局、容量、槽位或可写状态发生变化，请重新检测"
                    break
                }
                onTranslated(FlashLogTranslator.TranslatedLine.Text("正在备份 ${ok.targetPartition}…"))
                val backup = PartitionBackupManager.backupLocked(ok.targetPartition,
                    fixedSlot = operationLayout.slot, fixedDevice = entry.path)
                if (!backup.success || backup.device == null || backup.slot == null ||
                    backup.canonicalPath != entry.canonicalPath) {
                    backupFailure = backup.message.ifBlank { "备份没有绑定到明确的分区设备和槽位" }
                    break
                }
                backedUp += ok.copy(backup = backup)
            }

            if (backupFailure != null) {
                oks.forEach { runCatching { it.localFile.delete() } }
                onTranslated(FlashLogTranslator.TranslatedLine.Result(false, "备份失败：$backupFailure"))
                return@withLock prepared.map {
                    when (it) {
                        is PrepareOutcome.Ok -> FlashResult(it.original.fileName, it.targetPartition, false,
                            "🛡️ 备份失败：$backupFailure", taskId = it.original.taskId)
                        is PrepareOutcome.Fail -> FlashResult(it.original.fileName, it.targetPartition, false,
                            it.reason, taskId = it.original.taskId)
                    }
                }
            }

            val activeSlot = PartitionBackupManager.readSlot()
            if (activeSlot == null || backedUp.any { it.backup?.slot != activeSlot }) {
                oks.forEach { runCatching { it.localFile.delete() } }
                val reason = "备份完成后槽位状态发生变化或无法确认；未写入任何分区"
                onTranslated(FlashLogTranslator.TranslatedLine.Result(false, reason))
                return@withLock prepared.map {
                    when (it) {
                        is PrepareOutcome.Ok -> FlashResult(it.original.fileName, it.targetPartition, false,
                            reason, taskId = it.original.taskId)
                        is PrepareOutcome.Fail -> FlashResult(it.original.fileName, it.targetPartition, false,
                            it.reason, taskId = it.original.taskId)
                    }
                }
            }

            val sorted = backedUp.sortedBy { priorityOf(it.targetPartition) }
            val byTask = sorted.associateBy { it.original.taskId }
            val steps = sorted.map { ok ->
                val backup = checkNotNull(ok.backup)
                FlashBatchTransaction.Step(
                    taskId = ok.original.taskId,
                    partition = ok.targetPartition,
                    device = checkNotNull(backup.device),
                    backupPath = backup.backupPath
                )
            }
            val transaction = FlashBatchTransaction.execute(
                steps = steps,
                write = { step ->
                    val ok = byTask.getValue(step.taskId)
                    onTranslated(FlashLogTranslator.TranslatedLine.Text(
                        "正在刷入 ${step.partition}（${byTask.keys.indexOf(step.taskId) + 1}/${steps.size}）…"
                    ))
                    val write = InstallIo.writeImageLocked(ok.localFile.absolutePath, step.device,
                        expectedCanonical = checkNotNull(ok.backup?.canonicalPath))
                    FlashBatchTransaction.WriteAttempt(write.ok, write.output)
                },
                restore = { step ->
                    onTranslated(FlashLogTranslator.TranslatedLine.Text("正在回滚 ${step.partition}…"))
                    val restored = PartitionBackupManager.restoreLocked(step.partition, step.backupPath)
                    FlashBatchTransaction.RollbackAttempt(
                        restored,
                        if (restored) "${step.partition} 已恢复到备份状态"
                        else "回滚失败，请手动恢复备份：${step.backupPath}"
                    )
                }
            )
            oks.forEach { runCatching { it.localFile.delete() } }

            val resultMap = transaction.associate { outcome ->
                val ok = byTask.getValue(outcome.step.taskId)
                val backup = checkNotNull(ok.backup)
                val succeeded = outcome.written && !outcome.rollbackAttempted
                val log = buildString {
                    if (ok.warning.isNotBlank()) appendLine(ok.warning)
                    appendLine("目标设备：${outcome.step.device}")
                    appendLine(outcome.message)
                    if (outcome.rollbackAttempted) {
                        appendLine(if (outcome.rollbackSucceeded == true) "✅ 已回滚" else "⚠️ 回滚失败")
                        appendLine(outcome.rollbackMessage.orEmpty())
                    }
                    append(backup.message)
                }
                outcome.step.taskId to FlashResult(
                    ok.original.fileName, ok.targetPartition, succeeded, log, taskId = ok.original.taskId
                ).also {
                    onTranslated(FlashLogTranslator.TranslatedLine.Result(succeeded, log))
                }
            }.toMutableMap()

            for (failed in prepared.filterIsInstance<PrepareOutcome.Fail>()) {
                resultMap[failed.original.taskId] = FlashResult(
                    failed.original.fileName, failed.targetPartition, false, failed.reason,
                    taskId = failed.original.taskId
                )
            }
            tasks.map { task -> resultMap[task.taskId] ?: FlashResult(
                task.fileName, "unknown", false, "未处理", taskId = task.taskId
            ) }
        }
    }

    private suspend fun prepareOne(
        context: Context,
        task: FlashTask,
        cacheDir: File,
        layout: PartitionLayout.Snapshot
    ): PrepareOutcome {
        var stagedFile: File? = null
        var retainFile = false
        return try {
            val localFile = FlashFileStager.create(cacheDir)
            stagedFile = localFile
            context.contentResolver.openInputStream(task.uri)?.use { input ->
                FileOutputStream(localFile).use { output -> FlashFileStager.copyBounded(input, output) }
            } ?: error("无法读取所选镜像")

            val targetPartition = FlashImagePolicy.classify(localFile)
                ?: return PrepareOutcome.Fail(task, "unknown", "镜像头无效、内容截断或格式不支持（支持 boot/init_boot v3/v4、vendor_boot v3/v4、dtbo）")

            if (FlashSafetyPolicy.requiresDeviceIdentity(targetPartition)) {
                return PrepareOutcome.Fail(task, targetPartition,
                    "仅凭镜像结构无法验证 vendor_boot/dtbo 属于当前机型与固件；为避免写入不兼容启动组件，已拒绝")
            }

            val validation = FlashGuard.validatePartition(targetPartition)
            if (!validation.allowed) {
                localFile.delete()
                return PrepareOutcome.Fail(task, targetPartition, "🛡️ 拒绝刷入：${validation.reason}")
            }

            val detected = layout.resolve(targetPartition)
            val target = detected.entry ?: return PrepareOutcome.Fail(task, targetPartition,
                detected.error ?: "未检测到目标分区")
            if (target.readOnly != false) return PrepareOutcome.Fail(task, targetPartition,
                "目标分区为只读或无法确认可写状态，已拒绝刷入")
            if (localFile.length() > target.sizeBytes) return PrepareOutcome.Fail(task, targetPartition,
                "镜像超过实际检测的分区容量（${target.sizeBytes} 字节），已拒绝刷入")

            if (!FlashGuard.validateFileSize(localFile.absolutePath, targetPartition)) {
                val sizeMb = localFile.length() / 1024 / 1024
                localFile.delete()
                return PrepareOutcome.Fail(
                    task, targetPartition,
                    "🛡️ 拒绝刷入：文件 ${sizeMb}MB 超出 $targetPartition 上限"
                )
            }

            var gkiWarning = ""
            if (targetPartition == "boot" || targetPartition == "init_boot") {
                val gki = GkiChecker.checkImage(localFile.absolutePath)
                val compatibilityError = FlashSafetyPolicy.kernelError(gki.canCheck, gki.matched)
                if (compatibilityError != null) {
                    return PrepareOutcome.Fail(task, targetPartition, "🛡️ ${gki.message}；$compatibilityError")
                }
                gkiWarning = "⚠️ ${gki.message}。这只能校验内核 release，不能证明机型/固件兼容；只使用本机当前固件的镜像。"
            }

            retainFile = true
            PrepareOutcome.Ok(task, targetPartition, localFile, warning = gkiWarning)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            PrepareOutcome.Fail(task, "error", "准备阶段异常：${e.message ?: "Unknown"}")
        } finally {
            if (!retainFile) stagedFile?.delete()
        }
    }

    private fun priorityOf(partition: String): Int = when (partition) {
        "dtbo" -> 0
        "vendor_boot" -> 1
        "boot", "init_boot" -> 2
        else -> 99
    }

}
