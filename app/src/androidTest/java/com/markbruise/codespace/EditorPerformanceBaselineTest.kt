package com.markbruise.codespace

import android.app.Instrumentation
import android.content.Intent
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rosemoe.sora.widget.CodeEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorPerformanceBaselineTest {
    @Test
    fun repeatedTypingPreservesUndoRedoAndCursor() {
        withAttachedEditor { instrumentation, editor ->
            instrumentation.runOnMainSync {
                editor.setEditorLanguage(StudioCodeLanguage(StudioFileLanguage.KOTLIN))
                editor.setText("fun main() {")
            }
            awaitEditorLayout(instrumentation, editor)
            instrumentation.runOnMainSync {
                editor.setSelection(0, 12)
            }
            awaitEditorLayout(instrumentation, editor)

            val editStart = SystemClock.elapsedRealtimeNanos()
            var editMillis = 0.0
            var typedLength = 0
            var typedText = ""
            var typedColumn = 0
            instrumentation.runOnMainSync {
                repeat(100) { editor.insertText("x", 1) }
                editMillis =
                    (SystemClock.elapsedRealtimeNanos() - editStart) / 1_000_000.0
                typedLength = editor.text.length
                typedText = editor.text.toString()
                typedColumn = editor.cursor.left().column
            }
            awaitEditorLayout(instrumentation, editor)

            assertEquals(112, typedLength)
            assertTrue(typedText.endsWith("x".repeat(100)))
            assertEquals(112, typedColumn)

            var canUndo = false
            var undoneLength = 0
            instrumentation.runOnMainSync {
                canUndo = editor.canUndo()
                repeat(100) { if (editor.canUndo()) editor.undo() }
                undoneLength = editor.text.length
            }
            awaitEditorLayout(instrumentation, editor)
            assertTrue(canUndo)
            assertTrue(undoneLength < 112)

            var canRedo = false
            var redoneLength = 0
            instrumentation.runOnMainSync {
                canRedo = editor.canRedo()
                repeat(100) { if (editor.canRedo()) editor.redo() }
                redoneLength = editor.text.length
            }
            awaitEditorLayout(instrumentation, editor)
            assertTrue(canRedo)
            assertEquals(112, redoneLength)

            val memoryInfo = Debug.MemoryInfo()
            Debug.getMemoryInfo(memoryInfo)
            Log.i(
                "MBCS_PERF_ADAPTIVE",
                "repeatedTyping edits=100 editMs=$editMillis finalChars=$redoneLength pssKb=${memoryInfo.totalPss}",
            )
        }
    }

    @Test
    fun recordsEditorLoadEditAndMemoryForRepresentativeBuffers() {
        val measurements = mutableListOf<String>()
        val sizes = listOf(1_024, 64 * 1_024, 256 * 1_024, 512 * 1_024)

        withAttachedEditor { instrumentation, editor ->
            instrumentation.runOnMainSync {
                editor.setEditorLanguage(StudioCodeLanguage(StudioFileLanguage.PLAIN_TEXT))
            }
            sizes.forEach { size ->
                val source = buildString(size) { repeat(size) { append('x') } }
                val loadStart = SystemClock.elapsedRealtimeNanos()
                instrumentation.runOnMainSync {
                    editor.setText(source)
                }
                awaitEditorLayout(instrumentation, editor)
                var loadedLength = 0
                var loadMillis = 0.0
                instrumentation.runOnMainSync {
                    loadedLength = editor.text.length
                    loadMillis =
                        (SystemClock.elapsedRealtimeNanos() - loadStart) / 1_000_000.0
                }

                val cursorColumn = size / 2
                assertTrue(cursorColumn >= 0)
                assertTrue(cursorColumn <= loadedLength)

                val editStart = SystemClock.elapsedRealtimeNanos()
                instrumentation.runOnMainSync {
                    editor.setSelection(0, cursorColumn)
                }
                awaitEditorLayout(instrumentation, editor)
                var cursorLine = 0
                var cursorPositionColumn = 0
                instrumentation.runOnMainSync {
                    val cursorPosition = editor.cursor.left()
                    cursorLine = cursorPosition.line
                    cursorPositionColumn = cursorPosition.column
                }
                assertEquals(0, cursorLine)
                assertEquals(cursorColumn, cursorPositionColumn)
                assertTrue(cursorPositionColumn <= loadedLength)

                var editedLength = 0
                var editMillis = 0.0
                instrumentation.runOnMainSync {
                    editor.insertText("y", 1)
                    editedLength = editor.text.length
                    editMillis =
                        (SystemClock.elapsedRealtimeNanos() - editStart) / 1_000_000.0
                }
                awaitEditorLayout(instrumentation, editor)

                assertEquals(size + 1, editedLength)
                val memoryInfo = Debug.MemoryInfo()
                Debug.getMemoryInfo(memoryInfo)
                measurements +=
                    "chars=$size loadMs=$loadMillis editMs=$editMillis pssKb=${memoryInfo.totalPss}"
            }
        }

        assertEquals(sizes.size, measurements.size)
        Log.i("MBCS_PERF_BASELINE", measurements.joinToString(separator = " | "))
    }

    private fun awaitEditorLayout(
        instrumentation: Instrumentation,
        editor: CodeEditor,
    ) {
        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (true) {
            instrumentation.waitForIdleSync()
            var ready = false
            instrumentation.runOnMainSync {
                editor.requestLayout()
                editor.layout(
                    editor.left,
                    editor.top,
                    editor.left + editor.measuredWidth,
                    editor.top + editor.measuredHeight,
                )
                ready = editor.isAttachedToWindow &&
                    editor.isEditable &&
                    editor.width > 0 &&
                    editor.height > 0
            }
            if (ready) {
                instrumentation.waitForIdleSync()
                return
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw AssertionError("Sora editor layout did not become ready")
            }
        }
    }

    private fun withAttachedEditor(
        block: (Instrumentation, CodeEditor) -> Unit,
    ) {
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
            val attachedEditor = requireNotNull(editor)
            awaitEditorLayout(instrumentation, attachedEditor)
            block(instrumentation, attachedEditor)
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
