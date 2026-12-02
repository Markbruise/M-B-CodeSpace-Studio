# Security Report — 0.1.0

**Review type:** source/configuration review; no dynamic penetration test,
dependency vulnerability scan, or hardware assessment was run.
**Disposition: NOT CLEARED FOR RELEASE**

## Controls observed

- The app requests `INTERNET` only. Projects use app-private storage and user-
  selected SAF documents; the manifest does not request broad storage access.
- GitHub uses device authorization without an embedded client secret.
  Tokens use AES-GCM with an Android Keystore key; credential preferences are
  excluded from cloud backup and device transfer.
- Project folders are now excluded from both legacy backup rules and Android
  12+ cloud/device-transfer rules. Users must explicitly export project ZIPs
  before migration or uninstall.
- ZIP extraction has entry, per-file and total expanded-size limits and
  rejects traversal and reserved `.git`/`.recovery` paths.
- GitHub remotes are restricted to credential-free HTTPS `github.com` URLs;
  clone rejects symlinks, and hooks are disabled for app-operated repositories.
- The preview denies external resources/navigation, disables file/content
  access and DOM storage, exposes no JavaScript bridge, and applies a CSP.
- AI transmission is opt-in, HTTPS-only, bounded, and requires confirmation
  of the provider and exact messages. The API key is Keystore-protected.
- Release signing is wired to environment-supplied values. The workflow
  requires a protected GitHub environment and a device-validation sign-off.

## Findings and release gates

| Priority | Finding | Required action |
|---|---|---|
| High | No real terminal or runtime is implemented. The `ExecutionEngine` limits are data-contract validation only; they do not constrain an OS process. | Keep terminal/runtime unavailable. Do not add a process adapter until isolation, file brokering, resource limits, cancellation, and Android 11 ARM tests are demonstrated. |
| High | Git clone checks actual disk size only after JGit completes the download. GitHub's reported repository size is a preflight estimate, not a hard transfer or disk quota. | Add enforceable transfer/disk quotas or remove remote clone from the release capability set; test low-storage failure and cleanup. |
| Medium | AI context is not automatically redacted. Explicit consent does not identify credentials pasted into source/context, and provider retention is outside app control. | Keep the exact-message review and document user responsibility. Consider local secret scanning/redaction before broad release. |
| Medium | Preview JavaScript is user-controlled and can consume CPU/memory despite bounded HTML/assets and a renderer recovery callback. Those bounds are not execution quotas. | Treat preview as untrusted code; profile and stress on target hardware and retain clear stop/recovery behavior. |
| Medium | Sora Editor and JGit plus transitive dependencies need an Android/API review and complete third-party notices. | Complete dependency/API review, license notices, and update-policy review before publishing. |

No confirmed credential disclosure or path-traversal bypass was established in
this static pass. This is not a certification that the application is free of
vulnerabilities. The system backup service is outside app-private storage;
the explicit project exclusions reduce accidental project upload but require
users to manage their own exports.
