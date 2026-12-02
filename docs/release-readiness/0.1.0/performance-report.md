# Performance Report — 0.1.0

**Disposition: NOT MEASURED / RELEASE BLOCKED for the 2 GB target**

No Android device or emulator performance run was available. There are no
measured startup, editor latency, heap, peak native memory, battery, thermal,
storage-pressure, or network-usage results. The generated debug APK has not
been installed or profiled and is not performance evidence.

## Implemented bounds and remaining risks

- Editor reads, saves, and recovery copies are capped at 4 MiB per file. The
  workspace will skip an oversized persisted editor selection on restore.
- Project search scans at most 16 MiB total, 1 MiB per file, and returns at
  most 100 results.
- ZIP import is limited to 5,000 entries, 32 MiB per file and 128 MiB expanded.
- Preview entry HTML is limited to 1 MiB, individual assets to 2 MiB,
  aggregate assets to 16 MiB, and requests to 256 per load.
- HTTP response bodies are limited to 1 MiB. Git clones are estimated at
  100 MiB from GitHub metadata and checked against 128 MiB on disk only after
  transfer; this is not a hard download quota.
- Compose storage/network work uses IO dispatchers and the preview follows
  lifecycle pause/resume. These implementation choices are not measurements.
- There is no app project storage quota/cleanup policy, no terminal resource
  enforcement, and no WebView CPU/memory quota.

## Required measurement plan

On a physical Android 11 ARMv7 device with approximately 2 GB RAM, test cold
start, opening/editing/saving files from 1 byte through 4 MiB, multiple tabs,
ZIP import/export at boundary sizes, preview reload/stop, Git operations,
background/foreground transitions, process death, low free storage, and
offline transitions. Record P50/P95 latency, Java and native peak memory,
crash/ANR results, bytes transferred, battery/thermal behavior, and cleanup
after failures. Repeat core flows on ARM64. Define pass thresholds before
running the matrix; no numerical performance claim is made by this report.
