package com.markbruise.codespace

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

enum class ProjectFilePermission {
    READ,
    WRITE,
}

data class ExecutionFileGrant(
    val sessionId: String,
    val projectName: String,
    val permissions: Set<ProjectFilePermission>,
    val expiresAtMillis: Long,
)

class ExecutionPermissionPolicy(
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val grants = ConcurrentHashMap<String, ExecutionFileGrant>()

    fun grant(
        sessionId: String,
        projectName: String,
        permissions: Set<ProjectFilePermission>,
        ttlMillis: Long,
    ): ExecutionFileGrant {
        require(sessionId.isNotBlank())
        require(projectName.isNotBlank() && '/' !in projectName && '\\' !in projectName)
        require(permissions.isNotEmpty())
        require(ttlMillis in 1_000L..300_000L)
        val grant = ExecutionFileGrant(
            sessionId = sessionId,
            projectName = projectName,
            permissions = permissions.toSet(),
            expiresAtMillis = nowMillis() + ttlMillis,
        )
        grants[sessionId] = grant
        return grant
    }

    fun authorize(
        sessionId: String,
        projectName: String,
        permission: ProjectFilePermission,
        relativePath: String,
    ) {
        val grant = grants[sessionId] ?: throw SecurityException("No execution file grant exists.")
        if (grant.expiresAtMillis < nowMillis()) {
            grants.remove(sessionId)
            throw SecurityException("The execution file grant has expired.")
        }
        if (grant.projectName != projectName || permission !in grant.permissions) {
            throw SecurityException("The execution file grant does not authorize this operation.")
        }
        requireRelativeProjectPath(relativePath)
    }

    fun revoke(sessionId: String) {
        grants.remove(sessionId)
    }

    fun requireRelativeProjectPath(relativePath: String) {
        if (relativePath.isBlank() ||
            relativePath.startsWith('/') ||
            relativePath.contains('\\') ||
            relativePath.any { it.code < 32 } ||
            relativePath.split('/').any { it.isBlank() || it == "." || it == ".." ||
                it == ".git" || it == ".recovery" }
        ) {
            throw SecurityException("The project file path is unauthorized.")
        }
    }

    fun grantCount(): Int = grants.count { it.value.expiresAtMillis >= nowMillis() }
}

class BoundedExecutionOutput(
    private val maximumBytes: Int,
) {
    private var bytes = 0
    private var truncated = false

    @Synchronized
    fun append(text: String): String? {
        val incoming = text.toByteArray(Charsets.UTF_8)
        val remaining = (maximumBytes - bytes).coerceAtLeast(0)
        if (incoming.size <= remaining) {
            bytes += incoming.size
            return text
        }
        truncated = true
        return if (remaining > 0) String(incoming.copyOfRange(0, remaining), Charsets.UTF_8) else null
    }

    @Synchronized
    fun isTruncated(): Boolean = truncated
}

object ExecutionCapabilityPolicy {
    fun validate(request: ExecutionRequest) {
        throw UnsupportedOperationException(
            "Execution capability '${request.command}' is unsupported. " +
                "No shell or language runtime is enabled outside a verified isolated process.",
        )
    }
}

enum class ExecutionSessionLifecycle {
    CREATED,
    RUNNING,
    COMPLETED,
    CANCELLED,
    TIMED_OUT,
    PROCESS_DEAD,
}

class ExecutionLifecycle {
    @Volatile
    var state: ExecutionSessionLifecycle = ExecutionSessionLifecycle.CREATED
        private set

    @Synchronized
    fun start() {
        require(state == ExecutionSessionLifecycle.CREATED) { "The execution session cannot be started twice." }
        state = ExecutionSessionLifecycle.RUNNING
    }

    @Synchronized
    fun complete() {
        if (state == ExecutionSessionLifecycle.RUNNING) {
            state = ExecutionSessionLifecycle.COMPLETED
        }
    }

    @Synchronized
    fun cancel() {
        if (state == ExecutionSessionLifecycle.CREATED || state == ExecutionSessionLifecycle.RUNNING) {
            state = ExecutionSessionLifecycle.CANCELLED
        }
    }

    @Synchronized
    fun timeout() {
        if (state == ExecutionSessionLifecycle.RUNNING) {
            state = ExecutionSessionLifecycle.TIMED_OUT
        }
    }

    @Synchronized
    fun processDied() {
        if (state != ExecutionSessionLifecycle.COMPLETED) {
            state = ExecutionSessionLifecycle.PROCESS_DEAD
        }
    }
}

class SecureExecutionEngine(private val context: Context) : ExecutionEngine {
    override val id: String = "secure-remote-foundation"
    private val connectionLock = Any()
    private var service: ISecureExecutionService? = null
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            synchronized(connectionLock) {
                binder ?: return
                binder.linkToDeath({
                    synchronized(connectionLock) {
                        service = null
                        bound = false
                    }
                }, 0)
                service = ISecureExecutionService.Stub.asInterface(binder)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(connectionLock) {
                service = null
                bound = false
            }
        }
    }

    suspend fun bind(): Boolean = withContext(Dispatchers.Main) {
        if (bound) return@withContext service != null
        val intent = Intent(context, SecureExecutionService::class.java)
        val result = try {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (_: RuntimeException) {
            false
        }
        bound = result
        if (result) {
            withTimeout(5_000) {
                while (service == null) {
                    withContext(Dispatchers.IO) { Thread.sleep(10) }
                }
                Unit
            }
        }
        bound && service != null
    }

    override suspend fun start(
        request: ExecutionRequest,
        onOutput: (ExecutionOutput) -> Unit,
    ): ExecutionSession {
        ExecutionCapabilityPolicy.validate(request)
        throw IllegalStateException("unreachable")
    }

    fun processStatus(): Bundle? = try {
        service?.processStatus()
    } catch (_: DeadObjectException) {
        null
    } catch (_: RemoteException) {
        null
    }

    fun unbind() {
        if (bound) context.unbindService(connection)
        synchronized(connectionLock) {
            bound = false
            service = null
        }
    }
}
