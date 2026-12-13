package com.markbruise.codespace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorBufferLifecycleTest {
    @Test
    fun memoryTrimReleasesOnlyInactiveCleanBuffers() {
        val contents = mutableMapOf(
            "active.kt" to "dirty or active",
            "dirty.txt" to "unsaved",
            "clean-one.txt" to "saved",
            "clean-two.txt" to "saved",
        )

        releaseInactiveCleanEditorBuffers(
            contents = contents,
            dirtyFiles = listOf("dirty.txt"),
            activeFile = "active.kt",
        )

        assertEquals(setOf("active.kt", "dirty.txt"), contents.keys)
        assertFalse(contents.containsKey("clean-one.txt"))
        assertFalse(contents.containsKey("clean-two.txt"))
        assertTrue(contents["dirty.txt"] == "unsaved")
    }

    @Test
    fun memoryTrimWithNoActiveFilePreservesEveryDirtyBuffer() {
        val contents = mutableMapOf(
            "one.txt" to "one",
            "two.txt" to "two",
        )

        releaseInactiveCleanEditorBuffers(contents, listOf("one.txt", "two.txt"), null)

        assertEquals(setOf("one.txt", "two.txt"), contents.keys)
    }
}
