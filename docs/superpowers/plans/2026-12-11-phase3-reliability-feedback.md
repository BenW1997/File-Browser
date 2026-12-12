# Phase 3 — Reliability/Feedback Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Execution is **native/inline** (shared files preclude parallel subagents). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fix FB4 (determinate progress + counts + dismiss + success snackbar), F11 (text-viewer error state, truncation banner, wrap toggle), FB3 (retry on pane/analyzer errors).

**Architecture:** MVVM + StateFlow. Compose UI collects VM state; file ops stream `OpProgress` into a bottom card. Changes span `Models.kt`, `AppViewModel.kt`, `NavComponents.kt`, `MainActivity.kt`, edited sequentially (shared files → inline, one task at a time).

**Tech Stack:** Kotlin, Jetpack Compose, Material 3, StateFlow, coroutines/Flow, Coil (`AsyncImage`).

**Spec:** `docs/superpowers/specs/2026-12-11-phase3-reliability-feedback-design.md`

## Global Constraints

- Build stays clean: `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, **zero Kotlin warnings** (`w:` lines). This is the only verification gate.
- **Do NOT commit to git** (standing user instruction). Changes stay untracked/unstaged.
- **No runnable unit-test suite on this host** → no test steps; runtime behavior is confirmed on the user's device.
- Existing dependencies only. `androidx.documentfile.provider.DocumentFile` (not platform). Do NOT re-add `androidx.window:*`, `material3-window-size-class`, or `navigation-compose`.
- Follow existing patterns: `launchFileOp`, `_message` snackbar, `updatePane`, Material 3 components.
- Known pitfalls: deprecated `Icons.Filled.Sort`/`InsertDriveFile` → use `Icons.AutoMirrored.Filled.*`; `kotlin.comparators.compareBy` does not resolve → `object : Comparator<T>`; `TopAppBar`/`DropdownMenu`/`HorizontalDivider` need `@OptIn(ExperimentalMaterial3Api::class)`.

## Review Focus (runtime risks `assembleDebug` will NOT catch)

- Determinate bar: `progress.progress` is 0–1 for copy/move/zip/analyze; `-1f` (extract/search) must render **indeterminate**, never a negative/NaN bar.
- Count text: guard `bytesTotal > 0` (analyze emits `bytesTotal=-1`; hash emits `0/0`) — otherwise "0/0" or negative leaks into the UI.
- Truncation off-by-one: read `maxBytes+1`; `truncated = read > maxBytes`; text = first `maxBytes` bytes. Wrong boundary → missing tail or false banner.
- Wrap rendering: `wrap=true` → lines wrap (no `maxLines`); `wrap=false` → `maxLines=1` + `Ellipsis`. Toggle must survive recomposition (state in VM, not local).
- Retry correctness: `retryPane` re-fetches `currentUri`; analyzer retry re-runs on the same `dirUri` (not the active pane's current folder).
- Error routing: `launchFileOp` catch must clear `_opProgress` (no stale card) AND set `_message`; errors must no longer appear in `OpProgress.status`.
- Dismiss: `dismissOpProgress()` hides the card but the op keeps running (intended); a later success still fires its snackbar.

---

### Task 1: FB4 — progress feedback

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt` (`launchFileOp` ~292–306; `copySelected`/`moveSelected`/`zipSelected`/`extractZip` ~313–347)
- Modify: `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt` (opProgress overlay ~307–322)

**Interfaces:**
- Consumes: existing `OpProgress`, `_opProgress`, `_message`, `fileOps.*` flows.
- Produces: `AppViewModel.dismissOpProgress()`; success `_message` strings for copy/move/zip/extract.

- [ ] **Step 1: Route errors to the snackbar.** In `launchFileOp`'s `catch`, replace `_opProgress.value = OpProgress(e.localizedMessage ?: "Operation failed", 0f, 0L, 0L)` with `_opProgress.value = null` + `_message.value = e.localizedMessage ?: "Operation failed"`. Keep `return@launch`.
- [ ] **Step 2: Add dismiss.** `fun dismissOpProgress() { _opProgress.value = null }` near `_opProgress` declaration.
- [ ] **Step 3: Success snackbars.** After `collect { _opProgress.value = it }` in each op block, set `_message.value`: copy → `"Copied ${selected.size} items"`; move → `"Moved ${selected.size} items"`; zip → `"Archive created"`; extract → `"Extraction complete"`. (rename/delete/create already set messages — do not duplicate.)
- [ ] **Step 4: Determinate bar + counts + dismiss in overlay.** In MainActivity's `opProgress?.let { progress -> … }`:
  - Bar: `if (progress.progress >= 0f) LinearProgressIndicator(progress = { progress.progress }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())`.
  - Counts: when `progress.bytesTotal > 0`, render `"(${progress.bytesDone}/${progress.bytesTotal})"` beside `progress.status` (file counts for copy/move/zip).
  - Dismiss: an `IconButton(Icons.Default.Close, "Dismiss")` → `appViewModel.dismissOpProgress()` in the card header row.
- [ ] **Step 5: Verify.** `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero `w:` lines.

---

### Task 2: F11 — text viewer

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/domain/model/Models.kt` (add `TextPreview`)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt` (`loadTextPreview` ~478; add `toggleViewerWrap`)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt` (`ViewerOverlay` Text branch ~391–442)

**Interfaces:**
- Produces: `data class TextPreview(val text: String, val truncated: Boolean)`; `AppViewModel.toggleViewerWrap()`; `loadTextPreview(uri: String, maxBytes: Int = 262_144): TextPreview?`.

- [ ] **Step 1: Model.** In Models.kt add `data class TextPreview(val text: String, val truncated: Boolean)`.
- [ ] **Step 2: `loadTextPreview` → `TextPreview?`.** Read into `ByteArray(maxBytes + 1)`; `truncated = read > maxBytes`; text = `String(buffer, 0, min(read, maxBytes), UTF_8)`. Return `null` on error or null stream (keep `runCatching { … }.getOrNull()`).
- [ ] **Step 3: Wrap toggle.** `fun toggleViewerWrap() { val c = _viewer.value; if (c is ViewerState.Text) _viewer.value = c.copy(wrap = !c.wrap) }`.
- [ ] **Step 4: ViewerOverlay Text branch.** Replace the `text`/spinner logic with load state:
  - `var preview by remember(state.uri) { mutableStateOf<TextPreview?>(null) }`, `var errored by remember(state.uri) { mutableStateOf(false) }`, `var retryTick by remember(state.uri) { mutableStateOf(0) }`.
  - `LaunchedEffect(state.uri, retryTick) { preview = null; errored = false; val p = appViewModel.loadTextPreview(state.uri); if (p == null) errored = true else preview = p }`.
  - Render: `errored` → centered error `Text` + **Retry** `Button` (`retryTick++`) + Close; `preview == null` → `CircularProgressIndicator`; else → header (uri + wrap-toggle `IconButton` → `toggleViewerWrap()` + Close), optional `"Truncated at 256 KB"` banner when `preview.truncated`, then `LazyColumn` of lines with `maxLines = if (state.wrap) Int.MAX_VALUE else 1` (wrap on → wraps; off → `Ellipsis`).
- [ ] **Step 5: Verify.** `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero `w:` lines.

---

### Task 3: FB3 — retry

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt` (add `retryPane`)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt` (PaneView error branch ~193–200; `AnalyzerSheet` ~448–496)
- Modify: `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt` (`AnalyzerSheet` wiring ~303–305)

**Interfaces:**
- Consumes: `fetchEntries(pane, uri)`; `runAnalyzer(pane, uri)`; `AnalyzerUiState.dirUri`.
- Produces: `AppViewModel.retryPane(pane: PaneId)`; `AnalyzerSheet(state, onDismiss, onRetry, modifier)`.

- [ ] **Step 1: `retryPane`.** `fun retryPane(pane: PaneId) { val uri = _panes.value[pane]?.currentUri ?: return; fetchEntries(pane, uri) }`.
- [ ] **Step 2: PaneView Retry.** In the `error != null` branch, add a "Retry" `Button` → `appViewModel.retryPane(paneId)` beside the error `Text`.
- [ ] **Step 3: AnalyzerSheet onRetry.** Add param `onRetry: () -> Unit`; in the `error != null` branch add a "Retry" `Button` → `onRetry()`.
- [ ] **Step 4: Wire in MainActivity.** `AnalyzerSheet(state, onDismiss = { appViewModel.dismissAnalyzer() }, onRetry = { appViewModel.runAnalyzer(activePane, state.dirUri) })`.
- [ ] **Step 5: Verify.** `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero `w:` lines.

---

## Execution notes

- Native/inline, tasks in order (1 → 2 → 3). Re-read each file before editing (edit tags change after every edit).
- Verify with `assembleDebug` after each task (incremental builds are cheap); at minimum after Task 3.
- No commits. No new dependencies. No TODO/stub/placeholder UI.