# Critical UI/UX Fixes — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task (native/inline execution — the fixes share `AppViewModel.kt`, `NavComponents.kt`, `MainActivity.kt`, so tasks run sequentially in one session, not fanned out to parallel subagents). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fix all 11 Critical findings from `docs/ui-ux-review.md` so the app is honest and functional.

**Architecture:** MVVM over `StateFlow`. Browsing/ops route through `StorageProvider`s resolved by URI scheme (`file://`→`LocalProvider`, `content://`→`SafProvider`). Limited mode = SAF folder picker feeding `SafProvider`; full mode unchanged. A one-shot `_message` flow + `SnackbarHost` surfaces operation feedback.

**Tech Stack:** Kotlin 2.0.21, Jetpack Compose (BOM 2024.02.00), Material 3, `androidx.documentfile`, coroutines. Gradle 8.5 / AGP 8.2.2, JDK 17.

**Spec:** `docs/superpowers/specs/2026-12-11-critical-ux-fixes-design.md`

## Global Constraints

- Build clean: `./gradlew assembleDebug --console=plain --no-daemon` → **BUILD SUCCESSFUL, zero Kotlin warnings**. This is the verification for every task (no unit-test source set exists; runtime behavior is confirmed on the user's physical device).
- Do NOT add `androidx.window:*`, `material3-window-size-class`, or `navigation-compose`.
- Do NOT commit to git (standing instruction). New/modified files stay untracked unless the user asks.
- Keep MVVM (`StateFlow`); IO on `Dispatchers.IO` with progress + cancellation.
- Line numbers below are from the current tree and shift as edits land — re-read before editing, anchor on symbols not line numbers.
- Benign build noise to ignore: `ulimit: -n: invalid option`, `Could not query maximum file descriptor limit`, `Warning: SDK processing... SDK XML version 4`.

## Review Focus

Runtime failure modes the build cannot catch — confirm each on the device after implementation:

1. **F4 recursion** — copy/move/zip a *nested* directory and an *empty* directory; expect full contents copied, move removes the source tree, zip contains relative paths, progress advances per file.
2. **F1 SAF persistence** — pick a folder, kill the app, relaunch in limited mode; expect the picked folder still listed and browsable (persistable URI permission + `SavedStateHandle`).
3. **F1 nested browsing** — navigate deep into a picked tree and back; expect `SafProvider.list` to resolve child folder URIs (children query) and `goBack` to work.
4. **F2 delete** — delete a permission-denied subtree and a multi-item selection; expect a surfaced error (not silence) and the dialog to list what will be deleted.
5. **F9 rapid ops** — double-tap Copy/Delete; expect the second op rejected with "already running", never a cancelled mid-write partial file.
6. **F5 toolbar** — select items on the narrowest cover screen (~259 dp pane); expect every action reachable (overflow) with no clipped buttons.

---

## File Structure

| File | Responsibility in this pass |
|---|---|
| `ui/AppViewModel.kt` | Provider routing by scheme; limited-mode state (`limitedMode`, `pickedRoots`); `_message` feedback; op-concurrency guard; delete/rename error surfacing; honest `navItems` + `activeNav`. |
| `data/ops/FileOps.kt` | Recursive copy/move/zip. |
| `ui/components/NavComponents.kt` | `SelectionToolbar` (fit + overflow + gating); `PaneView` (folder-name path, empty state, cross-pane gate, add-folder, open-with routing); `AppNavigationRail` (new `NavLocation` icons); `PermissionGate` (limited-mode copy). |
| `MainActivity.kt` | `SnackbarHost`; `OpenDocumentTree` launcher + persistable permission; external-open (`ACTION_VIEW`/`FileProvider`); delete dialog enumeration; `isDualPane`/`activeNav` threading. |
| `domain/model/Models.kt` | `NavLocation` reduced to honest variants (`Storage`/`Folder`/`Analyzer`). |
| `res/values/strings.xml` | Permission-gate copy (no collections promise). |

---

### Task 1: Provider routing + limited-mode state (VM core) — F1 (part)

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt`

**Interfaces:**
- Consumes: existing `LocalProvider`, `SafProvider`, `StorageProvider`, `PaneUiState`, `PaneNode`.
- Produces:
  - `private fun browseProvider(uri: String): StorageProvider?` — `file://`→`local`, `content://`→`saf`, else `null`.
  - `val limitedMode: StateFlow<Boolean>`, `val pickedRoots: StateFlow<List<PaneNode>>`
  - `fun enterLimitedMode()`, `fun addPickedRoot(uri: String, name: String)`

- [ ] **Step 1:** Change the constructor from `storageProvider: StorageProvider` to `local: LocalProvider, saf: SafProvider`. Update the companion `factory` to pass `local` and `saf` (keep `FileOps(mapOf("local" to local, "saf" to saf))`).
- [ ] **Step 2:** Add `browseProvider(uri)` scheme-routed (mirror `FileOps.getProvider`). Replace every `storageProvider.` call site (`fetchEntries`, `showInspector`, `loadTextPreview`, `executeDelete`) with `browseProvider(uri)`; where the result is nullable, fall back to an error state / no-op (a `null` provider means an unaddressable URI).
- [ ] **Step 3:** Add `_limitedMode`/`_pickedRoots` flows. `enterLimitedMode()` sets `_limitedMode.value = true` and resets both panes to a no-root state (`currentUri = null`, empty stack) so `PaneView` can show a pick-a-folder prompt instead of the broken `file://` root. `addPickedRoot(uri, name)` appends a `PaneNode` to `_pickedRoots` and persists the list via `savedStateHandle["pickedRoots"]`; `restoreState()` reads it back.
- [ ] **Step 4: Verify** — `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero warnings. Full-access behavior is unchanged (all URIs are `file://` → `LocalProvider`).

---

### Task 2: Feedback mechanism + op concurrency + delete/rename feedback (VM) — F9, F2 (VM), F7 (VM)

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt`
- Modify: `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt`

**Interfaces:**
- Produces: `val message: StateFlow<String?>`, `fun consumeMessage()`; guarded `launchFileOp`.

- [ ] **Step 1:** Add `_message: MutableStateFlow<String?>` + `message` + `consumeMessage()` (sets it back to `null`). This is the one-shot feedback channel for F2/F7/F9.
- [ ] **Step 2 (F9):** In `launchFileOp(tag, block)`, replace `activeJobs[tag]?.cancel()` with a guard: if `activeJobs[tag]?.isActive == true`, set `_message.value = "An operation is already running"` and return without cancelling or launching. Keep `activeJobs[tag] = viewModelScope.launch { … }` and clear the entry on completion. This removes the mid-stream cancel that produces partial files.
- [ ] **Step 3 (F2, VM):** In `executeDelete`, collect each `browseProvider(uri)?.delete(uri)` result; gather `StorageResult.Err` messages; if any, `_message.value = "Deleted with errors: <messages>"` (else leave silent). Hard-delete retained.
- [ ] **Step 4 (F7, VM):** In `executeRename`, check `fileOps.batchRename(...)`'s result; if `StorageResult.Err`, `_message.value = err.message` (today the `Err` is swallowed because `launchFileOp` only catches thrown exceptions).
- [ ] **Step 5 (MainActivity):** Wrap `MainContent`'s root `Box` in a `SnackbarHostState` + `SnackbarHost`; `LaunchedEffect(message)` shows it and calls `consumeMessage()`. Collect `message` via `collectAsState()`.
- [ ] **Step 6: Verify** — `assembleDebug` clean. Device: double-tap an op → "already running" snackbar, no partial file; rename onto an existing name → collision snackbar.

---

### Task 3: Recursive copy/move/zip — F4

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/data/ops/FileOps.kt`

**Interfaces:**
- Consumes: `StorageProvider.list`, `isDirectory`, `createDirectory`, `openInput`, `openOutput`, `delete`; existing `join`, `getProvider`.
- Produces: unchanged public signatures (`copyOrMove`, `zip`) — behavior becomes recursive.

- [ ] **Step 1 (copy/move):** In `copyOrMove`, replace the per-entry stream copy with a recursive transfer. For a directory entry: create the matching dest subfolder (`destProvider.createDirectory`), then recurse into `provider.list(entry.uri)` copying each child into the dest subfolder. For a file: current stream copy. For `move`: after copying a tree, delete the source tree (`provider.delete(entry.uri)` recurses via the provider). Count progress per file (not per top-level entry). Keep the `OpProgress` emissions.
- [ ] **Step 2 (zip):** In `zip`, walk directories: for each file under an entry, `putNextEntry(ZipEntry("<relative/path>"))` and stream it. Top-level files keep their bare name. Progress counts files.
- [ ] **Step 3: Verify** — `assembleDebug` clean. Device (Review Focus #1): copy/move/zip a nested + empty directory; confirm contents, source removal on move, and zip layout.

---

### Task 4: Honest navigation rail — F6

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/domain/model/Models.kt`
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt`
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt`
- Modify: `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt`

**Interfaces:**
- Produces: `NavLocation` = `Storage(name, uri)` | `Folder(name, uri)` | `Analyzer(name, uri)`; `val navItems: StateFlow<List<NavLocation>>`; `val activeNav: StateFlow<NavLocation?>`.

- [ ] **Step 1 (Models):** Reduce `NavLocation` to `Storage`, `Folder`, `Analyzer` (drop `Bookmark`, `Recent`, `Archive`).
- [ ] **Step 2 (VM):** Replace the static `navItems` list with a `StateFlow<List<NavLocation>>` derived from mode + `pickedRoots`: full mode → `Storage("Internal", internalRoot)`, `Folder("Downloads", "$internalRoot/Download")`, `Folder("Photos", "$internalRoot/DCIM")`, `Analyzer("Analyzer", internalRoot)`; limited mode → `pickedRoots.map { Folder(it.name, it.uri) }` + `Analyzer`. Add `_activeNav: MutableStateFlow<NavLocation?>`, set in `handleNavLocation` to the tapped location. Update `handleNavLocation`'s `when` for the new variants (`Analyzer` → `runAnalyzer`, else → `navigateTo`).
- [ ] **Step 3 (NavComponents):** In `AppNavigationRail`, update the icon `when` to the three variants (`Storage`→`Icons.Default.Storage`, `Folder`→`Icons.Default.Folder`, `Analyzer`→`Icons.Default.Info`). Selection stays `item == activeNav`.
- [ ] **Step 4 (MainActivity):** Pass `activeNav = appViewModel.activeNav.collectAsState().value` (instead of `null`) and `navItems` from the StateFlow.
- [ ] **Step 5: Verify** — `assembleDebug` clean. Device: tapping a rail item highlights it; no duplicate "Archives" destination; limited mode lists picked folders.

---

### Task 5: Pane header, selection toolbar, cross-pane gate, empty state, delete dialog — F5/E1, F8, N1, FB1, F7 (UI), F2 (dialog)

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt`
- Modify: `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt`

**Interfaces:**
- Produces: `PaneView(..., isDualPane: Boolean)`; `SelectionToolbar(count, canCrossPane, canExtract, canRename, …)`; `confirmDelete(entries: List<FileEntry>)`.

- [ ] **Step 1 (N1 path):** In `PaneView`'s header, replace `state.currentUri ?: "Root"` with the current folder name — `state.stack.getOrNull(state.index)?.name` (fall back to the trailing path segment of `currentUri`). Keep `maxLines = 1` + ellipsis.
- [ ] **Step 2 (FB1 empty):** Add an empty-state branch in the `when`: when `state.entries.isEmpty() && !state.isLoading && error == null`, render a centered "This folder is empty" message instead of an empty `LazyColumn`.
- [ ] **Step 3 (F8 cross-pane):** Add `isDualPane: Boolean` to `PaneView`; set `canCrossPane = isDualPane && otherUri != null` and gate `onCopy`/`onMove` on it. `MainContent` passes `isDualPane` to both `PaneView` calls.
- [ ] **Step 4 (F7 gating):** Add `canExtract` and `canRename` to `SelectionToolbar`; wire `canExtract = selected entries that are zips == 1`, `canRename = count == 1`; set `enabled` on those buttons. Replace the `onExtract`/`onRename` bodies to use the single eligible entry.
- [ ] **Step 5 (F5/E1 toolbar fit):** Redesign `SelectionToolbar` to fit ~259 dp: keep `count` text + a visible **Delete** button + a **More** overflow (`DropdownMenu`) containing Copy / Move / Zip / Extract / Rename (each respecting its `enabled` state). Every action stays reachable; nothing clips.
- [ ] **Step 6 (F2 dialog):** Change `confirmDelete` to accept `List<FileEntry>` (VM stores `_pendingDeleteEntries`; `executeDelete` deletes their URIs; `cancelDelete` clears). In `MainContent`'s delete `AlertDialog`, enumerate the count and names (join names, truncate with "… and N more" beyond ~5). `PaneView`'s `onDelete` passes the selected entries.
- [ ] **Step 7: Verify** — `assembleDebug` clean. Device (Review Focus #6): select on the narrowest pane → overflow reaches all actions; delete dialog lists items; cross-pane copy/move disabled on the cover screen.

---

### Task 6: Open-with fallback — F3

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt`
- Modify: `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt`

**Interfaces:**
- Produces: `PaneView(..., onOpenExternal: (FileEntry) -> Unit)`; a `MainContent` handler that launches `ACTION_VIEW` or shows a snackbar.

- [ ] **Step 1 (NavComponents):** In `PaneView`'s `EntryRow` `onClick`, route: directory → `navigateTo`; previewable (`entry.isPreviewableImage() || entry.isProbablyText()`) → `openViewer`; **else** → `onOpenExternal(entry)` (new param threaded from `MainContent`).
- [ ] **Step 2 (MainActivity):** Implement `onOpenExternal(entry)`: build `Intent(ACTION_VIEW)` with `setDataAndType`. For `content://` use the URI directly + `FLAG_GRANT_READ_URI_PERMISSION`; for `file://` wrap via `FileProvider.getUriForFile(context, "${packageName}.fileprovider", File(path))` (paths already covered by `xml/file_provider.xml`). Check `packageManager.resolveActivity(intent, MATCH_DEFAULT_ACTIVITY)`; if a resolver exists, `startActivity`; else show the snackbar "No app can open this file".
- [ ] **Step 3: Verify** — `assembleDebug` clean. Device: tap a `.pdf`/`.mp4`/unknown file → opens in a capable app or shows the snackbar; tapping an image/text still opens the in-app viewer.

---

### Task 7: Limited-mode UI — F1 (UI)

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt`
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt`
- Modify: `app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: Task 1 (`limitedMode`, `pickedRoots`, `enterLimitedMode`, `addPickedRoot`), Task 4 (`navItems` StateFlow).
- Produces: `PermissionGate(onGrant, onLimited)` wiring; `PaneView(..., onAddFolder: (PaneId) -> Unit)`; a pick-a-folder prompt in limited mode.

- [ ] **Step 1 (MainActivity, gate):** In `AppContent`, gate shows when `!permissions && !limitedMode`; `PermissionGate`'s `onLimited` calls `appViewModel.enterLimitedMode()` (instead of `setPermissions(true)`). `onGrant` keeps the `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` flow.
- [ ] **Step 2 (MainActivity, picker):** Add `rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree)`; a `pendingPickPane: PaneId?` state. `onAddFolder(pane)` sets `pendingPickPane` and launches the picker. On result: `contentResolver.takePersistableUriPermission(treeUri, FLAG_GRANT_READ or FLAG_GRANT_PERSISTABLE)`, then `appViewModel.addPickedRoot(treeUri.toString(), treeName)` and `appViewModel.navigateTo(pane, treeUri.toString(), treeName)`. Thread `onAddFolder` into `PaneView`.
- [ ] **Step 3 (NavComponents, prompt):** In `PaneView`, when `limitedMode` and the pane has no current folder (`currentUri == null`), render a centered "Add a folder to browse" prompt + an "Add folder" button calling `onAddFolder(paneId)`. Also add an "Add folder" `IconButton` to the pane header in limited mode (so a picked folder can be added while browsing).
- [ ] **Step 4 (strings):** Update `permission_gate_body` to drop the "photo/video/music collections" promise — limited mode offers *folders you pick* (MediaStore collections are deferred). Keep `permission_gate_title`.
- [ ] **Step 5: Verify** — `assembleDebug` clean. Device (Review Focus #2, #3): deny the permission → "Continue in limited mode" → pick a folder → browse it and subfolders; relaunch → the folder persists.

---

## Out of scope (per spec)

Recoverable trash / restore (F2 honest), real bookmarks/recents (F6 honest), MediaStore-collection browsing in limited mode, and all Important/Minor findings. `TrashRepository` stays a stub and unused.