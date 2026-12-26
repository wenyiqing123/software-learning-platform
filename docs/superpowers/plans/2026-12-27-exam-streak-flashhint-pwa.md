# 限时模拟考场、学习节奏与周报导出、闪卡骨架提示及轻量 PWA Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在零新增后端接口与零 Flyway 迁移前提下，完成 #1 课程限时模拟考场模式、#2 学习节奏 Streak + 报告打印 PDF + 教师匿名教学周报导出、#3 概念闪卡渐进三元组骨架提示 + 笔记图谱/闪卡联动、#4 轻量 PWA 独立窗口清单与快捷键手册同步。

**Tech Stack:** Vue 3 + TypeScript, Vitest, Playwright, Vite, Web App Manifest.

**Spec:** `docs/superpowers/specs/2026-12-27-exam-streak-flashhint-pwa-design.md`

## Global Constraints

- 严格维持 `0` 新增后端接口与 `0` 新增 Flyway 迁移（`db/migration` 保持 `24` 个 `.sql` 脚本）。
- `.vue <style>` 严格 `0 #hex`、`0 !important`、`0 transition: all`、`0 missing classes`。
- 严禁注册缓存动态 API 的 Service Worker；教师端周报严禁包含学生身份/私人笔记/评价原文且 CSV 需防御公式注入。
- 严格遵循 TDD：每个阶段先写失败测试确认 RED，再写最小实现确认 GREEN。

## Review Focus

1. 模拟考场在交卷前严禁显示即时对错、答案或解析；若用户跳过某题直接交卷，该题计未作答错题（`0` 分）而非抛错中断整卷判分。
2. 模拟考场运行中触发 `session:changed` 切号/登出时，立即清空定时器与 `sessionStorage` 考卷草稿，杜绝跨账号泄露。
3. `computeStudyStreak` 在今天暂无答题但昨天有答题时，应保留昨天起算的连续天数（直到明天仍未学习才断签）；全新 `0` 记录账号诚实返回 `currentStreak = 0`。
4. 教师周报 CSV 遇到 `=cmd|'/c calc'!A0`、`+`、`-`、`@` 开头的文本单元格必须前置单引号 `'` 转义防公式注入。
5. 概念闪卡点击“图谱关系线索”后若立刻切换下一张卡片，迟到的旧实体图谱响应必须被请求序号丢弃，且新卡默认收起提示防剧透。

---

### Task 1: #1 课程限时模拟考场模式（`domain/mockExam.ts` + `PracticeMockExamPanel.vue` + `PracticeView.vue`）

- [ ] **Step 1: Write RED tests** in `frontend/src/domain/mockExam.test.ts` and `frontend/src/components/PracticeMockExamPanel.test.ts`
- [ ] **Step 2: Run Vitest to confirm RED failure**
- [ ] **Step 3: Implement `mockExam.ts`, `PracticeMockExamPanel.vue`, and mode switch in `PracticeView.vue`**
- [ ] **Step 4: Re-run tests to confirm GREEN**

---

### Task 2: #2 Streak 连续打卡、报告打印 PDF 与教师匿名周报导出（`domain/studyStreak.ts` + `DashboardView` + `LearningReportView` + `TeachingDashboardView`）

- [ ] **Step 1: Write RED tests** in `frontend/src/domain/studyStreak.test.ts`, plus assertions in `LearningReportView.test.ts` and `TeachingDashboardView.test.ts`
- [ ] **Step 2: Run Vitest to confirm RED failure**
- [ ] **Step 3: Implement `studyStreak.ts` and wire `DashboardView.vue`, `LearningReportView.vue`, and `TeachingDashboardView.vue`**
- [ ] **Step 4: Re-run tests to confirm GREEN**

---

### Task 3: #3 概念闪卡渐进三元组骨架提示 + 笔记图谱/闪卡联动

- [ ] **Step 1: Write RED tests** in `frontend/src/views/FlashcardsView.test.ts` (lazy Space 3 hint fetch, cloze mask + reveal, stale-request race guard on card switch, honest empty/offline state)
- [ ] **Step 2: Run Vitest to confirm RED failure**
- [ ] **Step 3: Update `FlashcardsView.vue` and `NotesAndBookmarksView.vue`**
- [ ] **Step 4: Re-run `FlashcardsView.test.ts` and `NotesAndBookmarksView.test.ts` to confirm GREEN**

---

### Task 4: #4 轻量 PWA 桌面应用安装 + 快捷键手册全景完善

- [ ] **Step 1: Create `frontend/public/icon.svg`, `frontend/public/manifest.webmanifest`, and update `frontend/index.html`**
- [ ] **Step 2: Update `frontend/src/domain/shortcuts.ts` and add `beforeinstallprompt` desktop install entry in `frontend/src/App.vue`**
- [ ] **Step 3: Add unit assertions in `frontend/src/components/KeyboardShortcutsModal.test.ts` and verify GREEN**

---

### Task 5: 全量门禁与本地双视口真机核验

- [ ] **Step 1: Run `scan-vue-classes --check`, `!important` & `#hex` & `transition: all` scans, full Vitest suite, and `npm run build`**
- [ ] **Step 2: Verify live dual-viewport (`1440×900` & `1280×800`) Playwright screenshots for Mock Exam, Report Streak/Print, Teacher Weekly Export, Flashcard KG Skeleton Hint, and PWA manifest fetch `200`, plus `git diff --check` and Flyway `24` check**
