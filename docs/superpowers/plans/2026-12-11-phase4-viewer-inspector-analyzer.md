# Phase 4 — Viewer / Inspector / Analyzer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (native/inline on this host — see Global Constraints) to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the image viewer gesture-driven and accessible, the inspector responsive and usable for files *and* folders, and the storage analyzer cancellable with proportional results.

**Architecture:** MVVM + StateFlow. `AppViewModel` owns `InspectorState` / `ViewerState` / `AnalyzerUiState`; composables render them and call ViewModel methods. Async work runs in `viewModelScope` Jobs that are stored and cancelled on dismiss. All UI is Jetpack Compose + Material 3.

**Spec:** `docs/superpowers/specs/2026-12-11-phase4-viewer-inspector-analyzer-design.md` (approved; tag `#258B`). This plan implements findings F12+AC1, F13, F14, A1.

## Global Constraints

- **NO git commits** without an explicit user request (standing instruction). All changes stay uncommitted.
- **NO TDD steps** — there is no runnable test suite on this host (no emulator). Verification = `./gradlew assembleDebug --console=plain --no-daemon` → `BUILD SUCCESSFUL` + **zero `w:` lines**. Runtime behavior (gestures, async jobs, TalkBack) is NOT testable here; confirm by code review + build only, and say so honestly.
- **Native execution** (inline, one phase at a time). Shared files (`AppViewModel.kt`, `NavComponents.kt`, `MainActivity.kt`) preclude parallel subagents. Execute tasks continuously; do not pause between tasks.
- Build must stay clean: zero Kotlin warnings. No TODOs/stubs/placeholder UI.
- **Edit-tool quirk:** every body row must carry an explicit `+` prefix (a bare row is auto-prefixed with a warning).
- **Re-read each target file before editing** — all line tags go stale after any edit. Line numbers below are a starting map, not gospel.
- Use existing dependencies only. `detectTransformGestures` comes from `androidx.compose.foundation.gestures` (foundation is a dependency; the import must be **added** to `NavComponents.kt`). Do NOT re-add `androidx.window:*`, `material3-window-size-class`, or `navigation-compose`.
- **Benign build noise to IGNORE:** `ulimit: -n: invalid option`, `Could not query maximum file descriptor limit`, `Warning: SDK processing... SDK XML version 4`, single-use-daemon notices, `e: The daemon has terminated unexpectedly on startup attempt #1 with error code: 0`.
- **Scope discipline:** do NOT build recursive-search UI; do NOT add `FileDetails` (Created/Modified/onDisk) display fields — `state.details` stays fetched-but-undisplayed per the approved design; do NOT implement the Phase-5 bottom-sheet-on-narrow reflow (A1 is scrim + adaptive width only).

## Review Focus (edge cases each task must handle)

Runtime testing is unavailable on this host, so these are confirmed by code review + `assembleDebug`, not by executing them. Each is pinned to its owning task.

1. **Image pan bounds (F12, Task 1):** at any zoom, pan offsets must be clamped so the image cannot be dragged into empty space beyond its scaled edges.
2. **Drag-close threshold (F12, Task 1):** a small downward drag at `zoom == 1` must NOT close the viewer; a drag past ~25–30% of the viewer height must.
3. **Cancel-after-dismiss (F13/F14, Tasks 2/3/4):** dismissing the inspector or analyzer while a hash/scan Job is running must cancel it; the Job must never re-open the overlay after dismissal.
4. **Analyzer empty folder / maxSize == 0 (F14, Task 4):** proportion bars must not divide by zero; an empty result shows an empty state, not a crash or zero-width bars.
5. **Inspector adaptive width on a narrow cover screen (A1, Task 5):** the inspector must not overflow the screen or become unusably narrow; it caps at 320.dp on wide screens and shrinks on narrow ones.

## File Structure

| File | Role in this phase |
|---|---|
| `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt` | ViewerOverlay gestures (T1); EntryRow info-button gate (T3); AnalyzerSheet bars + cancel (T4) |
| `app/src/main/kotlin/com/example/filebrowser/domain/model/Models.kt` | `InspectorState.Loaded` fields (T2) |
| `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt` | `showInspector` async + cancel (T2/T3); `handleNavLocation` scope + analyzer Job cancel (T4) |
| `app/src/main/kotlin/com/example/filebrowser/ui/components/InspectorView.kt` | computing hint, `formatBytes`, folder fields, copy-hash (T2/T3); adaptive width (T5) |
| `app/src/main/kotlin/com/example/filebrowser/data/ops/FileOps.kt` | public `directorySize(uri)` (T3) |
| `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt` | inspector scrim (T5) |

Task order and dependencies: **T1 → T2 → T3 → T4 → T5.** T3 depends on T2 (shares the inspector Job). T5 depends on T2/T3 (InspectorView content settled first). T1 and T4 are otherwise independent.

---

## Task 1: F12+AC1 — Gesture-driven, accessible image viewer

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt` (`ViewerOverlay` Image branch, ~367–394)

**Interfaces:**
- Consumer: `AppViewModel.setViewerZoom(zoom: Float)` (exists, coerces 0.5f–5f), `AppViewModel.dismissViewer()` (exists).
- Add imports to `NavComponents.kt`: `androidx.compose.foundation.gestures.detectTransformGestures`, `androidx.compose.ui.geometry.Offset`, and `androidx.compose.ui.input.pointer.pointerInput` if not already resolvable (the compiler/IDE confirms the exact set).

**Steps:**
- [ ] Add the gesture imports listed above to `NavComponents.kt`.
- [ ] In the `ViewerState.Image` branch, add a remembered pan offset: `var pan by remember(state.uri) { mutableStateOf(Offset.Zero) }`.
- [ ] Apply it in the image's `graphicsLayer`: `graphicsLayer(scaleX = state.zoom, scaleY = state.zoom, translationX = pan.x, translationY = pan.y)`.
- [ ] Attach `Modifier.pointerInput(state.uri) { detectTransformGestures { centroid, panChange, zoomChange, _ -> ... } }` to the `AsyncImage` (or its wrapping Box). Inside the gesture:
  - New zoom = `(state.zoom * zoomChange).coerceIn(0.5f, 5f)` → call `appViewModel.setViewerZoom(newZoom)`.
  - Pan: compute the next offset from `pan + panChange`, then **clamp it** (Review Focus #1): the visible half-extent at this zoom is bounded by the laid-out image size; clamp `translationX`/`translationY` so the image cannot be dragged past its scaled edges (a simple bound of `±(scaledSize - viewportSize)/2` per axis is sufficient; derive the scaled size from the known viewport via `BoxWithConstraints` if needed, or clamp against a remembered image size). When `state.zoom <= 1f`, snap the clamped offset back toward `Offset.Zero`.
  - **Drag-to-close (Review Focus #2):** when `state.zoom == 1f` (or very near it) and the accumulated downward translation exceeds ~25–30% of the viewer height, call `appViewModel.dismissViewer()` and reset `pan` to `Offset.Zero`. Track the downward drag distance separately from the general pan so a small drag doesn't trigger close.
- [ ] AC1: set the image `contentDescription` to the file name derived from the URI: `state.uri.substringAfterLast('/')` (fall back to `"Image"` if blank).
- [ ] AC1: give the zoom-% cluster a semantic label — wrap the `%` `Text` (or the Row) with `semantics { contentDescription = "Zoom ${(state.zoom * 100).toInt()} percent" }` (or set `Modifier.semantics`), so TalkBack announces the zoom level. Keep the existing ± buttons and Close button unchanged.
- [ ] Build + confirm: `./gradlew assembleDebug --console=plain --no-daemon` → `BUILD SUCCESSFUL`, zero `w:` lines.

---

## Task 2: F13a — Responsive inspector (async checksums, no blocking)

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/domain/model/Models.kt` (`InspectorState.Loaded`, ~74–78)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt` (`showInspector` ~443–458, `dismissInspector` ~472, add an inspector Job field near `_inspector` ~96–97)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/InspectorView.kt` (Loaded branch ~74–94; add `formatBytes` import)

**Interfaces:**
- `InspectorState.Loaded` becomes: `Loaded(entry: FileEntry, details: FileDetails, hashes: Map<String, String>, hashesComputing: Boolean)`. `details` stays (fetched, undisplayed — approved scope). `hashesComputing` is `true` while checksums compute (files only).
- `AppViewModel`: add `private var inspectorJob: Job? = null` (import `kotlinx.coroutines.Job`). `dismissInspector()` cancels it (Review Focus #3).
- InspectorView: `import com.example.filebrowser.data.storage.formatBytes`.

**Steps:**
- [ ] In `Models.kt`, add `hashesComputing: Boolean` to `InspectorState.Loaded` (default `false` if convenient, else update all constructors).
- [ ] In `AppViewModel.kt`:
  - Add `private var inspectorJob: Job? = null`.
  - Rework `showInspector(entry)` to: set `InspectorState.Loading`, launch a `viewModelScope` Job on `Dispatchers.IO` that (a) fetches `details` via `browseProvider(entry.uri)?.details(entry.uri)` and (b) renders `Loaded(entry, details, emptyMap(), hashesComputing = !entry.isDirectory && entry.sizeBytes > 0)` **immediately** — do NOT block on hashing. Then, if the entry is a file with `sizeBytes > 0`, launch the checksum work as a nested cancellable step inside the same Job: compute MD5/SHA256 via `fileOps.computeHash`, then update `inspectorJob`'s result to `Loaded(..., hashes, hashesComputing = false)`. Store the Job in `inspectorJob`.
  - In `dismissInspector()`: `inspectorJob?.cancel(); inspectorJob = null` **before** setting `_inspector.value = InspectorState.Idle` (Review Focus #3 — the Job must not re-open the inspector).
- [ ] In `InspectorView.kt`:
  - Add `import com.example.filebrowser.data.storage.formatBytes`.
  - Loaded branch: change the Size row from `"${state.entry.sizeBytes} bytes"` to `formatBytes(state.entry.sizeBytes)`.
  - In the Checksums section: if `state.hashesComputing`, show a hint row (`Text("Computing checksums…", style = labelSmall, color = onSurfaceVariant)`) instead of (or above) the hash list; render the hash list once `state.hashes` is non-empty.
- [ ] Build + confirm: `./gradlew assembleDebug --console=plain --no-daemon` → `BUILD SUCCESSFUL`, zero `w:` lines.

---

## Task 3: F13b — Folder inspection + copy-hash

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/data/ops/FileOps.kt` (add public `directorySize(uri)`)
- Modify: `app/src/main/kotlin/com/example/filebrowser/domain/model/Models.kt` (`Loaded` folder fields)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt` (`showInspector` folder path)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/InspectorView.kt` (folder fields, per-hash copy)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt` (EntryRow info-button gate, ~294)

**Interfaces:**
- `FileOps.directorySize(uri: String): Long` — public, resolves the provider via `getProvider(uri)` and delegates to the existing private `directorySize(provider, uri)` (recursive sum). Keep the private overload for `folderSizes`.
- `InspectorState.Loaded` gains `folderItemCount: Int?` and `folderSizeBytes: Long?` (both `null` for files; populated for folders).
- InspectorView copy-hash: `LocalClipboardManager` (Compose) + `android.widget.Toast` confirmation. Imports: `androidx.compose.ui.platform.LocalClipboardManager`, `androidx.compose.ui.text.AnnotatedString`, `android.content.Context` via `LocalContext`.

**Steps:**
- [ ] In `FileOps.kt`, add `suspend fun directorySize(uri: String): Long = withContext(Dispatchers.IO) { directorySize(getProvider(uri), uri) }` (public wrapper over the private recursive one).
- [ ] In `Models.kt`, add `folderItemCount: Int? = null` and `folderSizeBytes: Long? = null` to `InspectorState.Loaded`.
- [ ] In `AppViewModel.kt`, extend the `showInspector` Job (from Task 2) so that when `entry.isDirectory`, it computes `folderItemCount` (via `browseProvider(entry.uri)?.list(entry.uri)?.size ?: 0`) and `folderSizeBytes` (via `fileOps.directorySize(entry.uri)`) inside the same cancellable Job, then emits `Loaded(entry, details, emptyMap(), hashesComputing = false, folderItemCount = ..., folderSizeBytes = ...)`. Keep the file branch (hashes) as-is.
- [ ] In `InspectorView.kt` Loaded branch:
  - When `state.entry.isDirectory`: render an **Item count** row (`formatBytes`-style: plain count, e.g. `state.folderItemCount?.toString() ?: "Computing…"`) and a **Size** row from `state.folderSizeBytes` (`formatBytes(...)` or `"Computing…"` when null). Do NOT render checksums for folders.
  - When `!state.entry.isDirectory`: keep Name/Path/Size(formatBytes)/MIME + checksums.
  - Add a per-checksum **"Copy hash"** action: each hash row gets a small `IconButton`/`TextButton` that copies the hash via `clipboard.setText(AnnotatedString(hash))` and shows a `Toast` ("Copied"). Use `LocalClipboardManager.current` and `LocalContext.current`.
- [ ] In `NavComponents.kt` EntryRow (~294): remove the `!entry.isDirectory` gate on the info `IconButton` so folders also get the info button (they call the same `onInfo = { appViewModel.showInspector(entry) }`).
- [ ] Build + confirm: `./gradlew assembleDebug --console=plain --no-daemon` → `BUILD SUCCESSFUL`, zero `w:` lines.

---

## Task 4: F14 — Analyzer: correct scope, cancellable, proportional

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt` (`handleNavLocation` ~191–197, `runAnalyzer` ~515–525, `dismissAnalyzer` ~527, add an analyzer Job field near `_analyzer` ~102–103)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt` (`AnalyzerSheet` computing ~520–522, rows ~532–546)

**Interfaces:**
- `AppViewModel`: add `private var analyzerJob: Job? = null`. `dismissAnalyzer()` cancels it (Review Focus #3).
- `AnalyzerSheet`: rows get a proportion bar; the computing state gets a Cancel button. A new callback `onCancel: () -> Unit` (or reuse `onDismiss`) is passed from `MainActivity`.

**Steps:**
- [ ] In `AppViewModel.kt`:
  - Change `handleNavLocation`'s Analyzer branch to call `runAnalyzer(pane, _panes.value[pane]?.currentUri ?: internalRoot)` (the active pane's current folder) instead of `runAnalyzer(pane, loc.uri)`. (`PaneUiState.currentUri: String?` exists.) The nav item's `uri` becomes vestigial — leave it in place, no model churn.
  - In `runAnalyzer`, store the scan Job in `analyzerJob` (`viewModelScope.launch(Dispatchers.IO) { ... }`).
  - In `dismissAnalyzer()`: `analyzerJob?.cancel(); analyzerJob = null` **before** `_analyzer.value = null` (Review Focus #3).
- [ ] In `NavComponents.kt` `AnalyzerSheet`:
  - Computing state (~520–522): replace the bare `CircularProgressIndicator` with a `Column` containing the spinner + a "Cancel" `Button`/`TextButton` that calls `onDismiss` (which cancels the Job via the ViewModel). Add an `onCancel` parameter if clearer, wired from `MainActivity`.
  - Rows (~532–546): compute `maxSize = state.rows.maxOfOrNull { it.sizeBytes } ?: 0L`. For each row, render a proportion bar: `LinearProgressIndicator(progress = { (row.sizeBytes / maxSize.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f) }, ...)` beneath or beside the name/size row. **Guard `maxSize == 0`** (Review Focus #4): when there are no rows or all sizes are 0, show an empty state ("No files found") instead of zero-width bars, and never divide by zero (`coerceAtLeast(1)`).
- [ ] In `MainActivity.kt` (~303–305): pass the analyzer's cancel/dismiss callback to `AnalyzerSheet` (wire `onCancel = { appViewModel.dismissAnalyzer() }` or reuse `onDismiss`).
- [ ] Build + confirm: `./gradlew assembleDebug --console=plain --no-daemon` → `BUILD SUCCESSFUL`, zero `w:` lines.

---

## Task 5: A1 — Inspector scrim + adaptive width

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt` (inspector placement ~291–297, inside the outer `Box(fillMaxSize().weight(1f))` at ~267)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/InspectorView.kt` (`Card` modifier ~23–32)

**Interfaces:**
- Scrim: a `Box(Modifier.fillMaxSize().background(scrimColor).clickable { appViewModel.dismissInspector() })` inserted as a sibling **after** the `BoxWithConstraints` (panes) and **before** the `InspectorView`, drawn only when `inspector !is InspectorState.Idle`. Scrim color: `MaterialTheme.colorScheme.scrim` (Material 3) or a translucent `Color.Black.copy(alpha = 0.5f)` if `scrim` is unavailable in the current palette.
- Adaptive width: replace the fixed `width(320.dp)` with `fillMaxWidth(0.92f).widthIn(max = 320.dp)` so the card shrinks on narrow screens and caps at 320.dp on wide screens (Review Focus #5). Settle the exact fraction against the cover-screen width; adjust if the card looks wrong.

**Steps:**
- [ ] In `MainActivity.kt`, inside the outer `Box` (~267), before the `if (inspector !is InspectorState.Idle)` block (~291), add a scrim `Box` (fillMaxSize, background scrim color, `clickable { appViewModel.dismissInspector() }`) shown only when the inspector is open. Keep the `InspectorView` call as-is (aligned `CenterEnd`).
- [ ] In `InspectorView.kt`, change the `Card` modifier from `.width(320.dp)` to `.fillMaxWidth(0.92f).widthIn(max = 320.dp)` (keep `.fillMaxHeight()` and `.padding(8.dp)`). Verify against the cover-screen width (Review Focus #5): on a narrow screen the card must fit without overflow; on a wide screen it caps at 320.dp.
- [ ] Build + confirm: `./gradlew assembleDebug --console=plain --no-daemon` → `BUILD SUCCESSFUL`, zero `w:` lines.

---

## Self-Review (completed before save)

- **Spec coverage:** F12+AC1 → Task 1; F13 → Tasks 2+3; F14 → Task 4; A1 → Task 5. All four Phase-4 findings covered; no finding left out.
- **Placeholder scan:** no TBD/TODO/"add validation"/"handle edge cases" placeholders; every step names a concrete file, signature, or value.
- **Type consistency:** `hashesComputing: Boolean`, `folderItemCount: Int?`, `folderSizeBytes: Long?`, `directorySize(uri: String): Long`, `inspectorJob`/`analyzerJob: Job?` are used consistently across Tasks 2/3/4. `formatBytes(Long)` matches the existing `FileEntry.kt` signature.
- **Review Focus:** all five edge cases are pinned to owning tasks (T1 pan/close, T2/T3/T4 cancel-after-dismiss, T4 division-by-zero, T5 narrow width).
- **Proportion:** five tasks, each a single coherent deliverable with its own build gate; F13 is split (responsive vs. folder/actions) because a reviewer could approve async-hashing while rejecting folder-inspect scope. Right-sized for native execution.