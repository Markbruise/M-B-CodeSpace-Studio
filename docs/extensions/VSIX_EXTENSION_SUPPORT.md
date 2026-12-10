# VSIX Extension Import and Compatibility Requirement

## Product requirement

M-B CodeSpace Studio should eventually let users import and manage VS Code-compatible `.vsix` extension packages, including packages selected from device storage. This is a planned platform capability, not a claim that arbitrary VS Code extensions already work.

## Reference package inspected

The user supplied `aiqou-1.0.25.vsix` (27.21 MB). Its package metadata identifies:

- Extension: `aiqou`, version `1.0.25`, publisher `aiqou`
- VS Code engine: `^1.84.0`
- Declared Node engine: `20.19.2`
- Entry point: `./dist/extension.js`
- Extension kind: `workspace`
- Activation: language activation and startup completion
- No bundled native `.node`, `.so`, `.dll`, or `.exe` files were found in the package.

The package README describes an autonomous coding agent with repository access, file edits, terminal commands, browser control, model/provider connections, MCP servers, indexing, custom modes, and project rules. These are descriptions from the package, not independently verified working capabilities in this app.

## Important architecture distinction

A VSIX is not simply a ZIP plugin that can be copied into the current native Android app. This package expects the VS Code extension API and a compatible extension host/runtime. M-B CodeSpace Studio currently has a native Android/Kotlin application architecture. Supporting VSIX import therefore requires an extension-host compatibility architecture or a clearly scoped compatibility layer; extracting the archive alone will not make the extension run.

## Proposed implementation stages

1. **Import and inspection:** use Android's document picker; validate ZIP structure, `extension.vsixmanifest`, `extension/package.json`, identity, version, publisher, engine constraints, package size, path traversal, duplicate paths, and archive expansion limits.
2. **Trust and permissions:** show publisher, requested capabilities, network access, workspace/file access, terminal/process execution, browser control, MCP connections, and credential access. Require explicit user approval. Provide disable/uninstall/revoke controls. Never silently execute imported extension code.
3. **Extension catalog and storage:** install into an app-private extension directory; maintain a registry, version metadata, enable/disable state, integrity hashes, rollback, and clean uninstall.
4. **Compatibility classification:** distinguish metadata/importable packages from runnable packages. Check VS Code API requirements, extension kind, Node runtime/API requirements, native modules, architecture, and Android API level before enabling.
5. **Runtime architecture:** prototype an isolated extension host with a deliberately limited VS Code API bridge. Expose safe app services through explicit capabilities. Keep terminal execution, filesystem writes, network, browser, MCP, and secret access permission-gated.
6. **API 21 strategy:** preserve Android 5 installation support for the host app. Do not assume that modern Node runtimes or every VSIX extension can execute on API 21. Offer a compatible remote execution option where local runtime support is impossible, with explicit disclosure and consent.
7. **Compatibility tiers:** label packages as (a) importable/inspectable, (b) runnable with limited API support, (c) fully supported, or (d) unsupported. Publish a tested extension compatibility list.
8. **Validation:** test malformed and hostile archives, signature/hash integrity, permission boundaries, process lifecycle, memory limits, offline behavior, app upgrades, rollback, and representative Android API/ABI combinations.

## Acceptance criteria

- Users can select a `.vsix` through the Android file picker and see accurate package metadata before installation.
- Invalid or unsafe packages are rejected without modifying installed extensions.
- Import does not imply runtime compatibility.
- Unsupported API/runtime requirements are reported clearly.
- Extension execution is isolated and capability-gated; no silent terminal or network execution.
- Android 5 remains an explicit host-app compatibility target, while each extension's own runtime requirements are assessed separately.
- Aiqou is used as a real-world compatibility test case; do not claim it is supported until its required VS Code APIs and runtime behavior pass tests.

## Security note

Extensions can execute code and may read or modify project files, invoke commands, and contact remote services. A VSIX importer must be treated as a code execution and supply-chain security boundary, not merely a file upload feature.
