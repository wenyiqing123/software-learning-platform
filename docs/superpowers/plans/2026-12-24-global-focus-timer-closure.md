# Global Focus Timer & Study Plan Closure Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Persist the Pomodoro focus timer across all student pages with a collapsible/draggable floating countdown widget and close the end-to-end task-binding, jump, honest backend completion verification, and focus-to-break workflow loop.

**Architecture:** Extract component-local timer state from `PomodoroTimer.vue` into a wall-clock-calibrated (`endTimeMs`) global singleton composable `useFocusTimer.ts` with `sessionStorage` same-user recovery and `session:changed` isolation. Bind `PomodoroTimer.vue` (on `/study-plan`), `StudyPlanView.vue` ("专注开始" task action), and a new `<Teleport to="body">` `<FocusTimerFloatingWidget>` in `App.vue` (shown on all other student routes while a session is active) to the same singleton store.

**Tech Stack:** Vue 3 (`<script setup>`), TypeScript, Vue Router 4, `@lucide/vue`, Vitest + `@vue/test-utils`

**Spec:** `docs/superpowers/specs/2026-12-24-global-focus-timer-closure-design.md`

## Global Constraints

- Zero `#hex` color literals, zero `!important`, and zero `transition: all` in `.vue` `<style>` blocks.
- Allowed discrete `px` font sizes only: `12, 13, 14, 15, 16, 18, 20, 24, 28, 32, 36, 40`.
- Zero missing CSS classes under `node scripts/scan-vue-classes.mjs --check`.
- Timer expiry must NEVER auto-mark a study plan task complete without `learningApi.updateStudyPlanTask(id, 'COMPLETE')` verification.
- Immediately clear timer state and `sessionStorage['slp:focus-timer:v1']` on `session:changed` / logout / `ADMIN` role.

## Review Focus

1. Background tab throttling or `F5` reload while timer is running — `endTimeMs` recalculates exact remaining seconds (or transitions immediately to `completed` if `endTimeMs <= Date.now()`).
2. Student A starts a focus timer with task title "阅读需求分析", then logs out and Student B logs in — `session:changed` and `ownerKey` mismatch wipe the timer, task title, and storage snapshot completely.
3. All daily plan tasks are already `COMPLETED` (0 `PENDING` tasks) — task selector remains usable with free-focus mode and completed-task review options instead of vanishing or crashing.
4. Clicking "核验并标记完成" in the floating widget before finishing the reading/quiz (`409` error from backend) — displays the backend prerequisite message inline with a direct link to `task.path` instead of throwing an unhandled rejection or faking completion.
5. Navigating back and forth between `/study-plan` and `/courses` — `/study-plan` hides `<FocusTimerFloatingWidget>` (preventing duplicate clocks) while keeping exact countdown state in `<PomodoroTimer>`.

---

### Task 1: Global Focus Timer Singleton Composable (`useFocusTimer.ts`)

**Files:**
- Create: `frontend/src/composables/useFocusTimer.ts`
- Test: `frontend/src/composables/useFocusTimer.test.ts`

**Interfaces:**
- Produces: `useFocusTimer()`, `resetFocusTimer()`, `FOCUS_PRESETS`, `FocusPresetKey`, `FocusTimerPhase`, `FocusablePlanTask`

- [ ] **Step 1: Write failing unit tests in `frontend/src/composables/useFocusTimer.test.ts`** covering wall-clock `endTimeMs` drift resilience, `focus -> break5 -> next focus` transitions, honest `completeFocusedTask()` success & `409` prerequisite failure handling, `learning:changed` task refresh, `sessionStorage` recovery, and `session:changed` wipe.
- [ ] **Step 2: Run Vitest on `useFocusTimer.test.ts` to verify RED.**
- [ ] **Step 3: Implement `frontend/src/composables/useFocusTimer.ts`** with singleton reactive state, wall-clock `endTimeMs` calibration, `visibilitychange` + `learning:changed` + `session:changed` listeners, and `completeFocusedTask()` backend verification.
- [ ] **Step 4: Run Vitest on `useFocusTimer.test.ts` to verify GREEN.**

### Task 2: Global Floating Countdown Widget & Shell Integration (`FocusTimerFloatingWidget.vue` + `App.vue`)

**Files:**
- Create: `frontend/src/components/FocusTimerFloatingWidget.vue`
- Modify: `frontend/src/App.vue`
- Test: `frontend/src/components/FocusTimerFloatingWidget.test.ts`

**Interfaces:**
- Consumes: `useFocusTimer()`, `resetFocusTimer()` from `frontend/src/composables/useFocusTimer.ts`
- Produces: `<FocusTimerFloatingWidget :hidden-on-study-plan="..." :avoid-bottom-toast="..." :on-tutor-route="..." />` mounted in `App.vue`

- [ ] **Step 1: Write failing component tests in `frontend/src/components/FocusTimerFloatingWidget.test.ts`** covering visibility across routes (hidden when `idle` or on `/study-plan`, shown when `running`/`paused`/`completed` on `/courses`), expand/collapse mini-pill toggle, auto-expand on `00:00` completion, task jump navigation, inline `409` verification prompt, `break5` transition, and pointer drag clamping.
- [ ] **Step 2: Run Vitest on `FocusTimerFloatingWidget.test.ts` to verify RED.**
- [ ] **Step 3: Implement `frontend/src/components/FocusTimerFloatingWidget.vue` and mount in `frontend/src/App.vue`** (also calling `resetFocusTimer()` on logout / `/login` shell reset).
- [ ] **Step 4: Run Vitest on `FocusTimerFloatingWidget.test.ts` to verify GREEN.**

### Task 3: Study Plan Card Sync & One-Click "专注开始" Closure (`PomodoroTimer.vue` + `StudyPlanView.vue`)

**Files:**
- Modify: `frontend/src/components/PomodoroTimer.vue`
- Modify: `frontend/src/views/StudyPlanView.vue`
- Test: `frontend/src/components/PomodoroTimer.test.ts`, `frontend/src/views/StudyPlanAndReviewView.test.ts`

**Interfaces:**
- Consumes: `useFocusTimer()` from `frontend/src/composables/useFocusTimer.ts`, `vSquashTrack` from `frontend/src/directives/vSquashTrack.ts`

- [ ] **Step 1: Extend `PomodoroTimer.test.ts` and `StudyPlanAndReviewView.test.ts` with failing tests** verifying: (a) countdown survives `<PomodoroTimer>` unmount and remount; (b) all-completed tasks still allow free focus / review selection; (c) clicking `专注开始` on a pending task in `StudyPlanView` binds the task, selects matching `15/25` min preset, starts the timer, and navigates to `task.path`; (d) completion state offers `休息 5 分钟` & task verification closure.
- [ ] **Step 2: Run Vitest on `PomodoroTimer.test.ts` and `StudyPlanAndReviewView.test.ts` to verify RED.**
- [ ] **Step 3: Refactor `PomodoroTimer.vue` to bind to `useFocusTimer()` (with `v-squash-track` preset slider and task jump/closure actions) and add `专注开始` action in `StudyPlanView.vue`.**
- [ ] **Step 4: Run full Vitest suite, CSS class scanner, design-system contract tests, production build, and live Playwright cross-page verification.**
