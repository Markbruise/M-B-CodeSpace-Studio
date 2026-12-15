package com.markbruise.codespace

import android.app.Service
import android.content.Intent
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
 * shell launcher, or execution capability. Its probes verify that the isolated UID
 * cannot read or create files in the host application's private data directory.
 */
class IsolatedExecutionProbeService : Service() {
    private val binder = object : IIsolatedExecutionProbe.Stub() {
        override fun inspectAppPrivatePath(path: String): Bundle {
            if (!isValidProbePath(path)) return invalidPathResult()

            val readable = try {
                FileInputStream(File(path)).use { input ->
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

        override fun probeAppPrivateDirectoryWrite(path: String): Bundle {
            val target = File(path)
            val appFilesDirectory = filesDir.canonicalFile
            val parent = try {
                target.parentFile?.canonicalFile
            } catch (_: IOException) {
                null
            }
            if (!isValidProbePath(path) ||
                parent != appFilesDirectory ||
                !target.name.startsWith("isolated-probe-write-")
            ) {
                return invalidPathResult()
            }

            var writable = false
            var createdByProbe = false
            try {
                createdByProbe = target.createNewFile()
                writable = createdByProbe
            } catch (_: IOException) {
                writable = false
            } catch (_: SecurityException) {
                writable = false
            } finally {
                if (createdByProbe) target.delete()
            }

            return Bundle().apply {
                putBoolean("success", true)
                putInt("uid", Process.myUid())
                putInt("pid", Process.myPid())
                putBoolean("appPrivatePathWritable", writable)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun isValidProbePath(path: String): Boolean =
        path.isNotBlank() && path.length <= MAX_PATH_LENGTH && '\u0000' !in path

    private fun invalidPathResult(): Bundle = Bundle().apply {
        putBoolean("success", false)
        putString("error", "Invalid probe path.")
        putInt("uid", Process.myUid())
        putInt("pid", Process.myPid())
    }

    private companion object {
        const val MAX_PATH_LENGTH = 4_096
    }
}
