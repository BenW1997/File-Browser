# Phase 4 — Viewer / Inspector / Analyzer UX Design

**Date:** 2026-12-11
**Status:** Approved by user (approach + both forks confirmed in conversation; "go ahead with the design")
**Findings addressed:** F12, AC1, F13, F14, A1 (stable IDs from `docs/ui-ux-review.md`)

## Intent & Why

The viewer/inspector/analyzer surface carries five Important findings that make core interactions fail or mislead:

- The image viewer cannot be panned or pinch-zoomed and is invisible to TalkBack (F12, AC1).
- The inspector blocks the UI on multi-GB checksums, cannot inspect folders, shows raw byte counts and raw URIs, and offers no actions (F13).
- The analyzer always sizes *all of internal storage* instead of the folder being browsed, with no cancel and no proportion bars (F14).
- The inspector is a fixed 320dp overlay with no dismiss affordance that swallows the screen on the cover display (A1).

This phase makes those interactions usable, honest, and accessible.

## Goals

- **F12:** pinch-to-zoom + pan on the image viewer; drag-down-to-close; image edges reachable when zoomed.
- **AC1:** the full-screen image is announced to TalkBack (file name as `contentDescription`); the zoom level is perceivable.
- **F13:** inspector renders file details immediately; checksums compute in a cancellable background job (no UI block, no infinite spinner); folders can be inspected; size shown via `formatBytes`; a copy-hash action.
- **F14:** the analyzer sizes the *current* folder of the active pane, not `internalRoot`; it is cancellable; rows show proportion bars scaled to the largest entry.
- **A1:** the inspector gains a scrim + tap-outside dismiss and an adaptive width so it never overflows or silently swallows browsing.

## Non-goals / deferred

- Inspector reflow to a bottom sheet on narrow screens — **deferred to Phase 5** (adaptive layout), per user.
- Rename/delete inspector actions — **rejected**; copy-hash only (per user). Rename/delete remain reachable via the long-press toolbar.
- Per-byte checksum progress (would require `FileOps.computeHash` surgery) — **out of scope**; the inspector shows a "computing checksums" state + cancel instead.
- Recursive/regex search UI — still deferred (the Phase 2b in-folder filter stands).

## Constraints

- Existing dependencies only. `detectTransformGestures` and the drag-gesture detectors come from `androidx.compose.foundation.gestures` (foundation is already a dependency; the import is added to `NavComponents.kt`). No new artifacts.
- `FileOps.computeHash` reads the whole file with no progress emission; `FileOps.hash` (Flow) emits once. Checksums stay cancellable but without per-byte progress (see non-goals).
- `ViewerState.Image` carries `uri` only. The TalkBack name is derived from the URI's last path segment — no model change (my call).
- The analyzer is triggered by the rail item `NavLocation.Analyzer` via `handleNavLocation` → `runAnalyzer(pane, loc.uri)` where `loc.uri = internalRoot` (`AppViewModel.kt:194`). The fix redirects it to the pane's current folder; the Analyzer nav item's `uri` becomes vestigial (left in place — no model churn).
- The inspector is rendered in the outer full-screen `Box`, aligned `CenterEnd` (`MainActivity.kt:291-297`). The scrim is added there, behind the card.
- Build stays clean: `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero `w:` lines. Verification is `assembleDebug` only (no emulator/test suite on this host). No git commits without an explicit request.

## Approaches considered

The overall approach — fix each finding per the review with minimal surface churn — had no real competition: the findings are well-defined and the existing code shapes the fix. Two genuine forks were put to the user and decided:

1. **Inspector reflow (A1):** (a) adaptive-width + scrim + tap-dismiss now, bottom-sheet-on-narrow later; vs. (b) full bottom-sheet reflow now. **User picked (a)** — it fixes the occlusion without a layout rework, and the reflow belongs in Phase 5's adaptive-layout pass.
2. **Inspector actions (F13):** copy-hash only vs. also rename/delete. **User picked copy-hash only** — it is the one action genuinely *new* to the inspector; rename/delete are already reachable via long-press and would add destructive surface to a details panel.

## The design (how it gets built)

### F12 + AC1 — Image viewer (`ViewerOverlay` Image branch, `NavComponents.kt`)

- Add `pointerInput` + `detectTransformGestures` to the `AsyncImage`: pinch adjusts `state.zoom` (clamped 0.5–5×, reusing the `setViewerZoom` clamp); one-finger drag pans via a remembered offset applied through `graphicsLayer(translationX/translationY)`.
- Disambiguation: when `zoom == 1f` (nothing to pan), a downward drag translates the image and dismisses on release past a threshold (~25–30% of height), else springs back; when `zoom > 1f`, drag pans freely.
- Pan bounds: clamp offsets so the image cannot be dragged into empty space (bounds derived from zoom vs. screen size).
- AC1: `contentDescription` = the file name (URI last segment); the zoom-% control cluster gets a semantic label. The zoom % is already a readable `Text`.
- The existing ±zoom buttons + Close button remain (accessibility/precision).

### F13 — Inspector (`showInspector`/`computeHashes`, `InspectorView.kt`, `Models.kt`, `NavComponents.kt`)

- **Details first:** `showInspector` fetches `details` (fast metadata) and renders `Loaded` immediately; checksums move to a separate cancellable background job (`viewModelScope` `Job`).
- **State:** extend `InspectorState.Loaded` with `hashesComputing: Boolean` (my call) so the panel shows details + a "Computing checksums…" hint while the job runs, then reveals hashes.
- **Cancel:** a `cancelInspector()` cancels the hashing job (wired to back handling + a cancel affordance in the computing state).
- **Folders:** the row info button appears for folders too; folder details show name, path, item count (fast `provider.list` count) and size computed asynchronously via `directorySize` (the same async slot as hashes). No checksums for folders.
- **Honest values:** size via `formatBytes` (replaces `"${sizeBytes} bytes"`).
- **Action:** a "Copy hash" button per checksum (clipboard), shown once hashes are ready.

### F14 — Analyzer (`handleNavLocation`, `runAnalyzer`, `AnalyzerSheet`)

- **Scope:** the Analyzer branch of `handleNavLocation` calls `runAnalyzer(pane, _panes.value[pane]?.currentUri ?: internalRoot)` — the active pane's current folder, not `internalRoot`. `AnalyzerUiState.dirUri` carries that folder (retry reuses it).
- **Cancel:** keep the scan `Job`; a cancel button in the computing state dismisses + cancels.
- **Proportion bars:** each `FolderSizeRow` renders a progress bar with `progress = sizeBytes / maxSize` (max across rows), alongside name + `formatBytes` size.

### A1 — Inspector overlay (`MainActivity.kt`, `InspectorView.kt`)

- **Scrim + tap-outside:** render a full-screen `Box` with a semi-transparent scrim that is `clickable { dismissInspector() }`, drawn behind the `InspectorView`; taps outside the card dismiss it. The existing Close button stays.
- **Adaptive width:** replace the fixed `width(320.dp)` with a width capped at 320dp that shrinks to fit narrow screens, so it never overflows a narrow cover pane. (Full bottom-sheet reflow remains Phase 5.)

## What's left to the builder

- Exact gesture disambiguation + pan-bound math in `ViewerOverlay` (the zoom==1 vs >1 drag split, threshold, spring-back).
- The precise adaptive-width mechanism for the inspector (whether `widthIn` suffices or a `BoxWithConstraints`-computed width is needed) — settle against the cover-screen width.
- Clipboard API for copy-hash (Compose `LocalClipboardManager` vs. Android `ClipboardManager`).
- Whether folder item count + async size share one background job or two.

## Files touched

`NavComponents.kt` (ViewerOverlay gestures/AC1, row info button for folders, AnalyzerSheet bars/cancel), `AppViewModel.kt` (showInspector/computeHashes async + cancel, runAnalyzer scope + cancel job, dismissInspector), `Models.kt` (`InspectorState.Loaded.hashesComputing`), `InspectorView.kt` (details-first layout, computing hint, folder fields, copy-hash, adaptive width), `MainActivity.kt` (inspector scrim wiring).

## Verification

`./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero `w:` lines, per task. No emulator/test suite on this host. No git commits.