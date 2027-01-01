package com.similarfinder.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test fun detectsNewerSemanticVersions() {
        assertTrue(AppUpdater.isNewerVersion("v1.2.0", "1.1.0"))
        assertTrue(AppUpdater.isNewerVersion("v1.10.0", "1.2.0"))
        assertTrue(AppUpdater.isNewerVersion("2.0.0", "1.9.9"))
        assertTrue(AppUpdater.isNewerVersion("v1.2.1", "1.2.0"))
    }

    @Test fun rejectsSameOrOlderVersions() {
        assertFalse(AppUpdater.isNewerVersion("v1.2.0", "1.2.0"))
        assertFalse(AppUpdater.isNewerVersion("1.2", "1.2.0"))
        assertFalse(AppUpdater.isNewerVersion("v1.1.9", "1.2.0"))
        assertFalse(AppUpdater.isNewerVersion("invalid", "1.2.0"))
    }
}
