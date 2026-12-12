# UI/UX Review — "File Commander" (Android file manager, Compose source audit)

- **Date:** 2026-12-10
- **Method:** source-based design audit (no device/emulator on the review host); review-only — no code was modified
- **Scope:** `MainActivity.kt`, `ui/components/NavComponents.kt`, `ui/components/InspectorView.kt`, `ui/AppViewModel.kt`, `ui/theme/ThemeFileBrowser.kt`, plus `data/ops/FileOps.kt`, `data/storage/*`, `domain/model/Models.kt` as cited
- **Status:** Critical (F1–F9, E1, N1, N2, FB1) addressed 2026-12-11 — see `docs/superpowers/plans/2026-12-11-critical-ux-fixes.md`; **F2's recoverable-delete/trash core still open** (delete hard-deletes; Trash dead — see F2). Verified 2026-12-12 against source — **closed:** F10–F12, F14, E2–E5, A1–A3, AC1–AC4, N3–N6, FB2–FB4, V1; **partial:** F13, F15, V2 (residuals noted at each finding); **Minors:** mostly open. Passes: phases 1–7 (`69f960b`), theme/localization (`eb4baf2`), adaptive nav + pane mode (`b691f2b`). The review itself was read-only.
- **Severity key:** Critical / Important / Minor. Finding IDs (F#, E#, A#, AC#, N#, FB#, V#) are stable references for follow-up work (e.g. "fix F2").

Review-only; no code was modified. All findings below are grounded in the cited source.

---

## 1. Functionality (highest weight)

### Critical

**F1. "Limited mode" is a lie — the SAF stack is fully unreachable.**
`PermissionGate`'s "Continue in limited mode" button (`NavComponents.kt:404`) calls `onLimited = { appViewModel.setPermissions(true) }` (`MainActivity.kt:82`), which enters the *exact same* `MainContent` as full access. The ViewModel factory (`AppViewModel.kt:367-378`) wires `LocalProvider` rooted at hardcoded `file:///storage/emulated/0` (`:24`) as the browsing provider; `SafProvider` is instantiated but **no UI ever produces a `content://` URI** — grep confirms zero `OpenDocumentTree`/`MediaStore`/folder-picker code anywhere. Yet the gate copy promises "photo/video/music collections and folders you pick manually" (`strings.xml`), and the manifest declares `READ_MEDIA_*` permissions. On Android 11+ without `MANAGE_EXTERNAL_STORAGE`, `LocalProvider.list` (`LocalProvider.kt:20-26`) returns empty/broken for `/storage/emulated/0` — so limited-mode users land in an unexplained empty browser. **Fix:** either implement the SAF fallback (tree picker + MediaStore collections feeding `SafProvider`) or remove the limited-mode promise.

**F2. Delete is permanently unrecoverable, errors are silent, and a whole Trash system sits unused.**
`executeDelete` (`AppViewModel.kt:255-264`) calls `storageProvider.delete`, which in `LocalProvider.kt:43-49` does `walkBottomUp().forEach { it.delete() }` — irreversible. The confirm dialog's "This action cannot be undone" (`MainActivity.kt:162`) is therefore *accurate*, but the app already contains a complete trash mechanism (`TrashRepository`, `TrashItem` model, `observeTrash()` at `AppViewModel.kt:98-102`) that is **never written to** — `moveToTrash` has no caller, and no UI renders `trashItems`. Worse, `executeDelete` ignores the `StorageResult` returned by `delete()`; a failed delete produces no error at all (only a silent list refresh). **Fix:** route deletes through `TrashRepository` with a restore UI (or surface failures loudly); at minimum enumerate count/names in the dialog.
**Verified status (2026-12-12): PARTIAL — dangerous core still open.** "Surface failures" landed (delete errors surfaced via `_message`, `AppViewModel.kt:434-435`; confirm dialog enumerates items), but delete is still an **unrecoverable hard-delete** (`executeDelete` → `storageProvider.delete`, `AppViewModel.kt:434`) and the **Trash subsystem is still dead** (`moveToTrash` has zero callers; `trashItems` never rendered in any UI). Wiring `TrashRepository` into delete with a restore UI is the top open item.

**F3. Tapping a non-previewable file does literally nothing.**
`openViewer` (`AppViewModel.kt:306-311`) handles only `image/*` and text-ish entries; there is no `else` branch and no `ACTION_VIEW`/share fallback intent. Tapping a video, audio file, PDF, or APK is a silent dead end — even though `Mimes.guess` (`FileEntry.kt:68-98`) correctly classifies them. A file manager's most basic expectation ("tap a file → something happens") fails. **Fix:** fall back to an external-app intent, or show a snackbar explaining the file can't be previewed.

**F4. Copy/Move works only on files — folders fail; zipping a folder produces an empty archive.**
`FileOps.copyOrMove` (`FileOps.kt:38-61`) streams via `openInput`/`openOutput`; `File("dir").inputStream()` throws, so selecting a folder and copying yields "Failed to copy X". `FileOps.zip` (`:85-88`) explicitly skips directory contents (`if (!entry.isDirectory)`), so zipping a folder writes an *empty* directory entry — silently useless output. For a file manager, folder copy/move/zip is table stakes. **Fix:** recursive copy/move (or `File.renameTo` for same-volume moves), recursive zipping.

**F5. The selection toolbar overflows every pane width the app can have.**
`SelectionToolbar` (`NavComponents.kt:207-225`) packs a count `Text` + six 48dp `IconButton`s = **288dp minimum**, but pane widths are: cover screen ≈ screen−80dp rail ≈ 260–300dp; dual-pane at the 600dp breakpoint = (600−80−1)/2 ≈ **259dp**; even a ~673dp Z-Fold inner screen gives ≈296dp per pane. Row children can't shrink below 48dp, so trailing buttons (Delete!) get clipped or pushed off-pane, and the "$count selected" text is squeezed to nothing. The primary destructive action is unreachable on the narrowest configurations. **Fix:** fewer visible actions + overflow menu, or a bottom-anchored bar spanning the full width.

**F6. `activeNav = null` + five misleading rail destinations.**
`MainActivity.kt:106` passes `activeNav = null` unconditionally, and `AppNavigationRail` computes `selected = item == activeNav` (`NavComponents.kt:48`) — so **the rail never shows any selection state**; there's no indicator of where you are. Worse, the destinations themselves are fake (`AppViewModel.kt:78-84`): "Bookmark" (star icon) just navigates to the `Download` folder; "Recent" navigates to `DCIM`; "Archive" navigates to the *same internal root* as "Storage" (a duplicate destination); the `bookmarks`/`recent` flows are permanently empty (nothing ever populates them). Four of five rail items are mislabeled shortcuts to hardcoded folders. **Fix:** wire `activeNav` to real state, or replace the rail with honest destinations; build actual bookmark/recent lists.

**F7. Extract and Rename buttons fail silently or act on the wrong item.**
- Extract (`NavComponents.kt:113-116`): finds `firstOrNull { selected && isZip }`; if the selection contains no zip, the button **does nothing with zero feedback** (it's not disabled, no message). With multiple zips selected, only the first is extracted — unspecified behavior.
- Rename (`:117-120`): renames the *first selected entry* even when 10 items are selected — surprising.
- `executeRename` (`AppViewModel.kt:234-242`) calls `fileOps.batchRename`, which returns `StorageResult.Err` for collisions (`LocalProvider.rename` → "'X' already exists"); `launchFileOp` only catches *thrown* exceptions (`:174-185`), so **rename collisions are silently swallowed**. **Fix:** disable Extract when no zip is selected; disable/hide Rename when count > 1; surface `StorageResult.Err` via snackbar.

**F8. Cross-pane Copy/Move targets an invisible folder on the cover screen.**
`canCrossPane = otherUri != null` (`NavComponents.kt:109`) is **always true**, because both panes initialize to `internalRoot` (`AppViewModel.kt:33-35`) and pane B keeps its location even when hidden. In single-pane (folded) mode, "Copy to other pane" is enabled and copies into `file:///storage/emulated/0` — a destination the user cannot see, choose, or verify. There is no destination-picker dialog anywhere; the *only* copy/move UX is "whatever the other pane happens to be at". **Fix:** gate on pane visibility, or add a proper destination picker.

**F9. Concurrent operations cancel each other mid-flight, corrupting outputs.**
`launchFileOp(tag)` cancels any prior job with the same tag (`AppViewModel.kt:174-176`). Starting a second copy while one runs cancels the first mid-stream — after `openOutput` already truncated/created the destination file → **partial file left behind**. Move = copy-then-delete (`FileOps.kt:55`), so an interrupted move can leave duplicates or (on cancel between copy and delete) no loss, but partial copies are guaranteed corruption vectors.

### Important

**F10. No system-back handling.** No `BackHandler` exists anywhere (grep-verified), while the manifest sets `enableOnBackInvokedCallback="true"`. Gesture/system back **exits the app** regardless of navigation depth; the only "up" is the per-pane arrow icon (`NavComponents.kt:90`). `goBack` at root is also a silent no-op (`AppViewModel.kt:135-142`). There is no forward navigation despite a `Forward` icon import.

**F11. Text viewer can spin forever and silently truncates.** If `loadTextPreview` fails, `text` stays `null` → the `CircularProgressIndicator` at `NavComponents.kt:270-272` **never resolves** (no error state). `loadTextPreview` caps at 256KB (`AppViewModel.kt:320`) with no "truncated" indicator. `ViewerState.Text` carries `wrap = false` but the UI ignores it — every line is `maxLines = 1` + ellipsis (`NavComponents.kt:302-308`), so long lines are unreadable with no horizontal scroll or wrap option.

**F12. Image viewer has no pinch, no pan.** Zoom is `graphicsLayer(scaleX=zoom)` (`NavComponents.kt:239`) with ±0.25 buttons clamped 0.5–5× (`AppViewModel.kt:315-318`); no `pointerInput`/`detectTransformGestures` exists anywhere in the codebase. At >1× zoom the image is center-anchored and **edges are unreachable** — there is no way to pan. No swipe-to-close either.

**F13. Inspector: blocking hashes, files-only, no actions.** `showInspector` computes MD5+SHA-256 synchronously in the loading coroutine (`AppViewModel.kt:273-300`) — for a multi-GB file the spinner runs indefinitely with no progress or cancel. The info button only exists for files (`NavComponents.kt:189`), so folders can never be inspected. The panel shows raw `"N bytes"` (`InspectorView.kt:81`) instead of `formatBytes` used everywhere else, shows the raw URI as "Path", and offers no actions (rename/delete/copy-hash).
**Verified status (2026-12-12): PARTIAL.** Dangerous core fixed — hashes now async/cancellable (`inspectorJob` + `hashesComputing` flag, `AppViewModel.kt:451-475`), folders inspectable (`:461-465`), `formatBytes` used, copy-hash action added. Residual: raw URI shown as "Path"; no rename/delete actions in the inspector.

**F14. Analyzer always scans the whole internal root, not the current folder.** `navItems` gives Analyzer `uri = internalRoot` (`AppViewModel.kt:83`) and `runAnalyzer` uses `loc.uri` (`:337-347`), so the sheet recursively sizes *all of `/storage/emulated/0`* (`FileOps.folderSizes` → `directorySize` recursion) — potentially minutes — with only a spinner, no cancel, and no per-row proportion bars (`NavComponents.kt:351-365` is name+size text only). It ignores whatever folder the user is browsing.

**F15. Dead capabilities with code but zero UI entry points** (all grep-verified): `FileOps.search` (regex/recursive, `FileOps.kt:145-163`), `SortSpec`/`SearchState`/`filterQuery` models (`Models.kt:27-44`, never read — entries render in arbitrary filesystem order), `selectAll()` (`AppViewModel.kt:164`), `createDirectory`/`createFile` (no "New folder" affordance anywhere), `formatDateTime` (no date shown in rows or inspector), `EntryKind`-based icons (rows use one generic `Description` icon for all file types, `NavComponents.kt:172-177`), `toggleTheme()` (`AppViewModel.kt:353` — theme is permanently OLED-dark; Material You path is dead code), share intents (a `FileProvider` is declared in the manifest with broad paths but no `ACTION_SEND` code exists), and `SavedStateHandle` — the factory constructs a **bare empty** `SavedStateHandle()` (`AppViewModel.kt:375`), so `restoreState()` (`:91-96`) always reads nulls; nothing ever persists across process death.
**Verified status (2026-12-12): PARTIAL.** Wired: `selectAll` (`NavComponents.kt:218`), create folder/file via `executeCreate` (`MainActivity.kt:473`), `EntryKind` row icons (`NavComponents.kt:323-329`), sort menu + search field (`SortSpec`/`filterQuery`); theme toggle + localization via `eb4baf2`. Still dead: `FileOps.search` (recursive/regex — no callers), `SearchState` model (only in `Models.kt`), `ACTION_SEND`/share; non-prefs state doesn't survive process death (bare `SavedStateHandle()` factory, `AppViewModel.kt:588`).

### Minor
- Zip output is `Archive_<timestamp>.zip` (`FileOps.kt:78`) with no user-chosen name and no overwrite guard (`openOutput` truncates silently).
- Extract supports only `.zip` (`FileEntry.isZip`); `ARCHIVE_EXTENSIONS` lists tar/gz/7z/rar/jar/apk that are recognized but unsupported — user confusion likely.
- Permission revoked while foregrounded is never re-checked (`LaunchedEffect(Unit)` runs once, `MainActivity.kt:49-56`); browsing then fails with raw error text.
- `PaneView` early-returns if pane state is missing (`NavComponents.kt:75`) — fine defensively, but a blank pane would be a silent failure mode.

---

## 2. Ergonomics / Touch

### Critical
**E1. Selection toolbar unreachable actions** — see F5. Six 48dp buttons don't fit any pane this app produces; Delete (the most consequential action) sits last and gets clipped first.

### Important
**E2. Cover-screen layout is rail-dominated.** On a Z-Fold cover display (~340–380dp wide), the always-present 80dp NavigationRail (`NavComponents.kt:42-65`) consumes ~22–25% of width, leaving a ~260–300dp pane that then has to host the overflowing toolbar above. M3 guidance prefers a bottom `NavigationBar` (or no rail) at phone widths; here the rail is pure tax on the smallest screen.
**Addressed (2026-12-12):** below the 600dp breakpoint the rail is replaced by a bottom `NavigationBar` (`AppNavigationBar`, `NavComponents.kt:82-111`); the rail renders only at ≥600dp, and overlays (progress/snackbar/inspector) render above the bar so they don't collide with it.

**E3. No visual indication of the active pane.** The whole pane `Column` is `clickable { setActivePane(paneId) }` (`NavComponents.kt:80`) — the *only* way to choose which pane rail-navigation and delete will target — yet nothing is drawn differently (no border, tint, or elevation). In dual-pane mode users cannot tell which pane is "focused", and rail taps silently go to it (`handleNavLocation(activePane, …)`, `MainActivity.kt:107`, default A).

**E4. Every action requires long-press first.** There is no context menu, no swipe action, no FAB, no per-row overflow. To rename one file: long-press → find the unlabeled edit icon in a 6-icon toolbar. Discoverability is poor, and long-press-to-select is undiscoverable to new users (no hint, no affordance).

**E5. Cramped top bar.** Pane header uses `padding(horizontal = 4.dp, vertical = 2.dp)` (`NavComponents.kt:88`) and `labelSmall` type for the path — the back button and path sit in a ~30dp-tall strip, tight against Material's 48dp guidance, and the path text is near-minimum size.

*2b adds a global Material3 TopAppBar above the panes (create/sort/search). Phase 5 (E5) will refine its spacing/type and add the E3 active-pane indication.*

### Minor
- `EntryRow` height ≈ 52dp (36dp icon + 8/8 padding, `NavComponents.kt:169-176`) — meets ≥48dp. Info `IconButton` is 48dp. Good.
- Viewer zoom/close cluster is top-right (`NavComponents.kt:242-260`) — thumb-hostile on the large inner screen; bottom-center or edge-swipe would serve one-handed use better.
- Row density is fixed; no compact/comfortable toggle (and no density setting exists at all).
- On the unfolded screen, dual panes spread interactions across a very wide surface; nothing anchors primary actions.

---

## 3. Foldable / Adaptive Behavior

### Important
**A1. Inspector is a fixed 320dp overlay that swallows content.** `InspectorView` is a 320dp-wide, full-height `Card` aligned `CenterEnd` (`MainActivity.kt:124-130`, `InspectorView.kt:23-31`) with **no scrim and no tap-outside dismiss** (only its Close button). On the cover screen it covers ~85–90% of the visible pane; on the inner screen it covers pane B entirely. It never reflows the layout — it just occludes it. On a 320dp-wide cover pane, opening details effectively blocks browsing.

**A2. Dual-pane default on the inner screen is redundant and unconfigurable.** Both panes start at the identical `internalRoot` (`AppViewModel.kt:33-35`), so the unfolded state opens showing the same folder twice. There's no setting to collapse to single pane, no way to choose a primary pane, and no persisted pane layouts. Crossing the 600dp breakpoint mid-session keeps state (good — see below) but silently changes what Copy/Move do (F8) with no explanation.
**Addressed (2026-12-12):** a top-bar pane-mode toggle (`ViewColumn`, shown at ≥600dp) collapses/expands the dual pane, persisted via SharedPreferences (`force_single_pane`) so it survives process death and fold/unfold. Choosing a primary pane and persisting per-pane layouts remain open.

**A3. Rail on the cover screen** — see E2. The 600dp breakpoint itself is reasonable (matches M3 window-size classes), and `BoxWithConstraints` (`MainActivity.kt:101-102`) is a fine mechanism; but the *content* of each state has the problems above.
**Addressed (2026-12-12):** cover-screen content now uses a bottom `NavigationBar` (see E2); the breakpoint mechanism is unchanged.

### Positive / Minor
- **Continuity is actually well-handled:** the manifest declares `configChanges="orientation|screenSize|screenLayout|…"` and the ViewModel survives fold/unfold, so pane stacks, selections, and open sheets persist across the physical fold — no state loss, no recreation flicker. This is the app's best adaptive decision.
- Viewer (full-screen) and Analyzer sheet (70% `ModalBottomSheet`, `NavComponents.kt:328-331`) behave sensibly in both states.
- Progress `Surface` is `BottomCenter` + `fillMaxWidth` + 16dp padding (`MainActivity.kt:140-155`) — it overlaps list content in both states and behaves like a persistent banner rather than a snackbar (see FB4).
- No `WindowSizeClass` API used; `BoxWithConstraints` is acceptable at this scale.

---

## 4. Accessibility

### Important
**AC1. TalkBack gets nothing from the image viewer.** `AsyncImage(..., contentDescription = null)` (`NavComponents.kt:236-241`) — the fullscreen image is announced as nothing; zoom % text has no associated semantics either. Blind users cannot perceive what they're viewing.

**AC2. No back handling hurts orientation** (see F10) — users relying on the back gesture to "go up" instead exit the app.

**AC3. Fixed-width containers clip under dynamic type.** **Addressed — verified 2026-12-12 (original finding stale):** the line-number gutter is now `widthIn(min = 48.dp)` (`NavComponents.kt:564`), the inspector label column `widthIn(min = 100.dp)` (`InspectorView.kt:159`), and the inspector card `fillMaxWidth(0.92f).widthIn(max = 320.dp)` (`InspectorView.kt:34-35`) — each grows with dynamic type instead of clipping; a grep for fixed `.width(<n>dp)` across `ui/` found only spacing spacers (12dp/8dp), not text containers.

**AC4. Misleading rail labels are an a11y issue too** — TalkBack announces "Bookmark"/"Recent"/"Archives" for actions that actually open Downloads/DCIM/root (F6).

### Minor
- `contentDescription = null` on decorative icons (row type icons `NavComponents.kt:174`, gate hero `:384`, inspector error icon `InspectorView.kt:70`) is acceptable *as decoratives*, but the viewer image (AC1) is not decorative.
- Contrast on the OLED scheme is generally good: ElectricCyan `#00E5FF` on black ≈ 15:1; `onSurfaceVariant #B0B0B0` on `#0D0D10` ≈ 8.9:1; `error #CF6679` ≈ 5.8:1 (passes AA). `surfaceContainer` is *not* overridden (`ThemeFileBrowser.kt:21-42`) so top bars/progress use M3's default dark container — a palette incoherence, not a contrast failure.
- Rows are `combinedClickable` → proper focusability; selection state is announced via the "Selected" check icon description (`NavComponents.kt:188`) — minimal but present.
- Touch targets: all `IconButton`s default to 48dp — compliant, *except* where the toolbar clipping (F5/E1) removes them from reach entirely.

---

## 5. Navigation & Information Architecture

### Critical
**N1. The path display hides the part that matters.** The header shows the raw URI (`state.currentUri`, `NavComponents.kt:93-99`) with `maxLines = 1` + `TextOverflow.Ellipsis` — ellipsization cuts the **end** of the string, i.e., the current folder name, leaving `file:///storage/emulated/0/Do…`. No breadcrumbs, no tappable segments, no folder-name-only display. Users cannot tell where they are at a glance.

**N2. Rail IA is fiction** (F6): "Bookmark/Recent/Archive" are mislabeled folder shortcuts; Archive duplicates Storage; no UI exists for the bookmark/recent/trash data the ViewModel holds.

### Important
**N3. Feature discoverability is terrible.** Copy/Move/Zip/Extract/Rename/Delete exist only as six unlabeled icons behind a long-press (`NavComponents.kt:207-225`). "Move to other pane" uses a **forward-arrow icon** (`Icons.AutoMirrored.Filled.Forward`, `:216`) which reads as "go forward" navigation, not "move file". The Analyzer rail item uses the `Info` icon (`:57`) — the same icon that means "file details" on rows (`:190`).

**N4. No sorting, filtering, or search UI** despite `SortSpec`/`SearchState` models and a working recursive `FileOps.search` (F15). List order is whatever `File.listFiles()` returns — arbitrary. For a file manager this is a core-competitiveness gap, not polish.

**N5. No creation affordances.** `createDirectory`/`createFile` exist in both providers; there is no "New folder" button, FAB, or menu anywhere.

**N6. Back/forward model is incomplete.** Per-pane back only; no forward; no system-back integration (F10); `goBack` silently no-ops at root.

### Minor
- Inspector is reachable only per-file via the row info button; no way to inspect a folder, and no details for the current directory.
- No settings screen at all (theme toggle, pane behavior, trash — all missing entry points).

---

## 6. Feedback & State Visibility

### Critical
**FB1. No empty-folder state.** `PaneView`'s `LazyColumn` (`NavComponents.kt:139-152`) renders nothing when `entries` is empty — an empty folder is visually indistinguishable from a failed load or a bug. (This compounds F1: limited-mode users see *only* empty panes.)

### Important
**FB2. Selection model quirks.**
- Selection feedback is a small check-icon swap (`NavComponents.kt:187-192`) — **no row background highlight**, weak at a glance.
- **Tapping a row while multi-selecting navigates/opens it anyway** (`EntryRow.onClick` ignores `isMultiSelect`, `NavComponents.kt:144-147`) instead of toggling selection — standard file-manager behavior is tap-to-toggle in selection mode; here it silently destroys the selection (`navigateTo` clears `selectedUris`, `AppViewModel.kt:127-128`).
- No select-all UI (`selectAll` unreachable), no "select" action in any menu.

**FB3. Error states are text-only dead ends.** Pane errors render as centered red text (`NavComponents.kt:131-138`) with no retry; analyzer errors likewise (`:350`). Text-viewer load failure shows an *infinite spinner* instead of an error (F11). Rename collisions are silent (F7). Delete failures are silent (F2).

**FB4. Progress UI misuses its own data model.** `OpProgress` carries `progress`, `bytesDone`, `bytesTotal` (`Models.kt:46-51`), but the UI draws a bare **indeterminate** `LinearProgressIndicator` (`MainActivity.kt:152`) — no percentage, no byte counts, per-file progress resets between items. On failure, the error message is shoveled into `OpProgress.status` (`AppViewModel.kt:180`) and displayed *as if it were progress status*, with the indeterminate bar still running — and it **persists indefinitely** until the next operation (no dismiss button). Success produces zero feedback (no snackbar, no undo).

### Minor
- Delete dialog doesn't enumerate what will be deleted (count/names/folder-vs-file) (`MainActivity.kt:158-172`).
- Loading states are plain spinners; no skeletons or per-item shimmer.
- Inspector "Loading" gives no hint that hashing a large file may take minutes (F13).
- LazyColumn scroll position is not reset on navigation (no `listState.scrollToItem(0)` / keyed state in `NavComponents.kt:139`) — entering a folder can start mid-list at the previous offset.

---

## 7. Visual Design & Consistency

### Important
**V1. Surface-role inconsistency.** Rail uses `surface` (`NavComponents.kt:44`), pane top bar uses `surfaceContainer` (`:82`), inspector uses `surface` (`InspectorView.kt:29`), analyzer sheet uses `surface` (`NavComponents.kt:331`), progress uses `surfaceContainer` (`MainActivity.kt:146`) — and `surfaceContainer` isn't even defined in the OLED palette (`ThemeFileBrowser.kt:21-42`), so it falls through to M3 defaults that don't match the custom blacks. The result is a slightly muddy layering.

**V2. Iconography is under-differentiated.** Every file type gets the same `Description` icon (`NavComponents.kt:172-177`) despite a full `EntryKind` taxonomy existing (`FileEntry.kt:28-46`); no thumbnails in lists (Coil is already a dependency — used only in the viewer). Analyzer = `Info` icon collides with row-details `Info`. Move = forward arrow (N3).
**Verified status (2026-12-12): PARTIAL.** Kind-based row icons (`NavComponents.kt:323-329`), Analyzer=`Analytics`, and labeled "Move to other pane" are fixed. Residual: no list thumbnails — `EntryRow` still uses a flat `Icon`; Coil remains viewer-only.

### Minor
- No dates anywhere in the UI (`formatDateTime` unused) — rows and inspector lack modified time, a basic file-manager datum.
- Inspector shows raw bytes (`InspectorView.kt:81`) vs `formatBytes` everywhere else.
- Spacing rhythm is inconsistent: 2dp vertical padding in top bar/toolbar vs 8/16dp elsewhere.
- All UI strings are hardcoded English except the permission gate (only 2 strings in `strings.xml`) — localization is effectively absent.
- Theme: OLED-first palette is coherent and high-contrast (good), but `darkTheme = true` is hardcoded (`MainActivity.kt:33`) and `toggleTheme` unreachable (F15) — there is no light mode and no way to opt out of OLED.

---

## Top 5 Highest-Impact Improvements

1. **Make deletion safe and honest.** Wire `TrashRepository` into `executeDelete` (it already exists, observed, and unused), surface `StorageResult` errors as snackbars, and list item count/names in the confirm dialog. Currently: irreversible hard-delete, silent failures, and a dialog that's technically true but sits next to a dead trash system. (F2)
2. **Fix the selection toolbar and selection model.** Collapse six icons into a reachable set (visible labels or overflow menu) that fits ≥259dp panes; add row background highlight for selection; make tap toggle selection during multi-select; disable Extract when no zip is selected and give feedback otherwise; gate cross-pane copy/move on pane visibility or add a destination picker. (F5, F7, F8, FB2)
3. **Honest navigation IA.** Fix `activeNav` highlighting; replace fake Bookmark/Recent/Archive rail items with real features (the bookmark/recent/trash data models are already there) or honest labels; replace raw-URI path with breadcrumbs or at least the trailing folder name; add `BackHandler` so system back pops the pane stack. (F6, F10, N1, N2)
4. **Ship the missing core file-manager capabilities that the code half-builds.** Empty-folder state, sort/filter UI (models + `FileOps.search` exist), "New folder" (`createDirectory` exists), recursive copy/move/zip for folders, and an external-app fallback for non-previewable files. Each is small relative to the UX damage it prevents. (F3, F4, F15, FB1)
5. **Finish the limited-mode story or remove it.** Either implement SAF tree-picking + MediaStore collections feeding `SafProvider` (permission declarations and provider already exist), or stop promising collections in the gate. As shipped, the second button leads to an empty, unexplained browser on Android 11+. (F1)

---

## Overall Assessment

File Commander is a well-structured Compose/MVVM skeleton with some genuinely good instincts — a StateFlow-driven dual-pane model that survives fold/unfold via `configChanges`, a coherent high-contrast OLED palette, 48dp+ default touch targets on most controls, and a surprisingly complete domain layer (trash, search, sorting, SAF, hashing, folder sizing). But the UI is essentially a *demo of the ViewModel rather than a product built on it*: four of five navigation-rail destinations are mislabeled shortcuts, the selection state indicator is permanently `null`, an entire trash subsystem, search engine, sort model, and theme toggle have zero UI entry points, and "limited mode" routes to the same broken-for-everyone-but-root browser. The most dangerous gaps are functional: hard-delete with silent failures, copy/move/zip that break on folders, extract/rename buttons that do nothing or the wrong thing without feedback, and a selection toolbar whose Delete button is clipped off-pane on every screen width the app supports.

For its hero device — a Galaxy Z Fold — the adaptive story is half-right: fold continuity is handled well, but the cover screen is rail-dominated and cramped (80dp rail + ~260dp pane + overflowing toolbar), the inner screen opens with two identical panes and an inspector that occludes rather than reflows, and there's no configuration for any of it. The highest-leverage work is not visual polish — the Material 3 base is fine — it's closing the loop between the rich capabilities already in `AppViewModel`/`FileOps`/providers and what the UI actually exposes, plus fixing the silent-failure paths (delete, rename, extract, text preview) that currently make the app feel broken rather than powerful.