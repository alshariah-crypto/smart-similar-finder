package com.similarfinder.app.scan

import com.similarfinder.app.data.ScanSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderFilterTest {

    @Test fun emptyFiltersAllowEverything() {
        val s = ScanSettings()
        assertTrue(FileLister.matchesFolderFilters("/storage/emulated/0/DCIM/Camera/a.jpg", s))
    }

    @Test fun includedFoldersRestrictScanScope() {
        val s = ScanSettings(includedFolders = setOf("/storage/emulated/0/DCIM", "/storage/emulated/0/Download"))
        assertTrue(FileLister.matchesFolderFilters("/storage/emulated/0/DCIM/Camera/1.jpg", s))
        assertTrue(FileLister.matchesFolderFilters("/storage/emulated/0/Download/doc.pdf", s))
        assertFalse(FileLister.matchesFolderFilters("/storage/emulated/0/Pictures/a.jpg", s))
        // لا يطابق بادئة اسم مجلد مشابه مثل DCIM2
        assertFalse(FileLister.matchesFolderFilters("/storage/emulated/0/DCIM2/1.jpg", s))
    }

    @Test fun excludedFoldersTakePrecedence() {
        val s = ScanSettings(
            includedFolders = setOf("/storage/emulated/0/DCIM"),
            excludedFolders = setOf("/storage/emulated/0/DCIM/Private")
        )
        assertTrue(FileLister.matchesFolderFilters("/storage/emulated/0/DCIM/Camera/1.jpg", s))
        assertFalse(FileLister.matchesFolderFilters("/storage/emulated/0/DCIM/Private/secret.jpg", s))
    }
}
