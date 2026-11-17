M-B CODESPACE STUDIO — COPILOT PROJECT RULES

PROJECT IDENTITY

Build M-B CodeSpace Studio, a professional Android-first software development workstation.

The product must make real software development possible on Android phones without requiring users to own a PC.

PRIMARY REQUIREMENTS

1. Android-first application.
2. Mandatory landscape orientation for the primary workstation experience.
3. Professional desktop-style IDE layout.
4. Real file management and project creation.
5. Functional code editor with syntax highlighting.
6. Functional integrated terminal.
7. Real project execution using supported runtimes.
8. Live application preview.
9. GitHub integration for repository operations.
10. AI-assisted coding architecture.
11. Persistent project storage.
12. Professional settings and workspace management.

TARGET DEVICE CONSTRAINTS

The application must be optimized for:

- Android 11 and later where feasible.
- ARMv7 and ARM64 compatibility where dependencies permit.
- Devices with approximately 2 GB RAM.
- Limited internal storage.
- Limited mobile data connections.

Never assume a modern flagship processor or unlimited memory.

ARCHITECTURE

Prefer:

- Kotlin
- Jetpack Compose
- Android native APIs
- Modular architecture
- Room for local metadata
- Android Storage Access Framework
- Secure GitHub OAuth
- Modular editor and runtime interfaces
- Automated Android builds through GitHub Actions

Evaluate every dependency for Android compatibility before adoption.

DESKTOP WORKSPACE

The primary coding workspace must open in landscape orientation.

Layout:

- Left: project explorer and file tree.
- Center: code editor.
- Right: preview or optional tools panel.
- Bottom: integrated terminal and output.
- Top: project tabs, run, save, GitHub and settings.

Provide responsive resizing and collapsible panels.

Do not sacrifice usable editor space on smaller screens.

DEVELOPMENT RULES

- Never create fake functionality.
- Never simulate terminal execution.
- Never expose API keys or credentials.
- Never commit secrets.
- Never overwrite existing working features without auditing them.
- Never introduce unnecessary dependencies.
- Never ignore Android lifecycle and memory constraints.
- Never claim a build or test passed without actually running it.

QUALITY REQUIREMENTS

Every feature must include:

1. Implementation.
2. Error handling.
3. Loading and empty states.
4. Relevant automated tests.
5. Accessibility considerations.
6. Documentation.

DEVELOPMENT PROCESS

Work in small, independently reviewable stages.

Before implementation:

- Inspect the repository.
- Explain architecture decisions.
- Identify risks.
- List affected files.

After implementation:

- Run relevant tests.
- Build the application.
- Review errors.
- Report limitations honestly.

PRODUCT STANDARD

The target is a production-ready product, not a prototype.

Prioritize stability, security, performance, maintainability and real functionality over unnecessary visual effects.
