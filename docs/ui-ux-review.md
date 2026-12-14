# UI/UX Review — "File Commander" (Android file manager, Compose source audit)

- **Date:** 2026-12-10
- **Method:** source-based design audit (no device/emulator on the review host); review-only — no code was modified
- **Scope:** `MainActivity.kt`, `ui/components/NavComponents.kt`, `ui/components/InspectorView.kt`, `ui/AppViewModel.kt`, `ui/theme/ThemeFileBrowser.kt`, plus `data/ops/FileOps.kt`, `data/storage/*`, `domain/model/Models.kt` as cited
- **Status:** Trimmed to open items (2026-12-13). All Critical/Important findings (F2 trash, F13 inspector, F15 search/share/persistence, V2 thumbnails) and most minors are closed — full record in git history; only polish-only minors remain below. Passes: phases 1–7 (`69f960b`), theme/localization (`eb4baf2`), adaptive nav + pane mode (`b691f2b`), trash/search/share/persistence (2026-12-13).
- **Severity key:** Critical / Important / Minor. Finding IDs (F#, E#, A#, AC#, N#, FB#, V#) are stable references for follow-up work (e.g. "fix F2").

---

## 1. Functionality

### Minor
- Extract supports only `.zip` (`FileEntry.isZip`) — **still open**: tar/gz/7z/rar need external libraries; the misleading `ARCHIVE_EXTENSIONS` list was removed, and Extract is disabled unless exactly one zip is selected.
- `PaneView` early-returns if pane state is missing (`NavComponents.kt:75`) — fine defensively, but a blank pane would be a silent failure mode.

## 2. Ergonomics / Touch

### Minor
- Row density is fixed; no compact/comfortable toggle — **open (polish, skipped)**.
- On the unfolded screen, dual panes spread interactions across a very wide surface; nothing anchors primary actions — **open (polish, skipped)**.

## 5. Navigation & Information Architecture

### Minor
- No dedicated settings screen; theme toggle and Trash now have top-bar entry points — **remaining gap (polish, skipped)**.

## 6. Feedback & State Visibility

### Minor
- Loading states are plain spinners; no skeletons or per-item shimmer — **open (polish, skipped)**.

## 7. Visual Design & Consistency

### Minor
- Spacing rhythm is inconsistent: 2dp vertical padding in top bar/toolbar vs 8/16dp elsewhere — **open (polish, skipped)**.