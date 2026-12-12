# Phase 3 — Reliability/Feedback Design

Date: 2026-12-11
Status: **Approved** — user: "go ahead — file counts, wrap toggle, keep search deferred"

## Scope
Fix three findings from `docs/ui-ux-review.md`:
- **FB4** — determinate progress + counts + dismiss + success snackbar; stop shoving errors into `OpProgress.status`.
- **F11** — text-viewer error state (kill infinite spinner); 256KB truncation indicator; honor `wrap`.
- **FB3** — retry buttons on pane/analyzer errors.

## User decisions
- FB4 progress counts: **file counts** ("3 of 10"), NOT real bytes → no `FileOps` surgery.
- F11 wrap: **wrap toggle** in the viewer header.
- Recursive/regex search: **stays deferred** (in-folder filter remains).

## Current state (verified by recon)
- `OpProgress(status, progress, bytesDone, bytesTotal)` — Models.kt:44.
- `FileOps` progress: copy/move/zip emit file-count fractions (0–1); extract/search emit `-1f` (indeterminate); analyze emits fraction + bytes-so-far.
- MainActivity:307–322 renders `opProgress` as a bottom `Surface`: `Text(status)` + **indeterminate** `LinearProgressIndicator` (ignores `progress`).
- `launchFileOp` (AppViewModel:292–306): catch → `_opProgress = OpProgress(e.message, 0f, 0L, 0L)` (error in status); success → `_opProgress = null`. No success message.
- `loadTextPreview(uri, maxBytes=262_144): String?` (AppViewModel:478) — reads ≤256KB, `runCatching.getOrNull()` → null on error; no truncation signal.
- `ViewerOverlay` Text branch (NavComponents:391–442): `text == null → CircularProgressIndicator` forever (error indistinguishable from loading); `wrap` ignored (lines always `maxLines=1` + Ellipsis); no truncation indicator.
- PaneView error branch (NavComponents:193–200): `Text(error)` — no retry.
- `AnalyzerSheet` error (NavComponents:477): `Text(error)` — no retry. `runAnalyzer(pane, uri)` — `pane` param unused in body.

## Design

### FB4 — progress feedback
1. **MainActivity opProgress overlay**:
   - Determinate bar: `if (progress.progress >= 0f) LinearProgressIndicator(progress = { progress.progress }) else LinearProgressIndicator()`.
   - Count text: when `progress.bytesTotal > 0`, show `"(${bytesDone}/${bytesTotal})"` next to status (file counts for copy/move/zip).
   - ✕ dismiss `IconButton` → `appViewModel.dismissOpProgress()`.
2. **AppViewModel**:
   - `launchFileOp` catch → `_opProgress.value = null; _message.value = e.localizedMessage ?: "Operation failed"`.
   - Add `fun dismissOpProgress() { _opProgress.value = null }`.
   - Success snackbars inside each op block after `collect`: copy → "Copied N items"; move → "Moved N items"; zip → "Archive created"; extract → "Extraction complete". (rename/delete/create already set messages — verify.)

### F11 — text viewer
1. **Models.kt**: add `data class TextPreview(val text: String, val truncated: Boolean)`.
2. **AppViewModel.loadTextPreview** → returns `TextPreview?`. Read `maxBytes + 1`; `truncated = read > maxBytes`; text = first `maxBytes` (or `read` if fewer). Null on error / null stream.
3. **ViewerOverlay Text branch**:
   - Load state: `preview: TextPreview?`, `errored: Boolean`, `retryTick: Int`; `LaunchedEffect(state.uri, retryTick)` loads; null → `errored = true`.
   - `errored` → error message + **Retry** (retryTick++) + Close.
   - `preview == null && !errored` → spinner (loading).
   - else → text; if `preview.truncated` → "Truncated at 256 KB" banner.
   - Wrap: header IconButton toggles `appViewModel.toggleViewerWrap()`; render each line with `maxLines = if (wrap) Int.MAX_VALUE else 1` (wrap on → lines wrap; off → ellipsis).
4. **AppViewModel**: add `fun toggleViewerWrap()` (flip `ViewerState.Text.wrap`).

### FB3 — retry
1. **PaneView error branch**: add "Retry" Button → `appViewModel.retryPane(paneId)`.
2. **AppViewModel**: add `fun retryPane(pane: PaneId)` → re-run `fetchEntries(pane, currentUri)`.
3. **AnalyzerSheet**: add `onRetry: () -> Unit` param + "Retry" Button in the error branch.
4. **MainActivity**: wire `onRetry = { appViewModel.runAnalyzer(activePane, state.dirUri) }`.

## Out of scope
- Real byte-level progress (`FileOps` surgery) — deferred per user.
- Recursive/regex search — deferred per user.
- Inspector error retry (Phase 4 territory).

## Verification
`./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, **zero Kotlin warnings**. Runtime behavior confirmed on the user's device (no emulator on this host).