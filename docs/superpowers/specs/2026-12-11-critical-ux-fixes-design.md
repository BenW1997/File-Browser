# Critical UI/UX Fixes — Design

**Date:** 2026-12-11
**Status:** Draft — pending approval
**Source:** `docs/ui-ux-review.md` (39 findings). This design covers only the 11 **Critical** findings (F1–F9, N1, FB1; F5/E1 share a fix).

## Intent / why

The app ships with several critical broken behaviors: a "limited mode" that lands users in an unexplained empty browser, deletes that are unrecoverable with silent failures, folder copy/move/zip that silently drop directory contents, a selection toolbar that cannot fit the narrowest pane, a navigation rail with fictional destinations that never shows selection, extract/rename that act on the wrong item or swallow errors, cross-pane operations that target invisible folders, operations that cancel one another mid-write (partial files), raw-URI path display, and no empty-folder feedback. Fix all Critical findings so the app is honest and functional.

## Scope decisions (user, 2026-12-11)

Three findings had a scope choice; the user decided:

- **F1 limited mode → implement** real limited mode (SAF folder picker + scheme-routed browsing). *Not* "require full access."
- **F2 delete → keep hard-delete, make it honest.** No recoverable trash; `TrashRepository` stays a stub and unused. Surface errors + enumerate the confirm dialog.
- **F6 rail → honest + working.** Wire the `activeNav` highlight + honest destinations. *No* real bookmark/recents features.

Everything else (F3, F4, F5/E1, F7, F8, F9, N1, FB1) has a clear-cut fix from the review; no decision needed.

## Goals

- Eliminate the broken limited-mode empty browser: a working folder-picker mode.
- Make deletes honest: errors surfaced, items enumerated in the dialog (hard-delete retained).
- Recursive copy/move/zip for directories.
- Selection toolbar fits the narrowest pane (~259 dp) with every action reachable.
- Rail shows the current location; destinations are honest.
- Extract/rename give feedback, don't act on the wrong item, surface collisions.
- Cross-pane copy/move only when the destination pane is actually visible.
- No operation cancels another mid-write (no partial files).
- Path display shows the folder name; empty folders show a message.

## Non-goals / anti-goals

- **No** recoverable trash / restore (F2 honest). `TrashRepository` untouched.
- **No** real bookmarks/recents (F6 honest).
- **No** MediaStore-collection browsing in limited mode — folder picker only. (Auto media collections are a possible follow-up; the gate copy will be corrected to not promise them.)
- **No** Important/Minor findings (28 items) — Critical pass only.
- **No** git commits (standing instruction).
- **No** new `androidx.window:*`, `material3-window-size-class`, or `navigation-compose` dependencies.

## Constraints

- Kotlin + Jetpack Compose + Material 3 + MVVM (`StateFlow`); target Galaxy Z Fold (cover ≈ 400–600 dp, dual ≈ 600+ dp).
- Build stays clean: `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero Kotlin warnings.
- Verification = clean `assembleDebug`. No emulator/device on this host; runtime verification happens on the user's physical device.
- The fixes share `AppViewModel.kt`, `NavComponents.kt`, `MainActivity.kt`, `FileOps.kt` → execute **inline** (no parallel subagents on the same files).

## Approaches considered (the three scope choices)

| Finding | Option A | Option B | Chosen | Why |
|---|---|---|---|---|
| F1 limited mode | Require all-files access; honest "needs permission" screen when declined (small) | Implement real limited mode via SAF folder picker (moderate) | **B** | User wants the degraded-but-working experience; `SafProvider` is already complete, so it's mostly UI + routing. |
| F2 delete | Build recoverable trash: move-to-`.trash`, build out `TrashRepository` (move/restore/empty), Trash screen (medium) | Keep hard-delete, surface errors + enumerate dialog (small) | **B** | User chose the small honest fix; the trash build-out is out of scope. |
| F6 rail | Honest + working: wire `activeNav`, relabel/replace fake destinations (small) | Build real bookmarks & recents: star-toggle + history (moderate) | **A** | User chose honest-minimal; real bookmark/recents is feature work beyond a critical pass. |

## Decided how (per fix)

**F1 — limited mode (implement).**
- Route *browsing* by URI scheme the way `FileOps` already routes operations: `AppViewModel` holds both `LocalProvider` and `SafProvider`; add a scheme-routed `browseProvider(uri)` (`file://`→Local, `content://`→Saf) and use it in `fetchEntries` / `showInspector` / `loadTextPreview` instead of the single hardcoded `storageProvider`.
- Folder picker: `rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree)`; on result, `takePersistableUriPermission`; seed pane roots / a "Folders" destination with the picked tree URIs; persist them via `SavedStateHandle` so they survive restarts.
- `PermissionGate`'s "Continue in limited mode" launches the picker (instead of `setPermissions(true)`, which today lies). Limited mode shows a "pick a folder" prompt until a tree is chosen. Correct the gate copy/strings to reflect picked folders (no collections promise).
- Full-access mode is unchanged (`file://` + `LocalProvider`).

**F2 — honest delete.**
- `executeDelete` (AppViewModel:255) collects `StorageResult.Err` messages and surfaces them via the shared message flow; hard-delete retained.
- Confirm dialog (MainActivity:158–172): enumerate the count and names of what will be deleted (pass the selected entries, not just URIs).

**F3 — open fallback.**
- `openViewer` (AppViewModel:306): add an `else` branch → resolve an `ACTION_VIEW` intent for the entry's mime/uri. Launch when a resolver exists (`content://` directly with `FLAG_GRANT_READ_URI_PERMISSION`; `file://` via the declared `FileProvider`, path coverage to be confirmed in `xml/file_provider`). Otherwise surface "No app can open this file" via the message flow.

**F4 — recursive copy/move/zip.**
- `FileOps.copyOrMove` (FileOps:38): recurse into directories using `provider.list` + `isDirectory`, create destination subfolders, copy each file; move = copy tree then delete the source tree. Progress counts files, not just top-level items.
- `FileOps.zip` (FileOps:76): walk directories and add each file with a relative-path entry name (today a directory becomes a single empty entry).

**F5/E1 — selection toolbar fit.**
- Redesign `SelectionToolbar` (NavComponents:197–225) to fit ~259 dp: keep the count + the most-used actions visible and move the rest into an overflow (`DropdownMenu`), or anchor a full-width bar. Every action stays reachable; the exact layout is decided in the plan.

**F6/N2 — honest rail.**
- Wire `activeNav`: `AppViewModel` holds an `activeNav` state set when a nav item is tapped; `AppNavigationRail` highlights `item == activeNav` (today `MainActivity:106` passes `null` always).
- Honest destinations: relabel "Bookmark"→"Downloads", "Recent"→"Photos"; drop the duplicate "Archive" (same root as "Storage"). Storage + Analyzer stay — 4 honest items.

**F7 — extract/rename feedback.**
- Extract: enabled only when exactly one selected entry is a zip; otherwise disabled (today it silently does nothing).
- Rename: enabled only when exactly one entry is selected; otherwise disabled/hidden (today it renames the first entry even with many selected).
- `executeRename` (AppViewModel:234): check `batchRename`'s `StorageResult.Err` (today swallowed) and surface it via the message flow.

**F8 — cross-pane destination.**
- Thread `isDualPane` (`maxWidth >= 600.dp`) into `PaneView`/`SelectionToolbar`; `canCrossPane = isDualPane && the other pane has a current folder`. Disable cross-pane copy/move in single-pane (cover screen), where the destination is invisible.

**F9 — operation concurrency.**
- `launchFileOp` (AppViewModel:174): if a same-tag job is already active, do **not** cancel it (that mid-stream cancel is what produces partial files); surface "an operation is already running" via the message flow and skip the new one.

**N1 — path display.**
- `PaneView` header (NavComponents:93–99): show the current folder name (from the stack node / trailing path segment) instead of the raw URI, which today is ellipsis-cut so the folder name is lost. Optional tap to reveal the full path.

**FB1 — empty-folder state.**
- `PaneView` `LazyColumn` (NavComponents:139–152): when entries are empty and not loading and there's no error, show "This folder is empty."

## Shared feedback mechanism

Add a one-shot `_message: StateFlow<String?>` to `AppViewModel` and a `SnackbarHost` in `MainContent`. Used by F2 (delete errors), F3 (no app can open), F7 (rename collision), and F9 (operation already running). One mechanism, several fixes.

## What's left to the builder

- Exact selection-toolbar layout (overflow vs. bottom bar) and the `activeNav` tracking detail.
- F1 picker UI placement and how picked roots integrate with the panes/rail.
- Confirm `xml/file_provider` path coverage for F3's `file://` → external-app handoff.
- An implementation plan (via the writing-plans skill) sequencing the shared-file edits.