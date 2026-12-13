package com.markbruise.codespace

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import java.io.File
import java.io.IOException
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
            if (!callerIsVerified()) {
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
            val callerUid = Binder.getCallingUid()
            if (!callerIsVerified()) {
                return failureBundle("Unauthorized caller.")
            }
            return try {
                authorizeSession(sessionId, callerUid, projectName)
                val project = resolveProject(projectName)
                permissionPolicy.authorizeVerified(
                    sessionId,
                    callerUid,
                    projectName,
                    project.canonicalPath,
                    ProjectFilePermission.READ,
                    relativePath,
                )
                val file = resolveFile(project, relativePath)
                val bytes = ExecutionFileBroker.readBounded(file, MAX_BROKER_FILE_BYTES)
                val contents = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes))
                    .toString()
                Bundle().apply {
                    putBoolean("success", true)
                    putString("contents", contents)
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
            val callerUid = Binder.getCallingUid()
            if (!callerIsVerified()) {
                return failureBundle("Unauthorized caller.")
            }
            return try {
                val bytes = contents.toByteArray(Charsets.UTF_8)
                if (bytes.size > MAX_BROKER_FILE_BYTES) {
                    throw IOException("The project file exceeds the broker size limit.")
                }
                authorizeSession(sessionId, callerUid, projectName)
                val project = resolveProject(projectName)
                permissionPolicy.authorizeVerified(
                    sessionId,
                    callerUid,
                    projectName,
                    project.canonicalPath,
                    ProjectFilePermission.WRITE,
                    relativePath,
                )
                val file = resolveFile(project, relativePath)
                ExecutionFileBroker.writeAtomically(file, bytes)
                Bundle().apply { putBoolean("success", true) }
            } catch (error: Exception) {
                failureBundle(error.message ?: "Project file access was rejected.")
            }
        }

        override fun cancelExecutionSession(sessionId: String) {
            if (!callerIsVerified()) return
            val callerUid = Binder.getCallingUid()
            val session = sessions[sessionId]
            if (session?.callerUid == callerUid) {
                session.cancelled = true
                permissionPolicy.revoke(sessionId)
            }
        }

        override fun cleanupExecutionSession(sessionId: String) {
            if (!callerIsVerified()) return
            val callerUid = Binder.getCallingUid()
            val session = sessions[sessionId]
            if (session?.callerUid == callerUid) {
                sessions.remove(sessionId)
                permissionPolicy.revoke(sessionId)
            }
        }

        override fun processStatus(): Bundle {
            if (!callerIsVerified()) return failureBundle("Unauthorized caller.")
            return Bundle().apply {
                putBoolean("success", true)
                putBoolean("ready", true)
                putInt("activeSessions", sessions.size)
                putInt("activeGrants", permissionPolicy.grantCount())
                putInt("pid", Process.myPid())
            }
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
        if (sessions.containsKey(sessionId)) return "The session identifier is already in use."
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
        return "Execution capability '$capability' is unsupported."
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

    private fun callerIsVerified(): Boolean =
        Process.myUid() == Binder.getCallingUid()

    private fun authorizeSession(
        sessionId: String,
        callerUid: Int,
        projectName: String,
    ) {
        val session = sessions[sessionId]
            ?: throw SecurityException("The execution session does not exist.")
        if (session.callerUid != callerUid ||
            session.projectName != projectName ||
            session.cancelled ||
            session.expiresAtMillis <= System.currentTimeMillis()
        ) {
            throw SecurityException("The execution session is unauthorized or expired.")
        }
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
        val callerUid: Int,
        val timeoutMillis: Long,
        val expiresAtMillis: Long,
        var cancelled: Boolean = false,
    )

    private companion object {
        const val MAX_ACTIVE_SESSIONS = 4
        const val MAX_BROKER_FILE_BYTES = 4 * 1024 * 1024
    }
}
