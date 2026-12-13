package com.markbruise.codespace

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException

enum class ProjectFilePermission {
    READ,
    WRITE,
}

data class ExecutionFileGrant(
    val sessionId: String,
    val projectName: String,
    val callerUid: Int,
    val projectCanonicalPath: String?,
    val permissions: Set<ProjectFilePermission>,
    val expiresAtMillis: Long,
)

class ExecutionPermissionPolicy(
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val grants = ConcurrentHashMap<String, ExecutionFileGrant>()
    private val grantLock = Any()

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
            callerUid = -1,
            projectCanonicalPath = null,
            permissions = permissions.toSet(),
            expiresAtMillis = nowMillis() + ttlMillis,
        )
        synchronized(grantLock) {
            grants[sessionId]?.takeIf { it.expiresAtMillis <= nowMillis() }?.let {
                grants.remove(sessionId)
            }
            if (grants.putIfAbsent(sessionId, grant) != null) {
                throw SecurityException("The session identifier is already in use.")
            }
        }
        return grant
    }

    fun grantVerified(
        sessionId: String,
        callerUid: Int,
        projectName: String,
        projectCanonicalPath: String,
        permissions: Set<ProjectFilePermission>,
        ttlMillis: Long,
    ): ExecutionFileGrant {
        require(sessionId.isNotBlank())
        require(callerUid >= 0)
        require(projectName.isNotBlank() && '/' !in projectName && '\\' !in projectName)
        require(projectCanonicalPath.isNotBlank())
        require(permissions.isNotEmpty())
        require(ttlMillis in 1_000L..300_000L)
        val grant = ExecutionFileGrant(
            sessionId = sessionId,
            projectName = projectName,
            callerUid = callerUid,
            projectCanonicalPath = projectCanonicalPath,
            permissions = permissions.toSet(),
            expiresAtMillis = nowMillis() + ttlMillis,
        )
        synchronized(grantLock) {
            grants[sessionId]?.takeIf { it.expiresAtMillis <= nowMillis() }?.let {
                grants.remove(sessionId)
            }
            if (grants.putIfAbsent(sessionId, grant) != null) {
                throw SecurityException("The session identifier is already in use.")
            }
        }
        return grant
    }

    fun authorize(
        sessionId: String,
        projectName: String,
        permission: ProjectFilePermission,
        relativePath: String,
    ) {
        val grant = grants[sessionId] ?: throw SecurityException("No execution file grant exists.")
        if (grant.expiresAtMillis <= nowMillis()) {
            grants.remove(sessionId)
            throw SecurityException("The execution file grant has expired.")
        }
        if (grant.projectName != projectName || permission !in grant.permissions) {
            throw SecurityException("The execution file grant does not authorize this operation.")
        }
        requireRelativeProjectPath(relativePath)
    }

    fun authorizeVerified(
        sessionId: String,
        callerUid: Int,
        projectName: String,
        projectCanonicalPath: String,
        permission: ProjectFilePermission,
        relativePath: String,
    ) {
        val grant = grants[sessionId] ?: throw SecurityException("No execution file grant exists.")
        val now = nowMillis()
        if (grant.expiresAtMillis <= now) {
            grants.remove(sessionId)
            throw SecurityException("The execution file grant has expired.")
        }
        if (grant.callerUid != callerUid ||
            grant.projectName != projectName ||
            grant.projectCanonicalPath != projectCanonicalPath ||
            permission !in grant.permissions
        ) {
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
        if (remaining <= 0) return null
        var prefixLength = remaining
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        var safeText: String? = null
        while (prefixLength > 0) {
            try {
                safeText = decoder.decode(ByteBuffer.wrap(incoming, 0, prefixLength)).toString()
                break
            } catch (_: java.nio.charset.CharacterCodingException) {
                prefixLength--
                decoder.reset()
            }
        }
        val safeBytes = safeText?.toByteArray(Charsets.UTF_8)?.size ?: 0
        if (safeBytes == 0) return null
        bytes += safeBytes
        return safeText
    }

    @Synchronized
    fun isTruncated(): Boolean = truncated
}

object ExecutionFileBroker {
    fun readBounded(file: File, maximumBytes: Int): ByteArray {
        require(maximumBytes >= 0)
        if (!file.isFile) throw IOException("The project file does not exist.")
        val lengthBefore = file.length()
        if (lengthBefore < 0 || lengthBefore > maximumBytes.toLong()) {
            throw IOException("The project file exceeds the broker size limit.")
        }
        val modifiedBefore = file.lastModified()
        val buffer = ByteArrayOutputStream(maximumBytes.coerceAtMost(lengthBefore.toInt()))
        var readCount = 0
        FileInputStream(file).use { input ->
            val chunk = ByteArray(minOf(8 * 1024, maximumBytes + 1))
            while (readCount <= maximumBytes) {
                val remaining = maximumBytes + 1 - readCount
                if (remaining <= 0) break
                val count = input.read(chunk, 0, minOf(chunk.size, remaining))
                if (count < 0) break
                if (count == 0) continue
                readCount += count
                if (readCount > maximumBytes) {
                    throw IOException("The project file exceeds the broker size limit.")
                }
                buffer.write(chunk, 0, count)
            }
        }
        val lengthAfter = file.length()
        val modifiedAfter = file.lastModified()
        if (lengthBefore != lengthAfter ||
            modifiedBefore != modifiedAfter ||
            lengthAfter != readCount.toLong()
        ) {
            throw IOException("The project file changed while it was being read.")
        }
        val bytes = buffer.toByteArray()
        try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
        } catch (error: java.nio.charset.CharacterCodingException) {
            throw IOException("The project file is not valid UTF-8.")
        }
        return bytes
    }

    fun writeAtomically(file: File, bytes: ByteArray) {
        val parent = file.parentFile
            ?: throw IOException("The project file has no parent directory.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create the project file parent directory.")
        }
        if (!parent.isDirectory) throw IOException("The project file parent is not a directory.")
        val temporary = File.createTempFile(".${file.name}.", ".tmp", parent)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
                output.flush()
            }
            if (temporary.length() != bytes.size.toLong()) {
                throw IOException("The temporary project file write was incomplete.")
            }
            if (file.exists() && file.isDirectory) {
                throw IOException("The project file target is a directory.")
            }
            if (!temporary.renameTo(file)) {
                throw IOException("Could not replace the authorized project file.")
            }
        } finally {
            if (temporary.exists() && !temporary.delete()) {
                temporary.deleteOnExit()
            }
        }
    }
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
    private var bindRequested = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            synchronized(connectionLock) {
                binder ?: return
                try {
                    binder.linkToDeath({
                        synchronized(connectionLock) {
                            service = null
                            bound = false
                            bindRequested = false
                        }
                    }, 0)
                    service = ISecureExecutionService.Stub.asInterface(binder)
                    bound = service != null
                } catch (_: RemoteException) {
                    service = null
                    bound = false
                    bindRequested = false
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(connectionLock) {
                service = null
                bound = false
                bindRequested = false
            }
        }
    }

    suspend fun bind(): Boolean = withContext(Dispatchers.Main) {
        synchronized(connectionLock) {
            if (bound && service != null) return@synchronized true
        }
        val intent = Intent(context, SecureExecutionService::class.java)
        val result = try {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (_: RuntimeException) {
            false
        }
        if (!result) {
            synchronized(connectionLock) {
                bindRequested = false
                bound = false
                service = null
            }
            return@withContext false
        }
        bindRequested = true
        try {
            withTimeout(5_000) {
                while (true) {
                    synchronized(connectionLock) {
                        if (service != null) return@withTimeout
                    }
                    withContext(Dispatchers.IO) { Thread.sleep(10) }
                }
            }
        } catch (_: TimeoutCancellationException) {
            synchronized(connectionLock) {
                service = null
                bound = false
            }
            if (bindRequested) {
                try {
                    context.unbindService(connection)
                } catch (_: IllegalArgumentException) {
                }
            }
            bindRequested = false
            return@withContext false
        }
        synchronized(connectionLock) {
            val connected = bound && service != null
            if (!connected) bindRequested = false
            connected
        }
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
        synchronized(connectionLock) {
            if (bindRequested) {
                try {
                    context.unbindService(connection)
                } catch (_: IllegalArgumentException) {
                }
            }
            bindRequested = false
            bound = false
            service = null
        }
    }
}
