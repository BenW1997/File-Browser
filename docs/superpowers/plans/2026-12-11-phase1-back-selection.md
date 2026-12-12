# Phase 1: Back Handling + Selection Model — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task, **native/inline** (shared files preclude parallel subagents). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make system back navigate instead of exiting, add per-pane forward navigation, and fix the selection model (row highlight, tap-to-toggle, select-all).

**Architecture:** MVVM. The back-press cascade lives in `AppViewModel.backPressed()`, wired via `BackHandler` in `MainContent`. Forward navigation reuses the existing `stack`/`index`. Selection changes are confined to `NavComponents.kt` (`EntryRow`, `SelectionToolbar`, `PaneView` wiring).

**Tech Stack:** Kotlin, Jetpack Compose, Material 3, `androidx.activity.compose` (`BackHandler`).

**Spec:** `docs/superpowers/specs/2026-12-11-phase1-back-selection-design.md`

## Global Constraints

- **No git commits** (standing instruction — do NOT `git add`/`git commit`).
- **No runnable unit-test infra** on this host (no emulator). Verification per task = `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero Kotlin warnings. Runtime behavior is device-verified by the user.
- Use existing dependencies only; `BackHandler` from `androidx.activity.compose` (already present).
- Keep zero Kotlin warnings.

## Review Focus

The compile check cannot exercise these runtime behaviors; each is a device check the user runs. Most likely to bite first:

1. Back at root (empty stack, no overlay) exits the app rather than no-op'ing or crashing.
2. Back with a viewer/inspector/analyzer open closes it instead of exiting.
3. Forward at the stack tip is disabled / no-ops, never throws.
4. Tapping a row during multi-select toggles it and preserves the rest of the selection (does not navigate).
5. "Select all" on an empty folder does not crash.

### Task 1: Back handling + forward navigation

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/AppViewModel.kt` (add `backPressed()`, `goForward()`)
- Modify: `app/src/main/kotlin/com/example/filebrowser/MainActivity.kt` (wire `BackHandler` in `MainContent`)
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt` (Forward button; gate Back/Forward)

**Interfaces:**
- Produces: `AppViewModel.backPressed(): Boolean` (true = event consumed), `AppViewModel.goForward(pane: PaneId)`.

- [ ] **Step 1: Add `backPressed()` and `goForward(pane: PaneId)` to `AppViewModel`**

  `backPressed()` cascade, first match wins:
  - `viewer` not `ViewerState.Idle` → `dismissViewer()`, return true
  - `inspector` not `InspectorState.Idle` → `dismissInspector()`, return true
  - `analyzer != null` → `dismissAnalyzer()`, return true
  - active pane `isMultiSelect` → `clearSelection(activePane)`, return true
  - active pane `index > 0` → `goBack(activePane)`, return true
  - else → return false (system exits)

  `goForward(pane)`: if `index < stack.lastIndex`, set `index = index + 1`, `currentUri = stack[index + 1].uri`, then `fetchEntries(pane, thatUri)` on `Dispatchers.IO` (mirror `goBack`).

- [ ] **Step 2: Wire `BackHandler` in `MainContent`**

  Import `androidx.activity.compose.BackHandler`; add `BackHandler { appViewModel.backPressed() }` inside `MainContent`.

- [ ] **Step 3: Add Forward button + gate Back/Forward in the `PaneView` header**

  - Back `IconButton`: `enabled = state.index > 0`.
  - Add Forward `IconButton` (`Icons.AutoMirrored.Filled.Forward`, already imported) → `appViewModel.goForward(paneId)`, `enabled = state.index < state.stack.lastIndex`, placed right after Back.

- [ ] **Step 4: Verify** — `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero Kotlin warnings.

### Task 2: Selection model

**Files:**
- Modify: `app/src/main/kotlin/com/example/filebrowser/ui/components/NavComponents.kt` (`EntryRow` highlight, tap-to-toggle wiring in `PaneView`, `SelectionToolbar` "Select all")

**Interfaces:**
- Consumes: existing `AppViewModel.toggleSelect(pane, uri)` and `AppViewModel.selectAll(pane)`.

- [ ] **Step 1: Row highlight in `EntryRow`**

  Add `androidx.compose.ui.graphics.Color` import; give the row `background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)`.

- [ ] **Step 2: Tap-to-toggle in `PaneView`'s `EntryRow.onClick`**

  When `state.isMultiSelect`, the click calls `appViewModel.toggleSelect(paneId, entry.uri)`; otherwise keep the existing `when` (directory → navigate, previewable → viewer, else → external).

- [ ] **Step 3: "Select all" in `SelectionToolbar`**

  Add an `onSelectAll: () -> Unit` parameter and a `DropdownMenuItem("Select all")` (first item) → `onSelectAll()`. In `PaneView`, pass `onSelectAll = { appViewModel.selectAll(paneId) }`.

- [ ] **Step 4: Verify** — `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL, zero Kotlin warnings.