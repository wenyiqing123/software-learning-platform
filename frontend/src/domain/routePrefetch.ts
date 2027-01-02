import type { Component } from 'vue'

export type RouteLoader = () => Promise<{ default: Component }>

/**
 * 路由懒加载视图表：由 router.ts 与菜单/面包屑预取共享，确保 Vite 打包对应同一个 Chunk。
 */
export const ROUTE_VIEW_LOADERS = {
  '/login': () => import('../views/LoginView.vue'),
  '/': () => import('../views/DashboardView.vue'),
  '/dashboard': () => import('../views/DashboardView.vue'),
  '/courses': () => import('../views/CourseView.vue'),
  '/notes': () => import('../views/NotesAndBookmarksView.vue'),
  '/knowledge': () => import('../views/GraphView.vue'),
  '/mastery-map': () => import('../views/MasteryMapView.vue'),
  '/tutor': () => import('../views/TutorView.vue'),
  '/practice': () => import('../views/PracticeView.vue'),
  '/adaptive-practice': () => import('../views/AdaptivePracticeView.vue'),
  '/wrong-book': () => import('../views/WrongBookView.vue'),
  '/review': () => import('../views/ReviewView.vue'),
  '/flashcards': () => import('../views/FlashcardsView.vue'),
  '/study-plan': () => import('../views/StudyPlanView.vue'),
  '/micro-lessons': () => import('../views/MicroLessonView.vue'),
  '/evaluation': () => import('../views/EvaluationView.vue'),
  '/learning-report': () => import('../views/LearningReportView.vue'),
  '/demo/handout-flip': () => import('../views/HandoutFlipDemoView.vue'),
  '/recommendations': () => import('../views/RecommendationsView.vue'),
  '/experiment-tasks': () => import('../views/ExperimentTasksView.vue'),
  '/experiment-run': () => import('../views/ExperimentsView.vue'),
  '/guide': () => import('../views/StudentGuideView.vue'),
  '/teaching-dashboard': () => import('../views/TeachingDashboardView.vue'),
  '/admin/content': () => import('../views/AdminContentCenterView.vue'),
  '/admin/experiments': () => import('../views/AdminExperimentCenterView.vue'),
  '/admin/users': () => import('../views/AdminUserManagementView.vue'),
  '/experiments': () => import('../views/ExperimentsView.vue'),
} satisfies Record<string, RouteLoader>

const prefetchedPaths = new Set<string>()

function isSaveDataEnabled(): boolean {
  if (typeof navigator === 'undefined') return false
  const conn = (navigator as Navigator & { connection?: { saveData?: boolean } }).connection
  return Boolean(conn?.saveData)
}

/** 归一化路由路径（去掉 query/hash 与历史别名） */
export function normalizePrefetchPath(rawPath: string): string {
  const clean = (rawPath || '').split(/[?#]/)[0] || ''
  if (clean === '/experiments') return '/admin/experiments'
  return clean
}

/**
 * 预取目标路由对应的视图 Chunk（仅执行一次，省流模式自动跳过，失败静默忽略）。
 */
export function prefetchRoute(rawPath: string | undefined | null): void {
  if (!rawPath || isSaveDataEnabled()) return
  const normalized = normalizePrefetchPath(rawPath)
  if (!normalized || prefetchedPaths.has(normalized)) return

  const loader = (ROUTE_VIEW_LOADERS as Record<string, RouteLoader | undefined>)[normalized]
  if (!loader) return

  prefetchedPaths.add(normalized)
  try {
    void Promise.resolve(loader()).catch(() => {
      // 预取失败（如弱网或测试环境）不阻塞正常点击跳转，允许后续重试
      prefetchedPaths.delete(normalized)
    })
  } catch {
    prefetchedPaths.delete(normalized)
  }
}

/** 批量预取一组路由路径 */
export function prefetchRoutes(paths: string[]): void {
  for (const path of paths) {
    prefetchRoute(path)
  }
}

/** 仅供单测清理去重缓存 */
export function resetPrefetchedRoutes(): void {
  prefetchedPaths.clear()
}
