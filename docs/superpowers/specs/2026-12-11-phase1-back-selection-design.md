# Phase 1: Back Handling + Selection Model — Design

- **Date:** 2026-12-11
- **Status:** Approved in conversation (user: "go ahead and implement")
- **Findings addressed:** F10, N6, AC2 (back/forward navigation) + FB2 (selection model) — Phase 1 of the remaining-findings order in `docs/ui-ux-review.md`.

## Intent & why

The app has no system-back handling (back exits the app regardless of navigation depth), no forward navigation (the `Forward` icon is imported but unused), and a selection model that gives weak feedback and silently destroys an in-progress multi-selection when a row is tapped. These are foundational UX gaps that later phases build on, so they come first in the order.

## Goals

- System/gesture back navigates sensibly instead of exiting: close the top-most overlay → clear an active selection → pop the active pane's history → exit at root.
- Forward navigation works per pane, reusing the existing stack/index model.
- Selection: visible row highlight; tap toggles selection during multi-select; "Select all" is reachable.

## Non-goals

- No persistence of back/forward history across process death.
- No change to how selection *starts* (long-press still begins it); only tap behavior during an active selection changes.
- No visual redesign of the selection toolbar beyond adding "Select all".

## Anti-goals

- Back must NOT exit the app while an overlay (viewer / inspector / analyzer) is open.
- Tap must NOT navigate or open a file while multi-selecting (that silently destroys the selection today).

## Constraints

- No git commits without an explicit user request (standing instruction).
- No runnable unit-test infra on this host (no emulator); verification per task is `./gradlew assembleDebug --console=plain --no-daemon` → BUILD SUCCESSFUL with zero Kotlin warnings. Runtime behavior is confirmed on the user's device.
- Shared files (`AppViewModel.kt`, `NavComponents.kt`, `MainActivity.kt`) → sequential inline implementation, no parallel subagents.
- Existing dependencies only; `BackHandler` comes from `androidx.activity.compose` (already a dependency). Keep zero Kotlin warnings.

## Approaches (decided in conversation)

1. **Back-press order:** close the top-most overlay → clear the active pane's selection → pop the active pane's history one level → exit at root. The alternative (back only pops the stack, ignoring overlays) was rejected: it feels wrong with a full-screen viewer open. The delete/rename `AlertDialog`s already consume back via their own `onDismissRequest`, so the cascade only needs to handle viewer / inspector / analyzer.
2. **Forward navigation:** reuse the existing `stack` / `index` model (`navigateTo` already truncates entries ahead of `index`); add `goForward(pane)` = advance `index`. No new data structure.
3. **Selection highlight:** `primary.copy(alpha = 0.12f)` row background (palette-independent, avoids the undefined `surfaceContainer`/`secondaryContainer` gap noted in V1), alongside the existing check icon.
4. **Tap-to-toggle:** when `isMultiSelect`, an `EntryRow` click toggles that row's selection instead of navigating/opening.
5. **Select all:** added to the `SelectionToolbar` overflow menu (visible in selection mode); calls the existing `selectAll(pane)`.

## Left to the builder

Exact composable wiring, disabling the Back/Forward arrows when history is unavailable, and the `BackHandler` registration point (`MainContent`).