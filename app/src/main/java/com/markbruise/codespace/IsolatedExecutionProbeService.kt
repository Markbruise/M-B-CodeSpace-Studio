package com.markbruise.codespace

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Minimal proof component for Android's isolated-process boundary.
 *
 * This service intentionally has no project broker, credentials, network client,
 * shell launcher, or execution capability. It can report its OS identity and
 * attempt a read of a caller-supplied app-private path so instrumentation can
 * verify that Android denies access across UIDs.
 */
class IsolatedExecutionProbeService : Service() {
    private val binder = object : IIsolatedExecutionProbe.Stub() {
        override fun inspectAppPrivatePath(path: String): Bundle {
            if (path.isBlank() || path.length > MAX_PATH_LENGTH || '\u0000' in path) {
                return Bundle().apply {
                    putBoolean("success", false)
                    putString("error", "Invalid probe path.")
                    putInt("uid", Process.myUid())
                    putInt("pid", Process.myPid())
                }
            }

            val file = File(path)
            val readable = try {
                FileInputStream(file).use { input ->
                    input.read()
                    true
                }
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }

            return Bundle().apply {
                putBoolean("success", true)
                putInt("uid", Process.myUid())
                putInt("pid", Process.myPid())
                putBoolean("appPrivatePathReadable", readable)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private companion object {
        const val MAX_PATH_LENGTH = 4_096
    }
}
