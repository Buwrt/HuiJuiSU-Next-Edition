package com.huijui.sunext.edition.core.utils

import android.content.SharedPreferences
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AppSettingsPersistenceTest {
    @Test fun flushCommitsTheLatestSnapshotInsteadOfOnlyPublishingInMemory() {
        val writes = RecordingPreferences(commitResult = true)
        val previousDim = AppSettings.wallpaperDimAlpha
        try {
            withPreferences(writes.value) {
                AppSettings.wallpaperDimAlpha = 0.37f
                AppSettings.save()
                assertTrue(AppSettings.flushPending())
                assertEquals(1, writes.commitCalls.get())
                assertEquals(0.37f, writes.committed.get()?.get("wallpaper_dim"))
                assertEquals(AppSettings.materialStyle.name, writes.committed.get()?.get("material_style"))
            }
        } finally {
            AppSettings.wallpaperDimAlpha = previousDim
        }
    }

    @Test fun failedCommitReturnsFalseAndSchedulesARetry() {
        val writes = RecordingPreferences(commitResult = false)
        withPreferences(writes.value) {
            assertFalse(AppSettings.flushPending())
            assertEquals(1, writes.commitCalls.get())
            assertNull(writes.committed.get())
            assertNotNull(saveJobField.get(null))
        }
    }

    @Test fun commitExceptionDoesNotEscapeTheLifecycleFlush() {
        val writes = RecordingPreferences(commitFailure = IOException("disk unavailable"))
        withPreferences(writes.value) {
            assertFalse(AppSettings.flushPending())
            assertEquals(1, writes.commitCalls.get())
            assertNull(writes.committed.get())
            assertNotNull(saveJobField.get(null))
        }
    }

    private fun withPreferences(preferences: SharedPreferences, block: () -> Unit) {
        val previousPreferences = preferencesField.get(null)
        val previousJob = saveJobField.get(null) as? Job
        runBlocking { previousJob?.cancelAndJoin() }
        preferencesField.set(null, preferences)
        saveJobField.set(null, null)
        try {
            block()
        } finally {
            // A failed flush enqueues a debounced retry: stop it before restoring singleton state.
            val pending = saveJobField.get(null) as? Job
            runBlocking { pending?.cancelAndJoin() }
            preferencesField.set(null, previousPreferences)
            saveJobField.set(null, previousJob)
        }
    }

    private class RecordingPreferences(
        private val commitResult: Boolean = true,
        private val commitFailure: Exception? = null
    ) {
        val commitCalls = AtomicInteger()
        val committed = AtomicReference<Map<String, Any?>>()
        val value = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, _ ->
            check(method.name == "edit") { "Unexpected preference call: ${method.name}" }
            val snapshot = mutableMapOf<String, Any?>()
            lateinit var editor: SharedPreferences.Editor
            editor = Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java)
            ) { _, editorMethod, arguments ->
                when {
                    editorMethod.name.startsWith("put") -> {
                        snapshot[arguments!![0] as String] = arguments[1]
                        editor
                    }
                    editorMethod.name == "commit" -> {
                        commitCalls.incrementAndGet()
                        commitFailure?.let { throw it }
                        if (commitResult) committed.set(snapshot.toMap())
                        commitResult
                    }
                    editorMethod.name == "apply" -> null
                    else -> error("Unexpected editor call: ${editorMethod.name}")
                }
            } as SharedPreferences.Editor
            editor
        } as SharedPreferences
    }

    private companion object {
        val preferencesField = AppSettings::class.java.getDeclaredField("prefs").apply {
            isAccessible = true
        }
        val saveJobField = AppSettings::class.java.getDeclaredField("saveJob").apply {
            isAccessible = true
        }
    }
}
