package com.markbruise.codespace

import android.content.Intent
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import android.app.Instrumentation
import io.github.rosemoe.sora.widget.CodeEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorPerformanceBaselineTest {
    @Test
    fun repeatedTypingPreservesUndoRedoAndCursor() {
        withAttachedEditor { editor, instrumentation ->
            instrumentation.runOnMainSync {
                editor.setEditorLanguage(StudioCodeLanguage(StudioFileLanguage.KOTLIN))
                editor.setText("fun main() {")
                editor.setSelection(0, 12)
            }
            // Let the attached view complete a real traversal after replacing its
            // initial content. Sora's API 21 line-break cache is not ready until
            // this frame has been processed.
            instrumentation.waitForIdleSync()

            instrumentation.runOnMainSync {
                val editStart = SystemClock.elapsedRealtimeNanos()
                repeat(100) { editor.insertText("x", 1) }
                val editMillis =
                    (SystemClock.elapsedRealtimeNanos() - editStart) / 1_000_000.0

                assertEquals(112, editor.text.length)
                assertTrue(editor.text.toString().endsWith("x".repeat(100)))
                assertEquals(112, editor.cursor.left().column)

                assertTrue(editor.canUndo())
                repeat(100) { if (editor.canUndo()) editor.undo() }
                assertTrue(editor.text.length < 112)
                assertTrue(editor.canRedo())
                repeat(100) { if (editor.canRedo()) editor.redo() }
                assertEquals(112, editor.text.length)

                val memoryInfo = Debug.MemoryInfo()
                Debug.getMemoryInfo(memoryInfo)
                Log.i(
                    "MBCS_PERF_ADAPTIVE",
                    "repeatedTyping edits=100 editMs=$editMillis finalChars=${editor.text.length} pssKb=${memoryInfo.totalPss}",
                )
            }
        }
    }

    @Test
    fun recordsEditorLoadEditAndMemoryForRepresentativeBuffers() {
        val measurements = mutableListOf<String>()
        val sizes = listOf(1_024, 64 * 1_024, 256 * 1_024, 512 * 1_024)

        withAttachedEditor { editor, instrumentation ->
            instrumentation.runOnMainSync {
                editor.setEditorLanguage(StudioCodeLanguage(StudioFileLanguage.PLAIN_TEXT))
            }
            sizes.forEach { size ->
                val source = buildString(size) { repeat(size) { append('x') } }
                val loadStart = SystemClock.elapsedRealtimeNanos()
                instrumentation.runOnMainSync { editor.setText(source) }
                instrumentation.waitForIdleSync()
                val loadMillis =
                    (SystemClock.elapsedRealtimeNanos() - loadStart) / 1_000_000.0

                instrumentation.runOnMainSync {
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
            }
        }

        assertEquals(sizes.size, measurements.size)
        Log.i("MBCS_PERF_BASELINE", measurements.joinToString(separator = " | "))
    }

    /**
     * Sora's layout engine expects a real attached, measured view. Constructing a
     * CodeEditor from the application context alone skips that lifecycle and can
     * crash in LineBreakLayout on older Android releases.
     *
     * The callback runs on the instrumentation thread so tests can wait for the
     * main thread to process layout frames between content replacement and edits.
     */
    private fun withAttachedEditor(block: (CodeEditor, Instrumentation) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )

        var editor: CodeEditor? = null
        try {
            instrumentation.runOnMainSync {
                val attachedEditor = CodeEditor(activity)
                editor = attachedEditor
                activity.addContentView(
                    attachedEditor,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }

            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                val attachedEditor = requireNotNull(editor)
                assertTrue("Editor view was not laid out", attachedEditor.width > 0)
                assertTrue("Editor view was not laid out", attachedEditor.height > 0)
            }
            block(requireNotNull(editor), instrumentation)
        } finally {
            instrumentation.runOnMainSync {
                editor?.let { view ->
                    (view.parent as? ViewGroup)?.removeView(view)
                    view.release()
                }
                activity.finish()
            }
            instrumentation.waitForIdleSync()
        }
    }
}
