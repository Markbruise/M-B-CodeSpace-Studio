package com.markbruise.codespace

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Process
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecureExecutionInstrumentationTest {
    @Test
    fun executionServiceStartsInSeparateProcessAndRejectsUnauthorizedFileAccess() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connected = CountDownLatch(1)
        var service: ISecureExecutionService? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = ISecureExecutionService.Stub.asInterface(binder)
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }
        val intent = Intent(context, SecureExecutionService::class.java)
        assertTrue(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue(connected.await(5, TimeUnit.SECONDS))
            val remote = checkNotNull(service)
            val status = remote.processStatus()
            assertTrue(status.getBoolean("ready"))
            assertNotEquals(Process.myPid(), status.getInt("pid"))

            val denied = remote.readProjectFile("missing-session", "Project", "../secret")
            assertEquals(false, denied.getBoolean("success"))
            assertTrue(denied.getString("error").orEmpty().isNotBlank())
        } finally {
            context.unbindService(connection)
        }
    }

    @Test
    fun executionServiceRejectsUnsupportedCapability() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connected = CountDownLatch(1)
        var service: ISecureExecutionService? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = ISecureExecutionService.Stub.asInterface(binder)
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        assertTrue(context.bindService(Intent(context, SecureExecutionService::class.java), connection, Context.BIND_AUTO_CREATE))
        try {
            assertTrue(connected.await(5, TimeUnit.SECONDS))
            val result = checkNotNull(service).createExecutionSession(
                "session-1",
                "Project",
                "shell",
                "",
                android.os.Bundle().apply {
                    putLong("timeoutMillis", 1_000)
                    putLong("maximumOutputBytes", 4_096)
                },
            )
            assertEquals(false, result.getBoolean("success"))
            assertTrue(result.getString("error").orEmpty().contains("unsupported"))
        } finally {
            context.unbindService(connection)
        }
    }

    @Test
    fun executionServiceNeverCreatesSessionOrGrantForUnsupportedCapability() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connected = CountDownLatch(1)
        var service: ISecureExecutionService? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = ISecureExecutionService.Stub.asInterface(binder)
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                service = null
            }
        }
        assertTrue(context.bindService(
            Intent(context, SecureExecutionService::class.java), connection, Context.BIND_AUTO_CREATE,
        ))
        try {
            assertTrue(connected.await(5, TimeUnit.SECONDS))
            val remote = checkNotNull(service)
            val limits = android.os.Bundle().apply {
                putLong("timeoutMillis", 1_000)
                putLong("maximumOutputBytes", 4_096)
            }
            val first = remote.createExecutionSession("duplicate-id", "Project", "shell", "", limits)
            val second = remote.createExecutionSession("duplicate-id", "Project", "shell", "", limits)
            assertEquals(false, first.getBoolean("success"))
            assertEquals(false, second.getBoolean("success"))
            val status = remote.processStatus()
            assertEquals(0, status.getInt("activeSessions"))
            assertEquals(0, status.getInt("activeGrants"))
            val deniedRead = remote.readProjectFile("duplicate-id", "Project", "src/main.kt")
            assertEquals(false, deniedRead.getBoolean("success"))
        } finally {
            context.unbindService(connection)
        }
    }

    @Test
    fun executionServiceProcessDeathCanBeDetectedAndRebound() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val firstConnected = CountDownLatch(1)
        val firstDead = CountDownLatch(1)
        var firstBinder: IBinder? = null
        val firstConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                firstBinder = binder
                connectedLatch(firstConnected)
            }

            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        assertTrue(context.bindService(
            Intent(context, SecureExecutionService::class.java), firstConnection, Context.BIND_AUTO_CREATE,
        ))
        try {
            assertTrue(firstConnected.await(5, TimeUnit.SECONDS))
            val binder = checkNotNull(firstBinder)
            binder.linkToDeath({ firstDead.countDown() }, 0)
            val service = ISecureExecutionService.Stub.asInterface(binder)
            val remotePid = service.processStatus().getInt("pid")
            Process.killProcess(remotePid)
            assertTrue(firstDead.await(5, TimeUnit.SECONDS))

            val rebound = CountDownLatch(1)
            val secondConnection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, newBinder: IBinder?) {
                    rebound.countDown()
                }
                override fun onServiceDisconnected(name: ComponentName?) {}
            }
            assertTrue(context.bindService(
                Intent(context, SecureExecutionService::class.java), secondConnection, Context.BIND_AUTO_CREATE,
            ))
            assertTrue(rebound.await(5, TimeUnit.SECONDS))
            context.unbindService(secondConnection)
        } finally {
            context.unbindService(firstConnection)
        }
    }

    @Test
    fun isolatedProbeHasDistinctUidAndCannotReadOrWriteAppPrivateFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val secretFile = java.io.File(context.filesDir, "isolated-probe-secret.txt")
        val writeTarget = java.io.File(context.filesDir, "isolated-probe-write-${System.nanoTime()}")
        secretFile.writeText("must-not-be-readable-from-isolated-uid")
        val connected = CountDownLatch(1)
        var remote: IIsolatedExecutionProbe? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                remote = IIsolatedExecutionProbe.Stub.asInterface(binder)
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                remote = null
            }
        }
        try {
            assertTrue(context.bindService(
                Intent(context, IsolatedExecutionProbeService::class.java), connection, Context.BIND_AUTO_CREATE,
            ))
            assertTrue("Isolated probe service did not connect.", connected.await(5, TimeUnit.SECONDS))
            val probe = checkNotNull(remote)
            val result = probe.inspectAppPrivatePath(secretFile.absolutePath)
            assertTrue(result.getBoolean("success"))
            assertNotEquals("Executor must run under a distinct OS UID.", Process.myUid(), result.getInt("uid"))
            assertEquals(
                "Android isolated UID must not read the app-private secret.",
                false,
                result.getBoolean("appPrivatePathReadable"),
            )

            val writeResult = probe.probeAppPrivateDirectoryWrite(writeTarget.absolutePath)
            assertTrue(writeResult.getBoolean("success"))
            assertEquals(
                "Android isolated UID must not create files in the app-private workspace.",
                false,
                writeResult.getBoolean("appPrivatePathWritable"),
            )
            assertTrue("Probe must not leave a file in app storage.", !writeTarget.exists())

            val preexistingTarget = java.io.File(
                context.filesDir,
                "isolated-probe-write-existing-${System.nanoTime()}",
            )
            preexistingTarget.writeText("preserve-existing-file")
            try {
                val existingResult = probe.probeAppPrivateDirectoryWrite(preexistingTarget.absolutePath)
                assertTrue(existingResult.getBoolean("success"))
                assertEquals(false, existingResult.getBoolean("appPrivatePathWritable"))
                assertTrue("Probe must preserve a pre-existing file.", preexistingTarget.exists())
                assertEquals("preserve-existing-file", preexistingTarget.readText())
            } finally {
                preexistingTarget.delete()
            }
        } finally {
            try {
                context.unbindService(connection)
            } catch (_: IllegalArgumentException) {
            }
            secretFile.delete()
            writeTarget.delete()
        }
    }

    @Test
    fun isolatedProcessConsumesOnlyExplicitlyTransferredBoundedPipeData() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connected = CountDownLatch(1)
        var remote: IIsolatedExecutionProbe? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                remote = IIsolatedExecutionProbe.Stub.asInterface(binder)
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                remote = null
            }
        }
        assertTrue(context.bindService(
            Intent(context, IsolatedExecutionProbeService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        ))
        try {
            assertTrue("Isolated probe service did not connect.", connected.await(5, TimeUnit.SECONDS))
            val probe = checkNotNull(remote)
            val payload = "scoped-data".toByteArray(Charsets.UTF_8)
            val pipe = ParcelFileDescriptor.createPipe()
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { output ->
                    output.write(payload)
                }
                val result = probe.consumeReadOnlyPipe(pipe[0], 64)
                assertTrue(result.getString("error").orEmpty(), result.getBoolean("success"))
                assertNotEquals(Process.myUid(), result.getInt("uid"))
                assertArrayEquals(payload, result.getByteArray("payload"))
            } finally {
                try { pipe[0].close() } catch (_: Exception) {}
                try { pipe[1].close() } catch (_: Exception) {}
            }

            val oversizedPipe = ParcelFileDescriptor.createPipe()
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(oversizedPipe[1]).use { output ->
                    output.write("12345".toByteArray(Charsets.UTF_8))
                }
                val rejected = probe.consumeReadOnlyPipe(oversizedPipe[0], 4)
                assertEquals(false, rejected.getBoolean("success"))
                assertTrue(rejected.getString("error").orEmpty().contains("limit"))
            } finally {
                try { oversizedPipe[0].close() } catch (_: Exception) {}
                try { oversizedPipe[1].close() } catch (_: Exception) {}
            }
        } finally {
            try {
                context.unbindService(connection)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun isolatedProcessWritesOnlyExplicitlyTransferredBoundedPipeData() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val connected = CountDownLatch(1)
        var remote: IIsolatedExecutionProbe? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                remote = IIsolatedExecutionProbe.Stub.asInterface(binder)
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                remote = null
            }
        }
        assertTrue(context.bindService(
            Intent(context, IsolatedExecutionProbeService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        ))
        try {
            assertTrue("Isolated probe service did not connect.", connected.await(5, TimeUnit.SECONDS))
            val probe = checkNotNull(remote)
            val payload = "isolated-to-host".toByteArray(Charsets.UTF_8)
            val pipe = ParcelFileDescriptor.createPipe()
            try {
                val result = probe.writeBoundedPipe(pipe[1], payload, 64)
                assertTrue(result.getString("error").orEmpty(), result.getBoolean("success"))
                assertNotEquals(Process.myUid(), result.getInt("uid"))
                assertEquals(payload.size, result.getInt("bytesWritten"))
                pipe[1].close()
                val received = ParcelFileDescriptor.AutoCloseInputStream(pipe[0]).use { it.readBytes() }
                assertArrayEquals(payload, received)
            } finally {
                try { pipe[0].close() } catch (_: Exception) {}
                try { pipe[1].close() } catch (_: Exception) {}
            }

            val oversizedPipe = ParcelFileDescriptor.createPipe()
            try {
                val rejected = probe.writeBoundedPipe(
                    oversizedPipe[1],
                    "12345".toByteArray(Charsets.UTF_8),
                    4,
                )
                assertEquals(false, rejected.getBoolean("success"))
                assertTrue(rejected.getString("error").orEmpty().contains("oversized"))
                oversizedPipe[1].close()
                val received = ParcelFileDescriptor.AutoCloseInputStream(oversizedPipe[0]).use { it.readBytes() }
                assertArrayEquals(byteArrayOf(), received)
            } finally {
                try { oversizedPipe[0].close() } catch (_: Exception) {}
                try { oversizedPipe[1].close() } catch (_: Exception) {}
            }
        } finally {
            try {
                context.unbindService(connection)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun isolatedUidCannotCreateAppPrivateFilesOrCacheWorkspace() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val probeId = "test-${System.nanoTime()}"
        val filesTarget = java.io.File(context.filesDir, "isolated-workspace-probe-$probeId")
        val cacheTarget = java.io.File(context.cacheDir, "isolated-cache-probe-$probeId")
        assertTrue(!filesTarget.exists())
        assertTrue(!cacheTarget.exists())

        val connected = CountDownLatch(1)
        var remote: IIsolatedExecutionProbe? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                remote = IIsolatedExecutionProbe.Stub.asInterface(binder)
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                remote = null
            }
        }
        assertTrue(context.bindService(
            Intent(context, IsolatedExecutionProbeService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        ))
        try {
            assertTrue("Isolated probe service did not connect.", connected.await(5, TimeUnit.SECONDS))
            val result = checkNotNull(remote).probePrivateWorkspaceCreation(
                context.filesDir.absolutePath,
                context.cacheDir.absolutePath,
                probeId,
            )
            assertTrue(result.getString("error").orEmpty(), result.getBoolean("success"))
            assertNotEquals(Process.myUid(), result.getInt("uid"))
            assertEquals(false, result.getBoolean("filesWorkspaceCreated"))
            assertEquals(false, result.getBoolean("cacheWorkspaceCreated"))
            assertTrue("Isolated process must not create filesDir workspace.", !filesTarget.exists())
            assertTrue("Isolated process must not create cacheDir workspace.", !cacheTarget.exists())
        } finally {
            try {
                context.unbindService(connection)
            } catch (_: IllegalArgumentException) {
            }
            // Do not delete unexpected paths here: a failed probe must not erase evidence or pre-existing data.
        }
    }

    private fun connectedLatch(latch: CountDownLatch) {
        latch.countDown()
    }
}
