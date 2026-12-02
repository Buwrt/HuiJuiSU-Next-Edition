package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AppManagerProviderTest {
    private val pkg = "com.example.tool"
    private fun ok(vararg lines: String) = HuijuiShell.CommandResult(true, lines.toList(), emptyList())

    @Test fun includeUninstalledListDoesNotMarkInstalledAppsAsRemoved() {
        val state = AppManagerProvider.parsePackageStates(listOf("KNOWN:com.example.live", "KNOWN:com.example.removed",
            "INSTALLED:com.example.live", "DISABLED:com.example.live"))
        assertEquals(setOf("com.example.removed"), state.uninstalled)
        assertEquals(setOf("com.example.live"), state.disabled)
    }

    @Test fun disabledOrdinaryAppsRemainListedAfterTheirLauncherDisappears() {
        val states = AppManagerProvider.PackageStates(setOf("com.example.frozen"), setOf("com.example.removed"))
        assertTrue(AppManagerProvider.shouldListApp("com.example.frozen", false, false, true, states))
        assertTrue(AppManagerProvider.shouldListApp("com.example.removed", false, false, true, states))
        assertFalse(AppManagerProvider.shouldListApp("com.example.background", false, false, true, states))
    }

    @Test fun managerAndKnownLaunchersCannotBeFrozenOrUninstalled() = runBlocking {
        for (name in listOf("com.huijui.sunext.edition", "com.android.launcher3", "com.google.android.apps.nexuslauncher")) {
            for (operation in listOf(AppManagerProvider.Operation.FREEZE, AppManagerProvider.Operation.UNINSTALL)) {
                var called = false
                val result = AppManagerProvider.mutate(name, operation) { called = true; ok() }
                assertTrue(name, result.isFailure)
                assertFalse(called)
            }
        }
    }

    @Test fun invalidNamesAndCriticalComponentsNeverReachShell() = runBlocking {
        for (name in listOf("com.example;reboot", "com.example\nother", "--user", "", "com.android.systemui")) {
            var called = false
            val result = AppManagerProvider.mutate(name, AppManagerProvider.Operation.FREEZE) { called = true; ok() }
            assertTrue(result.isFailure)
            assertFalse(called)
        }
    }

    @Test fun successTextCannotOverrideFailedExit() = runBlocking {
        val result = AppManagerProvider.mutate(pkg, AppManagerProvider.Operation.UNINSTALL) { command ->
            if (command.startsWith("pm list")) ok("package:" + pkg)
            else HuijuiShell.CommandResult(false, listOf("Success"), listOf("output incomplete"))
        }
        assertTrue(result.isFailure)
    }

    @Test fun zeroExitWithoutChangedPackageStateIsNotConfirmed() = runBlocking {
        val result = AppManagerProvider.mutate(pkg, AppManagerProvider.Operation.UNINSTALL) { command ->
            if (command.startsWith("pm list")) ok("package:" + pkg) else ok("Success")
        }
        assertTrue(result.isFailure)
    }

    @Test fun userApplicationIsNotAcceptedBySystemUninstallPath() = runBlocking {
        val commands = mutableListOf<String>()
        val result = AppManagerProvider.mutate(pkg, AppManagerProvider.Operation.UNINSTALL) { command ->
            commands.add(command); ok()
        }
        assertTrue(result.isFailure)
        assertEquals(1, commands.size)
        assertTrue(commands.single().startsWith("pm list"))
    }

    @Test fun freezeOnlySucceedsAfterDisabledReadback() = runBlocking {
        val commands = mutableListOf<String>()
        val result = AppManagerProvider.mutate(pkg, AppManagerProvider.Operation.FREEZE) { command ->
            commands.add(command)
            if (command.startsWith("pm list")) ok("package:" + pkg) else ok("new state: disabled-user")
        }
        assertTrue(result.isSuccess)
        assertEquals("pm list packages -d --user 0", commands.last())
    }

    @Test fun cancellationReleasesOperationGuard() = runBlocking {
        try {
            AppManagerProvider.mutate(pkg, AppManagerProvider.Operation.FREEZE) { throw CancellationException("cancelled") }
            fail("Cancellation was swallowed")
        } catch (_: CancellationException) { }
        val next = AppManagerProvider.mutate(pkg, AppManagerProvider.Operation.FREEZE) { ok("package:" + pkg) }
        assertTrue(next.isSuccess)
    }

    @Test fun secondMutationCannotRunWhileFirstIsPending() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            AppManagerProvider.mutate(pkg, AppManagerProvider.Operation.FREEZE) {
                started.complete(Unit); release.await(); ok("package:" + pkg)
            }
        }
        started.await()
        var secondCalled = false
        val second = AppManagerProvider.mutate(pkg, AppManagerProvider.Operation.UNFREEZE) { secondCalled = true; ok() }
        release.complete(Unit)
        assertTrue(first.await().isSuccess)
        assertTrue(second.isFailure)
        assertFalse(secondCalled)
    }
}
