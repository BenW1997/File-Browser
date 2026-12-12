# Adaptive Navigation + Pane-Mode Toggle — Implementation Plan

**Date:** 2026-12-12 · **Scope:** UI/UX review items **E2/A3** (cover-screen rail) + **A2** (dual-pane config). **AC3 verified already addressed** — no change.

## Global constraints
- Do **not** commit unless asked (HEAD `eb4baf2`, clean tree).
- Existing dependencies only; no version bumps.
- No device/emulator and no runnable test infra (no `app/src/test`/`androidTest`; Compose UI tests need a device). Verification = clean `assembleDebug` with zero Kotlin `w:`/`e:`. Layout fit, NavigationBar placement, and pane-mode feel are **device-only confirmable** — state this honestly.
- New user-visible strings localized per `strings.xml` convention; data-driven nav labels (`item.name`) stay non-localized.

## Scope correction — AC3 already done
Current code is adaptive where the review flagged fixed widths:
- text-viewer line-number gutter `widthIn(min = 48.dp)` — `NavComponents.kt:533`
- inspector label column `widthIn(min = 100.dp)` — `InspectorView.kt:159`
- inspector card `fillMaxWidth(0.92f).widthIn(max = 320.dp)` — `InspectorView.kt:34-35`

Only remaining fixed `.width()` are two `Spacer`s (12dp/8dp) — spacing, not text clipping. No code change; review AC3 (`docs/ui-ux-review.md:116`) is stale.

## Task 1 — E2/A3 · bottom NavigationBar at compact widths
**Files:** `ui/components/NavComponents.kt`, `MainActivity.kt`
1. Add `AppNavigationBar(navItems, activeNav, onNavigate, modifier)` mirroring `AppNavigationRail` — M3 `NavigationBar` + `NavigationBarItem`, same icon mapping (`Storage`/`Folder`/`Analyzer`), `item.name` labels.
2. Restructure the content area (`MainActivity.kt:292-314`): outer `BoxWithConstraints` captures `isCompact = maxWidth < 600.dp` and `showDualPane`; inside, `Column { Box(weight 1f) { Row { if (!isCompact) AppNavigationRail; panes }; overlays }; if (isCompact) AppNavigationBar }`. Overlays switch `maxWidth < 600.dp` (:317) → captured `isCompact`.
3. Rail renders only at medium+; compact gets a bottom bar.
**Verify:** `assembleDebug` clean.

## Task 2 — A2 · persisted pane-mode toggle
**Files:** `ui/AppViewModel.kt`, `MainActivity.kt`, `res/values/strings.xml`
1. `AppViewModel`: `_forceSinglePane = MutableStateFlow(prefs.getBoolean("force_single_pane", false))` + `forceSinglePane: StateFlow<Boolean>` + `togglePaneMode()` persisting via `prefs.edit().putBoolean(...).apply()`. SharedPreferences is durable; the factory's `SavedStateHandle()` (:580) is empty, so savedStateHandle would not survive process death.
2. `MainActivity`: collect `forceSinglePane` (:141 area); `showDualPane = maxWidth >= 600.dp && !forceSinglePane`; top-bar `IconButton(ViewColumn)` gated to `≥600dp` via `LocalConfiguration.current.screenWidthDp`, contentDescription collapse/show.
3. `strings.xml`: `pane_collapse_single` = "Collapse to single pane", `pane_show_dual` = "Show two panes".
**Verify:** `assembleDebug` clean.

## Out of scope (noted)
- A2 "choose a primary pane" + full persisted pane layouts (deeper feature); the toggle covers "collapse to single pane".
- Minor polish (viewer controls placement, density toggle, skeleton loaders) — not in this pass.