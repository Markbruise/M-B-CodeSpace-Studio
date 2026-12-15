# Phase 2B.10 — Scoped project-data handoff design

**Status: DESIGN / IMPLEMENTATION GATE — no file grants or command execution are enabled.**

This document follows the isolated-UID proof merged in PR #20. It defines the security boundary for the next implementation step; it is not evidence that the broker or a terminal filesystem already exists.

## Verified starting point

- `:isolated_execution` is declared with `android:isolatedProcess="true"`.
- Instrumentation on API 21 and API 30 passed for the current proof: the probe reports a UID different from the app and cannot read a test file in the app-private directory.
- `IsolatedExecutionProbeService` is deliberately only a probe. It has no project broker, credentials, network client, PTY, shell launcher, or execution capability.
- `SecureExecutionService` still runs under the application UID in `:execution`; its direct `filesDir/projects` broker must not be moved unchanged into the isolated process.
- All execution capabilities remain rejected.

## Security objectives

1. The app process remains the sole authority for selecting a project and authorizing paths.
2. The isolated process never receives the app UID, app-private directory path as an access mechanism, app credentials, Git metadata, or broad storage/network permissions.
3. A grant identifies one project, one relative path, one access mode, one bounded byte count, and one short-lived session.
4. Grants are unforgeable, non-transferable beyond the intended Binder session, expiring, revocable, and cleaned up after process death.
5. Path validation occurs in the trusted app process before opening a file; canonical-path checks alone must not be treated as sufficient against symlink races.
6. If the target API cannot enforce the required property, that capability remains unavailable.

## Transport feasibility probe (not a project broker)

A narrow instrumentation probe is being added before any project-file grant is implemented:

- The trusted test process creates an anonymous pipe and transfers only its read endpoint over Binder to the isolated service; the isolated service consumes it with a strict byte ceiling.
- In the reverse direction, the trusted test process transfers only a write endpoint; the isolated service writes a bounded payload and closes its received descriptor.
- Instrumentation verifies payload direction, byte-limit rejection, descriptor closure, and that the service still runs under a distinct UID.
- The probe does not accept a project path, open project files, expose directory handles, create grants, or enable command execution.

Passing both transport-direction probes establishes only that bounded anonymous-pipe descriptor handoff works on the tested Android versions. It does **not** answer the separate workspace-feasibility question below, prove project-file path safety, implement a broker, or authorize a terminal runtime. API 21/API 30 CI results and physical ARMv7/ARM64 evidence are still required.

## Preferred transport: broker-opened file descriptors

Use Android Binder to transfer narrowly scoped `ParcelFileDescriptor` handles, not raw app-private paths.

- The trusted app-side broker validates the active project, session owner, path policy, file type, size, and requested mode.
- For reads, it opens the exact approved regular file and transfers a read-only descriptor to the isolated process. The descriptor is the authority; the isolated process must not reopen the app-private path.
- For writes, do not pass a descriptor to an existing project file. Prefer a bounded one-way pipe: the isolated process writes bytes to the pipe; the trusted broker drains the pipe, enforces a hard byte cap, validates the session again, and commits through the existing atomic-write path. A failed, cancelled, expired, or over-limit transfer is discarded.
- For directory enumeration, return a bounded manifest of relative paths and metadata through Binder. Never grant the project root or an unrestricted directory descriptor.
- Avoid passing file descriptors for symlinks, sockets, devices, FIFOs, Git internals, recovery/staging files, or reserved paths.
- Close every descriptor on success, error, timeout, Binder death, service death, and session revocation.

The exact implementation must prove the directionality of pipe descriptors and ownership/close behavior with instrumentation before it is used by any runtime.

## Path and file policy

- Normalize and validate a relative path; reject absolute paths, empty segments, `.`, `..`, backslashes, NUL/control characters, reserved internal directories, and overlong paths.
- Resolve from a trusted project root using race-resistant file opening where available. A check-then-open canonical-path sequence is not enough if an attacker can replace a path component with a symlink between the check and open.
- Open only regular files. Enforce a maximum per-file size and a maximum aggregate snapshot/transfer size.
- Treat project contents as untrusted input. File names and contents must never become shell arguments or executable commands by implication.
- Keep Git metadata, credentials, settings, extension storage, update downloads, and other projects outside the broker allowlist.
- Revalidate session identity, caller UID, expiry, cancellation, and grant state on every broker operation.

## Isolated app-private workspace feasibility probe

The instrumentation suite now includes a narrowly scoped check that asks the isolated UID to create uniquely named child directories under the application's own `filesDir` and `cacheDir`. The test asserts that neither directory is created and verifies the host process sees no residue.

This is a negative feasibility check for those two app-private roots only. It does not prove that every possible OS-managed isolated workspace is unavailable, and it is not a substitute for testing on supported physical devices and ABIs. A passing test supports keeping app-private path access denied; it does not create a usable project workspace.

## Important unresolved filesystem question

A set of file descriptors is not a POSIX project filesystem. A PTY child process generally expects a working directory and path-based file access. Do not claim that descriptor handoff alone provides a usable terminal workspace.

Before choosing the runtime layout, prove one of these approaches on API 21 and API 30, and on the supported physical ABIs:

1. A bounded, private workspace that the isolated UID itself can create and own without gaining access to app-private storage; or
2. A deliberately constrained runtime that uses brokered file operations and does not pretend to provide unrestricted POSIX filesystem semantics.

Do not use shared external storage, broad URI grants, app-UID helper execution, root, or PRoot as a substitute for the isolation boundary. If neither approach is viable on a target, disable filesystem-backed execution there.

## Required tests before implementation can be accepted

- App-private secret/preferences/token-store paths cannot be opened directly by the isolated UID.
- A read grant exposes only the selected file bytes; traversal, symlink escape, reserved paths, directories, special files, and oversized files are rejected.
- A write pipe cannot overwrite a target until the broker has validated the complete bounded payload and session; overflow and disconnect leave the original file intact.
- Expired, revoked, wrong-session, wrong-project, and wrong-caller grants fail.
- A descriptor cannot be reused after revocation; process death and Binder death close/revoke all outstanding grants.
- Concurrent reads/writes cannot bypass per-file and aggregate limits.
- API 21 and API 30 instrumentation cover descriptor ownership, closure, failure paths, and service restart.
- Tests assert that no app-private path is opened by the isolated process.

## Non-goals

- No command execution, PTY, shell, language runtime, package manager, or project write access is enabled by this design document.
- No broad directory descriptor, whole-project unrestricted mount, or silent same-UID fallback.
- No claim of a complete sandbox until the filesystem, process, network, and resource boundaries are independently verified.

**Gate:** implementation may begin only after the filesystem-workspace feasibility question is answered with device/API evidence. Keep execution fail-closed until all tests above pass.
