package com.example

import com.example.core.common.PathUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PathUtilsTest {

    @Test
    fun `normalizes sdcard alias and traversal segments`() {
        assertEquals(
            "/storage/emulated/0/Android/data",
            PathUtils.normalize("/sdcard/Android/obb/../data/")
        )
        assertEquals(
            "/storage/emulated/0/Downloads",
            PathUtils.normalize("/storage/emulated/0/Downloads/.")
        )
    }

    @Test
    fun `detects restricted Android data and obb paths`() {
        assertTrue(PathUtils.isRestrictedAndroidPath("/storage/emulated/0/Android/data"))
        assertTrue(PathUtils.isRestrictedAndroidPath("/storage/emulated/0/Android/data/com.example.game/files"))
        assertTrue(PathUtils.isRestrictedAndroidPath("/sdcard/Android/obb/com.game"))
        assertFalse(PathUtils.isRestrictedAndroidPath("/storage/emulated/0/Android/media"))
        assertFalse(PathUtils.isRestrictedAndroidPath("/storage/emulated/0/Download"))
    }

    @Test
    fun `validates filenames and storage boundaries`() {
        assertTrue(PathUtils.isValidFileName("save_game_01.dat"))
        assertFalse(PathUtils.isValidFileName(".."))
        assertFalse(PathUtils.isValidFileName("bad/name.txt"))
        assertFalse(PathUtils.isValidFileName("bad\u0000name"))
        assertTrue(PathUtils.isWithinStorageBoundary("/storage/emulated/0/Android/data"))
        assertFalse(PathUtils.isWithinStorageBoundary("/data/local/tmp"))
    }

    @Test
    fun `posix argument escaping wraps single quotes safely`() {
        assertEquals(
            "'/storage/emulated/0/My '\"'\"'File'\"'\"'.txt'",
            PathUtils.escapePosixArg("/storage/emulated/0/My 'File'.txt")
        )
    }

    @Test
    fun `uniqueConflictName generates non colliding suffixes`() {
        val existing = setOf("save.zip", "save (1).zip")
        assertEquals("save (2).zip", PathUtils.uniqueConflictName(existing, "save.zip"))
    }
}
