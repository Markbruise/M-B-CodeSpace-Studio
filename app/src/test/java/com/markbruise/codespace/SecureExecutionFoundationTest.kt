package com.markbruise.codespace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
