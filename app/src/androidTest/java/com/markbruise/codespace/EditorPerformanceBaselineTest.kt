package com.markbruise.codespace

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rosemoe.sora.widget.CodeEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorPerformanceBaselineTest {
    @Test
    fun repeatedTypingPreservesUndoRedoAndCursor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        instrumentation.runOnMainSync {
            val editor = CodeEditor(context)
            try {
                editor.setEditorLanguage(StudioCodeLanguage(StudioFileLanguage.KOTLIN))
                editor.setText("fun main() {\n")
                editor.setSelection(0, 13)

                val editStart = SystemClock.elapsedRealtimeNanos()
                repeat(100) { editor.insertText("x", 1) }
                val editMillis =
                    (SystemClock.elapsedRealtimeNanos() - editStart) / 1_000_000.0

                assertEquals(113, editor.text.length)
                assertTrue(editor.text.toString().endsWith("x".repeat(100)))
                assertEquals(113, editor.cursor.left().column)

                assertTrue(editor.canUndo())
                repeat(100) { if (editor.canUndo()) editor.undo() }
                assertTrue(editor.text.length < 113)
                assertTrue(editor.canRedo())
                repeat(100) { if (editor.canRedo()) editor.redo() }
                assertTrue(editor.text.length >= 113)

                val memoryInfo = Debug.MemoryInfo()
                Debug.getMemoryInfo(memoryInfo)
                Log.i(
                    "MBCS_PERF_ADAPTIVE",
                    "repeatedTyping edits=100 editMs=$editMillis finalChars=${editor.text.length} pssKb=${memoryInfo.totalPss}",
                )
            } finally {
                editor.release()
            }
        }
    }

    @Test
    fun recordsEditorLoadEditAndMemoryForRepresentativeBuffers() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val measurements = mutableListOf<String>()
        val sizes = listOf(1_024, 64 * 1_024, 256 * 1_024, 512 * 1_024)

        instrumentation.runOnMainSync {
            val editor = CodeEditor(context)
            try {
                editor.setEditorLanguage(StudioCodeLanguage(StudioFileLanguage.PLAIN_TEXT))
                sizes.forEach { size ->
                    val source = buildString(size) { repeat(size) { append('x') } }
                    val loadStart = SystemClock.elapsedRealtimeNanos()
                    editor.setText(source)
                    val loadMillis =
                        (SystemClock.elapsedRealtimeNanos() - loadStart) / 1_000_000.0

                    val cursorColumn = size / 2
                    assertTrue(cursorColumn >= 0)
                    assertTrue(cursorColumn <= editor.text.length)

                    val editStart = SystemClock.elapsedRealtimeNanos()
                    editor.setSelection(0, cursorColumn)
                    val cursorPosition = editor.cursor.left()
                    assertEquals(0, cursorPosition.line)
                    assertEquals(cursorColumn, cursorPosition.column)
                    assertTrue(cursorPosition.column <= editor.text.length)
                    editor.insertText("y", 1)
                    val editMillis =
                        (SystemClock.elapsedRealtimeNanos() - editStart) / 1_000_000.0

                    assertEquals(size + 1, editor.text.length)
                    val memoryInfo = Debug.MemoryInfo()
                    Debug.getMemoryInfo(memoryInfo)
                    measurements +=
                        "chars=$size loadMs=$loadMillis editMs=$editMillis pssKb=${memoryInfo.totalPss}"
                }
            } finally {
                editor.release()
            }
        }

        assertEquals(sizes.size, measurements.size)
        Log.i("MBCS_PERF_BASELINE", measurements.joinToString(separator = " | "))
    }
}
