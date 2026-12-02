package com.huijui.sunext.edition.core.ui.component

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class WallpaperResourceTest {
    private class Resource { var configured = false; var releases = 0 }

    @Test fun successfulSetupTransfersOwnershipWithoutAnEarlyRelease() {
        val created = Resource()
        val result = createConfiguredWallpaperResource(
            create = { created }, configure = { it.configured = true }, release = { it.releases++ }
        )
        assertSame(created, result)
        assertTrue(result.configured)
        assertEquals(0, result.releases)
    }

    @Test fun failedSetupReleasesThePartiallyConfiguredPlayerOnce() {
        val created = Resource()
        val failure = IllegalStateException("setMediaItem failed")
        try {
            createConfiguredWallpaperResource(
                create = { created }, configure = { throw failure }, release = { it.releases++ }
            )
            fail("Setup failure must propagate")
        } catch (actual: IllegalStateException) {
            assertSame(failure, actual)
        }
        assertEquals(1, created.releases)
    }

    @Test fun cancelledSetupReleasesAndPreservesCancellation() {
        val created = Resource()
        val cancellation = CancellationException("composition disposed")
        try {
            createConfiguredWallpaperResource(
                create = { created }, configure = { throw cancellation }, release = { it.releases++ }
            )
            fail("Cancellation must propagate")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
        assertEquals(1, created.releases)
    }

    @Test fun factoryFailureDoesNotReleaseAnUncreatedResource() {
        var configured = false
        var released = false
        try {
            createConfiguredWallpaperResource<Resource>(
                create = { throw IllegalStateException("builder failed") },
                configure = { configured = true }, release = { released = true }
            )
            fail("Factory failure must propagate")
        } catch (_: IllegalStateException) { }
        assertFalse(configured)
        assertFalse(released)
    }

    @Test fun cleanupFailureDoesNotHideThePlaybackSetupError() {
        val failure = IllegalStateException("setup failed")
        val cleanup = IllegalArgumentException("release failed")
        try {
            createConfiguredWallpaperResource(
                create = { Resource() }, configure = { throw failure }, release = { throw cleanup }
            )
            fail("Setup failure must propagate")
        } catch (actual: IllegalStateException) {
            assertSame(failure, actual)
            assertArrayEquals(arrayOf(cleanup), actual.suppressed)
        }
    }
}
