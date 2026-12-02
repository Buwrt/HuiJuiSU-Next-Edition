package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal object FlashBatchTransaction {
    data class Step(
        val taskId: String,
        val partition: String,
        val device: String,
        val backupPath: String
    )

    data class WriteAttempt(val success: Boolean, val message: String)
    data class RollbackAttempt(val success: Boolean, val message: String)
    data class Result(
        val step: Step,
        val attempted: Boolean,
        val written: Boolean,
        val rollbackAttempted: Boolean,
        val rollbackSucceeded: Boolean?,
        val message: String,
        val rollbackMessage: String? = null
    )

    /** Stop at the first failure and restore all possibly touched partitions in reverse order. */
    suspend fun execute(
        steps: List<Step>,
        write: suspend (Step) -> WriteAttempt,
        restore: suspend (Step) -> RollbackAttempt
    ): List<Result> {
        val written = mutableListOf<Step>()
        val successfulMessages = mutableMapOf<String, String>()
        for ((index, step) in steps.withIndex()) {
            val attempt = try {
                write(step)
            } catch (cancelled: CancellationException) {
                restoreAll(listOf(step) + written.asReversed(), restore)
                throw cancelled
            } catch (failure: Exception) {
                WriteAttempt(false, failure.message ?: "写入发生异常")
            }

            if (attempt.success) {
                written += step
                successfulMessages[step.taskId] = attempt.message
                continue
            }

            val rollbackSteps = listOf(step) + written.asReversed()
            val rollbacks = restoreAll(rollbackSteps, restore).associateBy { it.first.taskId }
            return steps.mapIndexed { resultIndex, candidate ->
                when {
                    resultIndex == index -> {
                        val rollback = rollbacks[candidate.taskId]?.second
                        Result(candidate, attempted = true, written = false, rollbackAttempted = true,
                            rollbackSucceeded = rollback?.success, message = attempt.message,
                            rollbackMessage = rollback?.message ?: "未取得回滚结果")
                    }
                    candidate in written -> {
                        val rollback = rollbacks[candidate.taskId]?.second
                        Result(candidate, attempted = true, written = true, rollbackAttempted = true,
                            rollbackSucceeded = rollback?.success,
                            message = "本批次后续分区失败；此前写入结果：${successfulMessages[candidate.taskId].orEmpty()}",
                            rollbackMessage = rollback?.message ?: "未取得回滚结果")
                    }
                    else -> Result(candidate, attempted = false, written = false, rollbackAttempted = false,
                        rollbackSucceeded = null, message = "前序分区失败，本项未写入")
                }
            }
        }
        return steps.map { Result(it, attempted = true, written = true, rollbackAttempted = false,
            rollbackSucceeded = null, message = successfulMessages[it.taskId] ?: "写入并校验成功") }
    }

    private suspend fun restoreAll(
        steps: List<Step>,
        restore: suspend (Step) -> RollbackAttempt
    ): List<Pair<Step, RollbackAttempt>> = withContext(NonCancellable) {
        steps.map { step ->
            val attempt = try {
                restore(step)
            } catch (failure: Throwable) {
                RollbackAttempt(false, failure.message ?: "回滚发生异常")
            }
            step to attempt
        }
    }
}
