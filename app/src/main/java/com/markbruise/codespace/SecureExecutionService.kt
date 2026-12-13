package com.markbruise.codespace

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class SecureExecutionService : Service() {
    private val permissionPolicy = ExecutionPermissionPolicy()
    private val sessions = ConcurrentHashMap<String, ExecutionSessionState>()

    private val binder = object : ISecureExecutionService.Stub() {
        override fun createExecutionSession(
            sessionId: String,
            projectName: String,
            capability: String,
            workingDirectory: String,
            limits: Bundle,
        ): Bundle {
            if (Process.myUid() != Binder.getCallingUid()) {
                return failureBundle("Unauthorized caller.")
            }
            val validation = validateSessionRequest(
                sessionId,
                projectName,
                capability,
                workingDirectory,
                limits,
            )
            if (validation != null) return failureBundle(validation)
            return Bundle().apply {
                putBoolean("success", false)
                putString("error", "Execution capability '$capability' is unsupported.")
            }
        }

        override fun readProjectFile(
            sessionId: String,
            projectName: String,
            relativePath: String,
        ): Bundle {
            if (Process.myUid() != Binder.getCallingUid()) {
                return failureBundle("Unauthorized caller.")
            }
            return try {
                permissionPolicy.authorize(
                    sessionId,
                    projectName,
                    ProjectFilePermission.READ,
                    relativePath,
                )
                val project = resolveProject(projectName)
                val file = resolveFile(project, relativePath)
                if (!file.isFile) throw IOException("The project file does not exist.")
                val bytes = file.readBytes()
                if (bytes.size > MAX_BROKER_FILE_BYTES) {
                    throw IOException("The project file exceeds the broker size limit.")
                }
                Bundle().apply {
                    putBoolean("success", true)
                    putString("contents", bytes.toString(Charsets.UTF_8))
                }
            } catch (error: Exception) {
                failureBundle(error.message ?: "Project file access was rejected.")
            }
        }

        override fun writeProjectFile(
            sessionId: String,
            projectName: String,
            relativePath: String,
            contents: String,
        ): Bundle {
            if (Process.myUid() != Binder.getCallingUid()) {
                return failureBundle("Unauthorized caller.")
            }
            return try {
                permissionPolicy.authorize(
                    sessionId,
                    projectName,
                    ProjectFilePermission.WRITE,
                    relativePath,
                )
                val bytes = contents.toByteArray(Charsets.UTF_8)
                if (bytes.size > MAX_BROKER_FILE_BYTES) {
                    throw IOException("The project file exceeds the broker size limit.")
                }
                val project = resolveProject(projectName)
                val file = resolveFile(project, relativePath)
                val temporary = File(file.parentFile, ".${file.name}.${UUID.randomUUID()}.tmp")
                try {
                    temporary.writeBytes(bytes)
                    if (!temporary.renameTo(file)) {
                        throw IOException("Could not replace the authorized project file.")
                    }
                } finally {
                    if (temporary.exists()) temporary.delete()
                }
                Bundle().apply { putBoolean("success", true) }
            } catch (error: Exception) {
                failureBundle(error.message ?: "Project file access was rejected.")
            }
        }

        override fun cancelExecutionSession(sessionId: String) {
            sessions[sessionId]?.cancelled = true
            permissionPolicy.revoke(sessionId)
        }

        override fun cleanupExecutionSession(sessionId: String) {
            sessions.remove(sessionId)
            permissionPolicy.revoke(sessionId)
        }

        override fun processStatus(): Bundle =
            Bundle().apply {
                putBoolean("ready", true)
                putInt("activeSessions", sessions.size)
                putInt("activeGrants", permissionPolicy.grantCount())
                putInt("pid", Process.myPid())
            }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun validateSessionRequest(
        sessionId: String,
        projectName: String,
        capability: String,
        workingDirectory: String,
        limits: Bundle,
    ): String? {
        if (sessionId.isBlank()) return "A session identifier is required."
        if (projectName.isBlank() || '/' in projectName || '\\' in projectName) {
            return "The project name is invalid."
        }
        if (workingDirectory.isNotEmpty() &&
            (workingDirectory.startsWith('/') || workingDirectory.contains('\\') ||
                workingDirectory.split('/').any { it.isBlank() || it == "." || it == ".." })
        ) {
            return "Working directory must be project-relative."
        }
        if (capability.isBlank()) return "An execution capability is required."
        if (sessions.size >= MAX_ACTIVE_SESSIONS) return "Too many execution sessions are active."
        val timeout = limits.getLong("timeoutMillis", ExecutionLimits.DEFAULT_TIMEOUT_MILLIS)
        val output = limits.getLong("maximumOutputBytes", ExecutionLimits.DEFAULT_MAX_OUTPUT_BYTES)
        if (timeout !in 1L..ExecutionLimits.MAX_TIMEOUT_MILLIS ||
            output !in 1L..ExecutionLimits.MAX_OUTPUT_BYTES
        ) {
            return "Execution limits are outside the supported bounds."
        }
        if (capability != "none") return null
        return null
    }

    private fun resolveProject(projectName: String): File {
        if (projectName.isBlank() || projectName.startsWith('.') ||
            '/' in projectName || '\\' in projectName
        ) {
            throw SecurityException("The project name is unauthorized.")
        }
        val root = File(filesDir, "projects").canonicalFile
        val project = File(root, projectName).canonicalFile
        if (project.parentFile != root || !project.isDirectory) {
            throw SecurityException("The project is outside the broker root.")
        }
        return project
    }

    private fun resolveFile(project: File, relativePath: String): File {
        permissionPolicy.requireRelativeProjectPath(relativePath)
        val root = project.canonicalFile
        val file = File(root, relativePath).canonicalFile
        if (!file.path.startsWith(root.path + File.separator)) {
            throw SecurityException("The file is outside the authorized project.")
        }
        return file
    }

    private fun failureBundle(message: String): Bundle =
        Bundle().apply {
            putBoolean("success", false)
            putString("error", message)
        }

    private data class ExecutionSessionState(
        val sessionId: String,
        val projectName: String,
        val timeoutMillis: Long,
        var cancelled: Boolean = false,
    )

    private companion object {
        const val MAX_ACTIVE_SESSIONS = 4
        const val MAX_BROKER_FILE_BYTES = 4 * 1024 * 1024
    }
}
