import { ref } from 'vue'
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { learningApi } from './api/client'
import { ROUTE_VIEW_LOADERS } from './domain/routePrefetch'

export type UserRole = 'STUDENT' | 'ADMIN'

export const CHUNK_RELOAD_STORAGE_KEY = 'slp:router-chunk-reload'
const CHUNK_RELOAD_COOLDOWN_MS = 15_000

const DYNAMIC_IMPORT_ERROR_PATTERNS = [
  'failed to fetch dynamically imported module',
  'importing a module script failed',
  'error loading dynamically imported module',
  'outdated optimize dep',
]

export const routeLoadError = ref('')

export function clearRouteLoadError() {
  routeLoadError.value = ''
}

export function isDynamicImportError(error: unknown): boolean {
  const message = error instanceof Error
    ? error.message
    : typeof error === 'string'
      ? error
      : ''
  if (!message) return false
  const lower = message.toLowerCase()
  return DYNAMIC_IMPORT_ERROR_PATTERNS.some((pattern) => lower.includes(pattern))
}

function defaultReload(targetPath?: string) {
  if (typeof window === 'undefined') return
  try {
    if (targetPath && targetPath !== window.location.pathname + window.location.search + window.location.hash) {
      window.location.assign(targetPath)
    } else {
      window.location.reload()
    }
  } catch {
    // 忽略测试环境不支持页面导航异常
  }
}

export function handleRouteLoadError(
  error: unknown,
  targetPath?: string,
  reloadFn: (target?: string) => void = defaultReload,
): 'RELOADED' | 'ERROR_SHOWN' {
  if (isDynamicImportError(error)) {
    let shouldReload = true
    try {
      const last = Number(sessionStorage.getItem(CHUNK_RELOAD_STORAGE_KEY) || '0')
      if (Number.isFinite(last) && last > 0 && Date.now() - last < CHUNK_RELOAD_COOLDOWN_MS) {
        shouldReload = false
      } else {
        sessionStorage.setItem(CHUNK_RELOAD_STORAGE_KEY, String(Date.now()))
      }
    } catch {
      // sessionStorage 不可用时允许回退为可见错误态，避免死循环刷新
      shouldReload = false
    }
    if (shouldReload) {
      clearRouteLoadError()
      reloadFn(targetPath)
      return 'RELOADED'
    }
  }
  routeLoadError.value = '页面资源加载失败，请重试加载。'
  return 'ERROR_SHOWN'
}

export function homeForRole(role: string | null | undefined) {
  return role === 'ADMIN' ? '/teaching-dashboard' : '/dashboard'
}

const routes: RouteRecordRaw[] = [
  { path: '/login', component: ROUTE_VIEW_LOADERS['/login'], meta: { public: true } },
  { path: '/', component: ROUTE_VIEW_LOADERS['/'], meta: { roles: ['STUDENT', 'ADMIN'] } },
  { path: '/dashboard', component: ROUTE_VIEW_LOADERS['/dashboard'], meta: { roles: ['STUDENT'] } },
  { path: '/courses', component: ROUTE_VIEW_LOADERS['/courses'], meta: { roles: ['STUDENT'] } },
  { path: '/notes', component: ROUTE_VIEW_LOADERS['/notes'], meta: { roles: ['STUDENT'] } },
  { path: '/knowledge', component: ROUTE_VIEW_LOADERS['/knowledge'], meta: { roles: ['STUDENT'] } },
  { path: '/mastery-map', component: ROUTE_VIEW_LOADERS['/mastery-map'], meta: { roles: ['STUDENT'] } },
  { path: '/tutor', component: ROUTE_VIEW_LOADERS['/tutor'], meta: { roles: ['STUDENT'] } },
  { path: '/practice', component: ROUTE_VIEW_LOADERS['/practice'], meta: { roles: ['STUDENT'] } },
  { path: '/adaptive-practice', component: ROUTE_VIEW_LOADERS['/adaptive-practice'], meta: { roles: ['STUDENT'] } },
  { path: '/wrong-book', component: ROUTE_VIEW_LOADERS['/wrong-book'], meta: { roles: ['STUDENT'] } },
  { path: '/review', component: ROUTE_VIEW_LOADERS['/review'], meta: { roles: ['STUDENT'] } },
  { path: '/flashcards', component: ROUTE_VIEW_LOADERS['/flashcards'], meta: { roles: ['STUDENT'] } },
  { path: '/study-plan', component: ROUTE_VIEW_LOADERS['/study-plan'], meta: { roles: ['STUDENT'] } },
  { path: '/micro-lessons', component: ROUTE_VIEW_LOADERS['/micro-lessons'], meta: { roles: ['STUDENT'] } },
  { path: '/evaluation', component: ROUTE_VIEW_LOADERS['/evaluation'], meta: { roles: ['STUDENT'] } },
  { path: '/learning-report', component: ROUTE_VIEW_LOADERS['/learning-report'], meta: { roles: ['STUDENT'] } },
  { path: '/demo/handout-flip', component: ROUTE_VIEW_LOADERS['/demo/handout-flip'], meta: { roles: ['STUDENT', 'ADMIN'] } },
  { path: '/recommendations', component: ROUTE_VIEW_LOADERS['/recommendations'], meta: { roles: ['STUDENT'] } },
  { path: '/experiment-tasks', component: ROUTE_VIEW_LOADERS['/experiment-tasks'], meta: { roles: ['STUDENT'] } },
  { path: '/experiment-run', component: ROUTE_VIEW_LOADERS['/experiment-run'], props: { studentTaskMode: true }, meta: { roles: ['STUDENT'] } },
  { path: '/guide', component: ROUTE_VIEW_LOADERS['/guide'], meta: { roles: ['STUDENT'] } },
  { path: '/teaching-dashboard', component: ROUTE_VIEW_LOADERS['/teaching-dashboard'], meta: { roles: ['ADMIN'] } },
  { path: '/admin/content', component: ROUTE_VIEW_LOADERS['/admin/content'], meta: { roles: ['ADMIN'] } },
  { path: '/admin/experiments', component: ROUTE_VIEW_LOADERS['/admin/experiments'], meta: { roles: ['ADMIN'] } },
  { path: '/admin/users', component: ROUTE_VIEW_LOADERS['/admin/users'], meta: { roles: ['ADMIN'] } },
  { path: '/experiments', component: ROUTE_VIEW_LOADERS['/experiments'], meta: { roles: ['ADMIN'] } },
  { path: '/admin', redirect: (to) => ({ path: '/teaching-dashboard', query: to.query }), meta: { roles: ['ADMIN'] } },
  { path: '/admin/teaching-dashboard', redirect: (to) => ({ path: '/teaching-dashboard', query: to.query }), meta: { roles: ['ADMIN'] } },
  { path: '/admin/question-bank', redirect: (to) => ({ path: '/admin/content', query: { ...to.query, tab: 'question-bank' } }), meta: { roles: ['ADMIN'] } },
  { path: '/admin/micro-lessons', redirect: (to) => ({ path: '/admin/content', query: { ...to.query, tab: 'micro-lessons' } }), meta: { roles: ['ADMIN'] } },
  { path: '/admin/diagnostics', redirect: (to) => ({ path: '/admin/content', query: { ...to.query, tab: 'diagnosis' } }), meta: { roles: ['ADMIN'] } },
  { path: '/admin/experiment-tasks', redirect: (to) => ({ path: '/admin/experiments', query: { ...to.query, tab: 'tasks' } }), meta: { roles: ['ADMIN'] } },
  { path: '/admin/evaluations', redirect: (to) => ({ path: '/admin/experiments', query: { ...to.query, tab: 'evaluation' } }), meta: { roles: ['ADMIN'] } },
]

const router = createRouter({
  history: createWebHistory(),
  scrollBehavior(to, from) {
    if (to.hash) return { el: to.hash, top: 84, behavior: 'smooth' }
    if (to.path === from.path) return false
    return { top: 0, left: 0, behavior: 'instant' }
  },
  routes,
})

let rolePromiseCache: { token: string; promise: Promise<UserRole | null> } | null = null

export function clearRoleCache() {
  rolePromiseCache = null
}

export async function resolveRole(token: string | null): Promise<UserRole | null> {
  if (!token) {
    rolePromiseCache = null
    return null
  }
  if (rolePromiseCache && rolePromiseCache.token === token) {
    return rolePromiseCache.promise
  }
  const promise = (async () => {
    try {
      const account = await learningApi.currentUser()
      const role = account?.role === 'ADMIN' ? 'ADMIN' : account?.role === 'STUDENT' ? 'STUDENT' : null
      if (role) localStorage.setItem('slp-user-role', role)
      return role
    } catch {
      const cached = localStorage.getItem('slp-user-role')
      if (cached === 'STUDENT' || cached === 'ADMIN') return cached
      return null
    }
  })()
  rolePromiseCache = { token, promise }
  return promise
}

router.beforeEach(async (to) => {
  clearRouteLoadError()
  const token = localStorage.getItem('slp-access-token')
  if (!token) {
    rolePromiseCache = null
  }
  if (to.path === '/login') {
    if (!token) return true
    const role = await resolveRole(token)
    return role ? homeForRole(role) : true
  }
  if (!token) return '/login'
  const role = await resolveRole(token)
  if (!role) return '/login'
  if (to.path === '/') return homeForRole(role)
  const allowed = (to.meta.roles as UserRole[] | undefined) || []
  if (allowed.includes(role)) return true
  return { path: homeForRole(role), query: { notice: role === 'ADMIN' ? 'admin' : 'student' } }
})

router.onError((error, to) => {
  handleRouteLoadError(error, to?.fullPath)
})

router.afterEach((to, from) => {
  clearRouteLoadError()
  try {
    sessionStorage.removeItem(CHUNK_RELOAD_STORAGE_KEY)
  } catch {
    // 忽略隐私模式存储异常
  }
  if (to.path !== from.path && !to.hash && typeof window !== 'undefined' && !/jsdom/i.test(navigator.userAgent || '')) {
    try {
      window.scrollTo?.({ top: 0, left: 0, behavior: 'instant' })
    } catch {
      window.scrollTo?.(0, 0)
    }
  }
})

export default router
