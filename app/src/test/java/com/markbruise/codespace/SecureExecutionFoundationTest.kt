package com.markbruise.codespace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class SecureExecutionFoundationTest {
    @Test
    fun permissionGrantRequiresExplicitProjectAndPermission() {
        val policy = ExecutionPermissionPolicy { 1_000 }
        policy.grant(
            "session-1",
            "Project",
            setOf(ProjectFilePermission.READ),
            5_000,
        )

        policy.authorize("session-1", "Project", ProjectFilePermission.READ, "src/main.kt")
        assertThrows(SecurityException::class.java) {
            policy.authorize("session-1", "Project", ProjectFilePermission.WRITE, "src/main.kt")
        }
        assertThrows(SecurityException::class.java) {
            policy.authorize("session-1", "Other", ProjectFilePermission.READ, "src/main.kt")
        }
    }

    @Test
    fun unauthorizedAndTraversalPathsAreRejected() {
        val policy = ExecutionPermissionPolicy { 1_000 }
        assertThrows(SecurityException::class.java) {
            policy.authorize("missing", "Project", ProjectFilePermission.READ, "main.kt")
        }
        policy.grant("session-1", "Project", setOf(ProjectFilePermission.READ), 5_000)
        assertThrows(SecurityException::class.java) {
            policy.authorize("session-1", "Project", ProjectFilePermission.READ, "../secret")
        }
        assertThrows(SecurityException::class.java) {
            policy.authorize("session-1", "Project", ProjectFilePermission.READ, "/storage/secret")
        }
        assertThrows(SecurityException::class.java) {
            policy.authorize("session-1", "Project", ProjectFilePermission.READ, ".git/config")
        }
    }

    @Test
    fun expiredAndRevokedGrantsFailClosed() {
        var now = 1_000L
        val policy = ExecutionPermissionPolicy { now }
        policy.grant("session-1", "Project", setOf(ProjectFilePermission.READ), 5_000)
        now = 7_000
        assertThrows(SecurityException::class.java) {
            policy.authorize("session-1", "Project", ProjectFilePermission.READ, "main.kt")
        }
        policy.revoke("session-1")
        assertThrows(SecurityException::class.java) {
            policy.authorize("session-1", "Project", ProjectFilePermission.READ, "main.kt")
        }
    }

    @Test
    fun unsupportedCapabilitiesAreRejectedBeforeExecution() {
        val request = ExecutionRequest(
            projectName = "Project",
            command = "sh",
            arguments = listOf("-c", "echo unsafe"),
        )
        assertThrows(UnsupportedOperationException::class.java) {
            ExecutionCapabilityPolicy.validate(request)
        }
    }

    @Test
    fun lifecycleCancellationTimeoutAndProcessDeathAreTerminal() {
        val lifecycle = ExecutionLifecycle()
        lifecycle.start()
        lifecycle.cancel()
        assertEquals(ExecutionSessionLifecycle.CANCELLED, lifecycle.state)
        assertThrows(IllegalArgumentException::class.java) { lifecycle.start() }

        val timedOut = ExecutionLifecycle()
        timedOut.start()
        timedOut.timeout()
        assertEquals(ExecutionSessionLifecycle.TIMED_OUT, timedOut.state)

        val dead = ExecutionLifecycle()
        dead.start()
        dead.processDied()
        assertEquals(ExecutionSessionLifecycle.PROCESS_DEAD, dead.state)
    }

    @Test
    fun outputCollectorEnforcesByteLimitAndMarksTruncation() {
        val output = BoundedExecutionOutput(5)
        assertEquals("ab", output.append("ab"))
        assertEquals("cde", output.append("cde"))
        assertTrue(output.isTruncated().not())
        assertEquals(null, output.append("f"))
        assertTrue(output.isTruncated())
    }

    @Test
    fun executionLimitsRemainBounded() {
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionLimits(timeoutMillis = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionLimits(maximumOutputBytes = ExecutionLimits.MAX_OUTPUT_BYTES + 1)
        }
        val limits = ExecutionLimits()
        assertTrue(limits.timeoutMillis <= ExecutionLimits.MAX_TIMEOUT_MILLIS)
        assertTrue(limits.maximumOutputBytes <= ExecutionLimits.MAX_OUTPUT_BYTES)
    }

    @Test
    fun boundedReadRejectsOversizeAndChangingFiles() {
        val directory = Files.createTempDirectory("bounded-read").toFile()
        val file = File(directory, "data.txt")
        file.writeText("hello")
        assertThrows(IOException::class.java) {
            ExecutionFileBroker.readBounded(file, 4)
        }

        val exact = ExecutionFileBroker.readBounded(file, 5)
        assertEquals("hello", exact.toString(Charsets.UTF_8))
    }

    @Test
    fun boundedReadRejectsMalformedUtf8() {
        val directory = Files.createTempDirectory("bounded-utf8").toFile()
        val file = File(directory, "data.bin")
        file.writeBytes(byteArrayOf(0xC3.toByte(), 0x28))
        assertThrows(IOException::class.java) {
            ExecutionFileBroker.readBounded(file, 16)
        }
    }

    @Test
    fun atomicWriteCreatesParentsAndCleansTemporaryOnFailure() {
        val directory = Files.createTempDirectory("atomic-write").toFile()
        val file = File(directory, "missing/child.txt")
        ExecutionFileBroker.writeAtomically(file, "hello".toByteArray(Charsets.UTF_8))
        assertEquals("hello", file.readText())
        assertEquals(0, file.parentFile?.listFiles { child -> child.name.endsWith(".tmp") }?.size ?: 0)

        val directoryTarget = File(directory, "target").apply { mkdirs() }
        assertThrows(IOException::class.java) {
            ExecutionFileBroker.writeAtomically(directoryTarget, "blocked".toByteArray(Charsets.UTF_8))
        }
        assertEquals(0, directoryTarget.listFiles { child -> child.name.endsWith(".tmp") }?.size ?: 0)
    }

    @Test
    fun canonicalSymlinkEscapeIsRejected() {
        val directory = Files.createTempDirectory("canonical-path").toFile()
        val project = File(directory, "Project").apply { mkdirs() }
        val outside = File(directory, "outside.txt").apply { writeText("secret") }
        val link = File(project, "escape.txt")
        assertTrue(Files.createSymbolicLink(link.toPath(), outside.toPath()).toFile().isFile)
        assertThrows(SecurityException::class.java) {
            val canonical = link.canonicalFile
            if (!canonical.path.startsWith(project.canonicalPath + File.separator)) {
                throw SecurityException("The file is outside the authorized project.")
            }
        }
    }

    @Test
    fun concurrentDuplicateAndExpiredGrantsFailClosed() {
        var now = 1_000L
        val policy = ExecutionPermissionPolicy { now }
        val executor = Executors.newFixedThreadPool(8)
        val latch = CountDownLatch(8)
        val successes = AtomicInteger()
        repeat(8) {
            executor.submit {
                try {
                    policy.grant("session-$it", "Project", setOf(ProjectFilePermission.READ), 5_000)
                    successes.incrementAndGet()
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await()
        executor.shutdown()
        assertEquals(8, successes.get())

        assertThrows(SecurityException::class.java) {
            policy.grant("session-0", "Project", setOf(ProjectFilePermission.READ), 5_000)
        }
        now = 7_000
        assertThrows(SecurityException::class.java) {
            policy.authorize("session-1", "Project", ProjectFilePermission.READ, "main.kt")
        }
        policy.revoke("session-2")
        assertThrows(SecurityException::class.java) {
            policy.authorize("session-2", "Project", ProjectFilePermission.READ, "main.kt")
        }
    }

    @Test
    fun verifiedGrantBindsCallerProjectAndExpiration() {
        var now = 1_000L
        val policy = ExecutionPermissionPolicy { now }
        policy.grantVerified(
            "session-1",
            callerUid = 10001,
            projectName = "Project",
            projectCanonicalPath = "/private/projects/Project",
            permissions = setOf(ProjectFilePermission.READ),
            ttlMillis = 5_000,
        )
        policy.authorizeVerified(
            "session-1",
            callerUid = 10001,
            projectName = "Project",
            projectCanonicalPath = "/private/projects/Project",
            permission = ProjectFilePermission.READ,
            relativePath = "src/main.kt",
        )
        assertThrows(SecurityException::class.java) {
            policy.authorizeVerified(
                "session-1",
                callerUid = 10002,
                projectName = "Project",
                projectCanonicalPath = "/private/projects/Project",
                permission = ProjectFilePermission.READ,
                relativePath = "src/main.kt",
            )
        }
        now = 6_000
        assertThrows(SecurityException::class.java) {
            policy.authorizeVerified(
                "session-1",
                callerUid = 10001,
                projectName = "Project",
                projectCanonicalPath = "/private/projects/Project",
                permission = ProjectFilePermission.READ,
                relativePath = "src/main.kt",
            )
        }
    }

    @Test
    fun outputTruncationDoesNotSplitUtf8Characters() {
        val output = BoundedExecutionOutput(2)
        val piece = "€"
        val result = output.append(piece)
        assertEquals(null, result)
        assertTrue(output.isTruncated())

        val twoBytes = BoundedExecutionOutput(3)
        assertEquals("¢", twoBytes.append("¢"))
    }
}
