# M-B CodeSpace Studio Extension SDK

**SDK format:** 1  
**Extension API:** 1  
**Studio compatibility:** M-B Studio 0.1.0  
**Current runtime status:** package management only; extension code is not loaded or executed.

## Package format

An `.mbextension` file is a ZIP archive with a root `manifest.json`. Package
files are retained inside app-private storage and are not extracted or executed.
The current host accepts packages no larger than 8 MiB, with at most 512
entries, 8 MiB per expanded entry, and 32 MiB total expanded data. Paths must
be relative, unique, and must not contain `.` or `..` path segments, backslashes,
or drive prefixes. Up to 50 packages and 64 MiB total installed package data
are supported; at most 20 marketplaces can be configured.

Example manifest:

```json
{
  "identifier": "example.color-tools",
  "name": "Color Tools",
  "version": "1.2.0",
  "author": "Example Studio",
  "description": "Color-related editor tools.",
  "apiVersion": 1,
  "minimumStudioVersion": "0.1.0",
  "maximumStudioVersion": null,
  "permissions": ["project.read"],
  "activationEvents": ["onFileOpen"],
  "settings": [
    {
      "key": "palette",
      "label": "Palette",
      "type": "choice",
      "defaultValue": "neutral",
      "choices": ["neutral", "warm", "cool"]
    },
    {
      "key": "showHints",
      "label": "Show hints",
      "type": "boolean",
      "defaultValue": "true",
      "choices": []
    },
    {
      "key": "label",
      "label": "Custom label",
      "type": "text",
      "defaultValue": "",
      "choices": []
    }
  ]
}
```

Identifiers use lowercase reverse-domain names such as
`publisher.extension-name`. Versions and host version bounds use numeric
`MAJOR.MINOR.PATCH`. Supported activation event identifiers are `onStartup`,
`onProjectOpen`, `onFileOpen`, `onSave`, and `onCommand`; they are metadata
only until a safe runtime is available. The host rejects executable entry
point fields. Permission identifiers are `project.read`, `project.write`,
`network`, `terminal.execute`, `github.access`, and `ai.request`. Unknown or
duplicate permissions, invalid settings, and incompatible API versions are
rejected.

## Marketplace catalog

A marketplace is a user-added HTTPS URL returning this JSON document:

```json
{
  "schemaVersion": 1,
  "extensions": [
    {
      "identifier": "example.color-tools",
      "name": "Color Tools",
      "version": "1.2.0",
      "author": "Example Studio",
      "description": "Color-related editor tools.",
      "apiVersion": 1,
      "minimumStudioVersion": "0.1.0",
      "maximumStudioVersion": null,
      "permissions": ["project.read"],
      "activationEvents": ["onFileOpen"],
      "settings": [],
      "packageUrl": "https://extensions.example.org/color-tools-1.2.0.mbextension",
      "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
  ]
}
```

Catalog and package requests do not follow redirects, include no account
credentials, and are bounded by response size and timeout. Marketplace package
downloads are verified against the catalog SHA-256 and the embedded manifest
must exactly match catalog metadata. A digest only checks that the downloaded
file matches the selected catalog; it is **not** a publisher signature or an
independent trust endorsement. Add catalogs only when you trust their
operators. Updates are user-confirmed and preserve only settings and grants
that remain declared by the new version. New permissions are never implicitly
granted.

## Host API and storage contract

The host API version is `1`. The Kotlin contracts are `ExtensionApi` and
`ExtensionStorage` in `app/src/main/java/com/markbruise/codespace/ExtensionSystem.kt`.
An API context is available only for an installed, compatible, enabled
extension. `hasPermission` checks the user's recorded grant against the
extension's current manifest. Each extension has a private string key/value
store: keys are limited to 128 characters, values to 16 KiB, and total storage
to 256 KiB. Uninstall removes this storage.

Extension packages and their private storage are excluded from Android cloud
backup and device transfer. Export or retain the original package and marketplace
catalog outside the application if you need to restore them after reinstall.

This API context is a host contract, not an extension execution mechanism.
No project-file, network, terminal, GitHub, or AI operation is exposed to
third-party code in this release. Granting a permission records the user's
choice but does not confer any process or Android permission. Do not implement
dynamic class loading, WebView bridges, or `DexClassLoader` as a substitute
for an isolated runtime.

## Future project templates and AI providers

The host provides typed `ProjectTemplateRegistry` and `AiProviderRegistry`
extension points for built-in or separately reviewed host integrations.
Currently installed extension packages cannot register or execute either
contribution type: there is no extension runtime or capability broker. Future
extension contributions require an approved, versioned API, explicit
permissions and user consent, provider credential isolation, lifecycle and
resource limits, and Android 11 ARMv7/ARM64 validation. Do not treat package
metadata or a marketplace listing as approval to execute contribution code.

The package manager, manifest format, marketplace protocol, compatibility
checks, user settings, and permission review are available now. Executable
extensions, publisher signatures, marketplace moderation, and a cross-process
capability broker require separate design, threat modeling, and Android 11
ARMv7/ARM64 validation before the API can expose operational capabilities.
