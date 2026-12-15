package com.markbruise.codespace

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.File
import java.io.FileInputStream
import java.io.ByteArrayOutputStream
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

        override fun probePrivateWorkspaceCreation(
            filesPath: String,
            cachePath: String,
            probeId: String,
        ): Bundle {
            if (!isSafeWorkspaceProbeId(probeId) ||
                !isExpectedAppPrivatePath(filesPath, filesDir.absolutePath) ||
                !isExpectedAppPrivatePath(cachePath, cacheDir.absolutePath)
            ) {
                return invalidPathResult()
            }

            val filesProbe = File(filesPath, "isolated-workspace-probe-$probeId")
            val cacheProbe = File(cachePath, "isolated-cache-probe-$probeId")
            val filesCreated = try {
                filesProbe.mkdir()
            } catch (_: Exception) {
                false
            }
            val cacheCreated = try {
                cacheProbe.mkdir()
            } catch (_: Exception) {
                false
            }
            if (filesCreated) filesProbe.delete()
            if (cacheCreated) cacheProbe.delete()

            return Bundle().apply {
                putBoolean("success", true)
                putInt("uid", Process.myUid())
                putInt("pid", Process.myPid())
                putBoolean("filesWorkspaceCreated", filesCreated)
                putBoolean("cacheWorkspaceCreated", cacheCreated)
            }
        }

        override fun consumeReadOnlyPipe(
            descriptor: ParcelFileDescriptor,
            maximumBytes: Int,
        ): Bundle {
            if (maximumBytes !in 1..MAX_PIPE_BYTES) {
                closeDescriptorQuietly(descriptor)
                return pipeFailure("The descriptor byte limit is unsupported.")
            }

            return try {
                val output = ByteArrayOutputStream()
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                    val buffer = ByteArray(4 * 1024)
                    while (true) {
                        val remaining = maximumBytes + 1 - output.size()
                        if (remaining <= 0) {
                            throw IOException("The transferred descriptor exceeded its byte limit.")
                        }
                        val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                        if (count < 0) break
                        if (count == 0) continue
                        output.write(buffer, 0, count)
                        if (output.size() > maximumBytes) {
                            throw IOException("The transferred descriptor exceeded its byte limit.")
                        }
                    }
                }
                Bundle().apply {
                    putBoolean("success", true)
                    putInt("uid", Process.myUid())
                    putInt("pid", Process.myPid())
                    putByteArray("payload", output.toByteArray())
                }
            } catch (error: Exception) {
                pipeFailure(error.message ?: "The transferred descriptor was rejected.")
            }
        }

        override fun writeBoundedPipe(
            descriptor: ParcelFileDescriptor,
            payload: ByteArray,
            maximumBytes: Int,
        ): Bundle {
            if (maximumBytes !in 1..MAX_PIPE_BYTES || payload.isEmpty() || payload.size > maximumBytes) {
                closeDescriptorQuietly(descriptor)
                return pipeFailure("The payload is empty, oversized, or has an unsupported byte limit.")
            }

            return try {
                ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
                    output.write(payload)
                    output.flush()
                }
                Bundle().apply {
                    putBoolean("success", true)
                    putInt("uid", Process.myUid())
                    putInt("pid", Process.myPid())
                    putInt("bytesWritten", payload.size)
                }
            } catch (error: Exception) {
                pipeFailure(error.message ?: "The bounded descriptor write failed.")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun isSafeWorkspaceProbeId(value: String): Boolean =
        value.length in 1..48 && value.all { it.isLetterOrDigit() || it == '-' }

    private fun isExpectedAppPrivatePath(candidate: String, expected: String): Boolean =
        candidate.isNotBlank() && candidate.length <= MAX_PATH_LENGTH &&
            candidate == expected && '\u0000' !in candidate

    private fun isValidProbePath(path: String): Boolean =
        path.isNotBlank() && path.length <= MAX_PATH_LENGTH && '\u0000' !in path

    private fun closeDescriptorQuietly(descriptor: ParcelFileDescriptor) {
        try {
            descriptor.close()
        } catch (_: IOException) {
        }
    }

    private fun pipeFailure(message: String): Bundle = Bundle().apply {
        putBoolean("success", false)
        putString("error", message)
        putInt("uid", Process.myUid())
        putInt("pid", Process.myPid())
    }

    private fun invalidPathResult(): Bundle = Bundle().apply {
        putBoolean("success", false)
        putString("error", "Invalid probe path.")
        putInt("uid", Process.myUid())
        putInt("pid", Process.myPid())
    }

    private companion object {
        const val MAX_PATH_LENGTH = 4_096
        const val MAX_PIPE_BYTES = 64 * 1024
    }
}
