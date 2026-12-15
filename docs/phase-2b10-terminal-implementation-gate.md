# Phase 2B.10 — Real terminal implementation gate

**Status: IN PROGRESS — no operating-system command execution is enabled.**

This milestone follows Phase 2B.9. It does not authorize advancing to Phase 2C.

## Current verified baseline

- `ExecutionEngine` defines bounded requests, input, output, stop, and exit contracts.
- `SecureExecutionService` is a private Android service in the `:execution` process.
- The service currently shares the application UID. Its same-UID check and file broker protect IPC/session operations, but this process boundary is not a security sandbox.
- `ExecutionCapabilityPolicy` rejects all commands. This fail-closed behavior is intentional.
- The Terminal panel currently displays WebView preview console output; it is not a shell or PTY.
- `ExecutionLimits` currently validates request values. It does not enforce OS process CPU, memory, or process-count limits.

## Security decision

Do not enable `ProcessBuilder`, `/system/bin/sh`, a PTY, a language runtime, or arbitrary project commands in the existing same-UID service.

A separate Android process is not sufficient isolation. The next process adapter must use a distinct OS security identity (an Android isolated service/process or a demonstrably equivalent boundary) and must not gain access to app-private data, credentials, Git metadata, or unrelated projects. Project access must remain narrowly mediated and session-scoped.

An isolated process cannot simply reuse the current file broker's direct `filesDir/projects` access. The broker must be redesigned so the isolated executor receives only explicitly authorized project data/handles. Do not weaken the isolated process by granting it the app UID or broad storage/network permissions to make the implementation convenient.

## Implementation work packages

1. **Isolation proof**
   - Add an isolated execution component with a distinct UID.
   - Prove from instrumentation that the executor UID differs from the app UID.
   - Prove it cannot directly read app-private preferences, token stores, other projects, or app-private files.
   - Keep the existing service and all capabilities fail-closed until the proof passes.

2. **PTY/process proof**
   - Start a real child process using a PTY (not a Compose prompt simulation and not WebView console output).
   - Verify stdin, stdout, stderr, terminal resize where supported, exit status, process-group termination, and cleanup.
   - Never assume `/system/bin/sh` is a portable development toolchain; expose only verified executables/capabilities.

3. **Resource enforcement**
   - Enforce wall-clock timeout, output bytes, input bytes, memory, CPU time, and process count at the OS/process boundary.
   - Request-object validation alone is not enforcement.
   - If Android does not expose a reliable control on a target API/device, disable that capability rather than displaying a false limit.

4. **Project file broker**
   - Keep all paths project-relative and reject traversal, symlink escape, reserved paths, and unexpected file types.
   - Use narrowly scoped, expiring, revocable grants and bounded file descriptors or brokered content.
   - Ensure executor termination revokes all grants and closes all descriptors.

5. **Terminal UI integration**
   - Separate preview-console output from terminal sessions.
   - Support session identity, command/input, streaming output, stop, exit status, and clear unavailable/error states.
   - Do not claim PTY, shell, or language runtime support unless the matching provider is actually available.

6. **Validation matrix**
   - Unit tests for policy, path, lifecycle, stream limits, cancellation, and resource-policy failures.
   - API 21 and API 30 emulator instrumentation.
   - Physical Android 11 ARMv7 and ARM64 validation, including the low-memory ARMv7 target.
   - Verify cold start, PTY startup, interactive input/output, cancellation, timeout, process death, and cleanup.
   - Record device model, API level, ABI, kernel/OS observations, and exact tested capabilities.

## Acceptance criteria

Phase 2B.10 is not complete until all of the following are evidenced:

- A real PTY-backed child process starts and accepts interactive input.
- Output is streamed and bounded; exit status is accurate.
- Stop, timeout, process death, and app/service lifecycle cleanup terminate the child and release resources.
- The execution process has a distinct OS identity and cannot directly access app credentials or unrelated app-private data.
- Project access is limited to the selected project and approved paths.
- Resource limits claimed in the UI are enforced, not merely stored in a data class.
- API 21/API 30 and ARMv7/ARM64 tests pass for every capability declared supported.
- Documentation and UI accurately list unsupported commands and platform limitations.

## Non-goals for this milestone

- No unrestricted Linux distribution, root access, PRoot-as-sandbox, or unrestricted package manager.
- No claim that Android provides a general-purpose container equivalent to desktop Linux.
- No shell/runtime fallback that silently runs in the main app UID.
- No Phase 2C debugger, Phase 2D executable extensions, Phase 2E mobile UI expansion, or public release work.

**Safety rule:** if the isolation or resource-control proof fails on a device/API/ABI, that capability remains unavailable on that target. A truthful unavailable state is preferable to an insecure fake terminal.
