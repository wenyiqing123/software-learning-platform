<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type Ref } from 'vue'
import { useRoute, useRouter, RouterLink, RouterView } from 'vue-router'
import { Activity, BarChart3, Bell, BookOpen, CalendarCheck, CalendarDays, Check, ChevronDown, ChevronRight, Download, FlaskConical, GraduationCap, Keyboard, KeyRound, LayoutDashboard, LogOut, Moon, Network, PanelLeftClose, PanelLeftOpen, RefreshCw, BookOpenCheck, Search, Star, Sun, X } from '@lucide/vue'
import { apiError, learningApi } from './api/client'
import type { CheckinSummary } from './api/types'
import { resetAdminUnresolvedCount, useAdminUnresolvedCount } from './composables/useAdminUnresolvedCount'
import { resetCheckinState, useCheckinState } from './composables/useCheckinState'
import { resolveTodayMonthKey } from './domain/checkinCalendar'
import { resetLearningMetrics, useLearningMetrics } from './composables/useLearningMetrics'
import { useSystemStatus } from './composables/useSystemStatus'
import { useTeacherReplyNotifications } from './composables/useTeacherReplyNotifications'
import { useTheme } from './composables/useTheme'
import { statusLabel, statusTone } from './domain/systemStatus'
import { resetSession, useSession } from './state/session'
import {
  ADMIN_SECTIONS,
  STUDENT_SECTIONS,
  findAdminGroupByPath,
  findGroupByPath,
  isNavSubItemActive,
  resolveItemQuery,
  resolveSubItemTo,
  type SectionItem,
} from './domain/navigation'
import BackToTopCapsule from './components/BackToTopCapsule.vue'
import ChangePasswordDialog from './components/ChangePasswordDialog.vue'
import ConfirmDialog from './components/ConfirmDialog.vue'
import CheckinCalendarModal from './components/CheckinCalendarModal.vue'
import CommandPalette from './components/CommandPalette.vue'
import ContentSkeleton, { type SkeletonVariant } from './components/ContentSkeleton.vue'
import FocusTimerFloatingWidget from './components/FocusTimerFloatingWidget.vue'
import GlobalSelectOverlay from './components/GlobalSelectOverlay.vue'
import HoverMenu from './components/HoverMenu.vue'
import KeyboardShortcutsModal from './components/KeyboardShortcutsModal.vue'
import { clearRouteLoadError, routeLoadError } from './router'
import { resetFocusTimer, useFocusTimer } from './composables/useFocusTimer'
import { registerGlobalUnsavedConfirm } from './composables/useUnsavedChanges'
import { prefetchRoute, prefetchRoutes } from './domain/routePrefetch'
import { isEditableShortcutContext } from './domain/shortcuts'
import { vSquashTrack } from './directives/vSquashTrack'
import { vFloatingDock } from './directives/vFloatingDock'

const router = useRouter()
const route = useRoute()
const session = useSession()
const loggingOut = ref(false)
const userMenuOpen = ref(false)
const showChangePassword = ref(false)
const commandPaletteOpen = ref(false)
const shortcutsHelpOpen = ref(false)
const unsavedConfirmOpen = ref(false)
const unsavedConfirmMessage = ref('')
let unsavedConfirmResolver: ((ok: boolean) => void) | null = null

function requestGlobalUnsavedConfirm(message: string): Promise<boolean> {
  if (unsavedConfirmResolver) {
    unsavedConfirmResolver(false)
    unsavedConfirmResolver = null
  }
  unsavedConfirmMessage.value = message
  unsavedConfirmOpen.value = true
  return new Promise<boolean>((resolve) => {
    unsavedConfirmResolver = resolve
  })
}

function resolveGlobalUnsavedConfirm(ok: boolean) {
  unsavedConfirmOpen.value = false
  const resolver = unsavedConfirmResolver
  unsavedConfirmResolver = null
  resolver?.(ok)
}
interface BeforeInstallPromptEvent extends Event {
  prompt: () => Promise<void>
  userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }>
}
const installPromptEvent = ref<BeforeInstallPromptEvent | null>(null)
function onBeforeInstallPrompt(event: Event) {
  event.preventDefault()
  installPromptEvent.value = event as BeforeInstallPromptEvent
}
function onAppInstalled() {
  installPromptEvent.value = null
}
async function installDesktopApp() {
  const promptEvt = installPromptEvent.value
  if (!promptEvt) return
  installPromptEvent.value = null
  try {
    await promptEvt.prompt()
    await promptEvt.userChoice
  } catch {
    // 忽略用户取消或浏览器拒绝安装异常
  }
}
const { isDark, toggleTheme } = useTheme()
const teacherNotifications = useTeacherReplyNotifications()
const isAdmin = computed(() => session.user.value?.role === 'ADMIN')
const isStudent = computed(() => session.user.value?.role === 'STUDENT')

function openTeacherReplyFromToast(questionId: number) {
  teacherNotifications.dismissToast()
  void router.push({
    path: '/tutor',
    query: { activity: 'teacher', questionId: String(questionId) },
  })
}
const activePath = computed(() => route.path)
const normalizedActivePath = computed(() => activePath.value.replace(/\/+$/, ''))
const checkin = useCheckinState()
const checkinModalOpen = ref(false)
const checkinTriggerRef = ref<HTMLButtonElement | null>(null)
const checkinModalMonthSummary = ref<CheckinSummary | null>(null)
const checkinModalMonthLoading = ref(false)
const checkinModalMonthError = ref('')
let checkinModalMonthSeq = 0
const showCheckinTrigger = computed(() => isStudent.value && normalizedActivePath.value !== '/experiment-run')
const displayedCheckinModalSummary = computed(() => checkinModalMonthSummary.value ?? checkin.summary.value)
const displayedCheckinModalLoading = computed(() => checkinModalMonthLoading.value || checkin.loading.value)
const displayedCheckinModalError = computed(() => checkinModalMonthError.value || checkin.error.value)
const checkinChecked = computed(() => Boolean(checkin.summary.value?.checkedInToday))
const checkinQualified = computed(() => Boolean(checkin.summary.value?.qualifiedToday))
const checkinStreakText = computed(() => `${checkin.summary.value?.currentStreak ?? 0}天`)
const checkinTitle = computed(() => {
  if (checkinQualified.value) return `今日已签到并点亮金星 · 已连续 ${checkinStreakText.value}`
  if (checkinChecked.value) return `今日已签到 · 已连续 ${checkinStreakText.value}`
  return '每日签到（今日未签到）'
})
const checkinAriaLabel = computed(() => {
  if (checkinQualified.value) return `打开每日签到与学习日历（今日已签到，金星达成，连续 ${checkinStreakText.value}）`
  if (checkinChecked.value) return `打开每日签到与学习日历（今日已签到，连续 ${checkinStreakText.value}）`
  return '打开每日签到与学习日历（今日未签到）'
})
function clearCheckinModalMonthState() {
  checkinModalMonthSeq++
  checkinModalMonthSummary.value = null
  checkinModalMonthLoading.value = false
  checkinModalMonthError.value = ''
}
async function handleCheckinModalChangeMonth(month: string) {
  const todayMonth = checkin.summary.value ? resolveTodayMonthKey(checkin.summary.value) : ''
  if (todayMonth && month === todayMonth) {
    clearCheckinModalMonthState()
    return
  }
  const seq = ++checkinModalMonthSeq
  checkinModalMonthLoading.value = true
  checkinModalMonthError.value = ''
  try {
    const data = await checkin.fetchMonthSummary(month)
    if (seq !== checkinModalMonthSeq || !data) return
    checkinModalMonthSummary.value = data
  } catch (cause) {
    if (seq !== checkinModalMonthSeq) return
    checkinModalMonthError.value = apiError(cause, '历史月份签到记录加载失败，请稍后重试')
  } finally {
    if (seq === checkinModalMonthSeq) {
      checkinModalMonthLoading.value = false
    }
  }
}
async function handleCheckinModalSubmit() {
  const res = await checkin.checkInToday()
  if (res) {
    clearCheckinModalMonthState()
  }
}
function toggleCheckinModal() {
  if (!showCheckinTrigger.value) return
  const next = !checkinModalOpen.value
  checkinModalOpen.value = next
  if (next) {
    hoveredGroupId.value = null
    breadcrumbMenuOpen.value = false
    userMenuOpen.value = false
    healthOpen.value = false
    if (!checkin.summary.value && !checkin.loading.value) {
      void checkin.refresh()
    }
  } else {
    clearCheckinModalMonthState()
    void nextTick(() => checkinTriggerRef.value?.focus())
  }
}
function closeCheckinModal() {
  const wasOpen = checkinModalOpen.value
  checkinModalOpen.value = false
  clearCheckinModalMonthState()
  if (wasOpen && showCheckinTrigger.value) {
    void nextTick(() => checkinTriggerRef.value?.focus())
  }
}
const focusTimer = useFocusTimer()
const focusWidgetDockMode = computed<'none' | 'pill' | 'card'>(() => {
  if (!isStudent.value || activePath.value === '/login') return 'none'
  if (focusTimer.hasVisibleInlineHost.value || !focusTimer.isActiveSession.value) return 'none'
  if (focusTimer.customPosition.value) return 'none'
  return focusTimer.collapsed.value ? 'pill' : 'card'
})
const activeNavPath = computed(() => activePath.value === '/experiments' ? '/admin/experiments' : activePath.value)
const currentStudentGroupId = computed(() => {
  if (!isStudent.value) return null
  return findGroupByPath(activePath.value)
})
const currentAdminGroupId = computed(() => {
  if (!isAdmin.value) return null
  return findAdminGroupByPath(activeNavPath.value)
})
const currentGroupId = computed(() => (isAdmin.value ? currentAdminGroupId.value : currentStudentGroupId.value))

// 主导航栏收缩状态：进入 /tutor 自动收缩为图标轨，支持全站手动切换
const manualSidebarCollapsed = ref<boolean | null>(null)
const isSidebarCollapsed = computed(() => (
  manualSidebarCollapsed.value !== null ? manualSidebarCollapsed.value : activePath.value === '/tutor'
))

function togglePlatformSidebar() {
  manualSidebarCollapsed.value = !isSidebarCollapsed.value
  hoveredGroupId.value = null
}

// 左侧分组展开控制（非折叠态下展示对应二级子菜单）
const expandedGroups = ref<Record<string, boolean>>({})
function isGroupOpen(groupId: string) {
  if (expandedGroups.value[groupId] !== undefined) return expandedGroups.value[groupId]
  return currentGroupId.value === groupId
}

// 收缩态下悬浮弹出二级子菜单浮层
const hoveredGroupId = ref<string | null>(null)
const flyoutPosition = ref<{ top: number; left: number }>({ top: 120, left: 78 })
let flyoutCloseTimer: ReturnType<typeof setTimeout> | null = null

const hoveredGroup = computed(() => {
  if (!hoveredGroupId.value) return null
  return activeNavGroups.value.find(g => g.id === hoveredGroupId.value) || null
})
const hoveredSubItems = computed(() => {
  if (!hoveredGroup.value) return []
  return subItemsOf(hoveredGroup.value.id)
})

function cancelFlyoutClose() {
  if (flyoutCloseTimer) {
    clearTimeout(flyoutCloseTimer)
    flyoutCloseTimer = null
  }
}

function scheduleFlyoutClose() {
  cancelFlyoutClose()
  flyoutCloseTimer = setTimeout(() => {
    hoveredGroupId.value = null
  }, 210)
}

function prefetchGroupRoutes(group: NavGroup) {
  const paths = [group.path, ...subItemsOf(group.id).slice(0, 2).map(sub => sub.path)]
  prefetchRoutes(paths)
}

function openFlyout(groupId: string, event: Event) {
  const group = activeNavGroups.value.find(g => g.id === groupId)
  if (group) prefetchGroupRoutes(group)
  if (!isSidebarCollapsed.value) return
  cancelFlyoutClose()
  const target = event.currentTarget as HTMLElement | null
  if (target && typeof target.getBoundingClientRect === 'function') {
    const rect = target.getBoundingClientRect()
    const viewportH = typeof window !== 'undefined' ? window.innerHeight : 800
    const safeTop = Math.min(Math.max(rect.top, 12), Math.max(12, viewportH - 220))
    flyoutPosition.value = { top: safeTop, left: rect.right + 8 }
  }
  hoveredGroupId.value = groupId
}

function onPrimaryItemClick(item: NavGroup) {
  hoveredGroupId.value = null
  if (!isSidebarCollapsed.value && currentGroupId.value === item.id) {
    const nextOpen = !isGroupOpen(item.id)
    expandedGroups.value = { ...expandedGroups.value, [item.id]: nextOpen }
    if (nextOpen) {
      void nextTick(() => scrollNavGroupToCenter(item.id))
    }
    return
  }
  expandedGroups.value = { ...expandedGroups.value, [item.id]: true }
  const isSamePath = activeNavPath.value === item.path
  void router.push(item.path)
  if (isSamePath) {
    void nextTick(() => scrollNavGroupToCenter(item.id))
  }
}

function onSubItemClick(
  groupId: string,
  navigateFn: (e?: MouseEvent) => Promise<void | unknown>,
  event: MouseEvent,
) {
  void navigateFn(event)
  void nextTick(() => scrollNavGroupToCenter(groupId))
}

function scrollNavGroupToCenter(targetGroupId?: string | null, behaviorOverride?: ScrollBehavior) {
  const nav = primaryNav.value
  if (!nav) return
  const activeItem = nav.querySelector<HTMLElement>('.nav-item.active')
  const groupEl = targetGroupId
    ? nav.querySelector<HTMLElement>(`[data-nav-group-id="${targetGroupId}"]`)
    : activeItem?.closest<HTMLElement>('.nav-group-wrap') ?? null
  const targetEl = groupEl ?? activeItem
  if (!targetEl) return

  const navRect = nav.getBoundingClientRect()
  const targetRect = targetEl.getBoundingClientRect()
  const prefersReduced = typeof window !== 'undefined'
    && typeof window.matchMedia === 'function'
    && window.matchMedia('(prefers-reduced-motion: reduce)').matches
  const behavior: ScrollBehavior = behaviorOverride ?? (prefersReduced ? 'auto' : 'smooth')

  const scrollOptions: ScrollToOptions = {}
  const isVerticalOverflow = nav.scrollHeight > nav.clientHeight + 1
  if (isVerticalOverflow) {
    const paddingTop = 8
    const currentTopOffset = targetRect.top - navRect.top
    const desiredTop = targetRect.height <= navRect.height - paddingTop * 2
      // 整组放得下：平滑垂直居中
      ? nav.scrollTop + currentTopOffset - (navRect.height - targetRect.height) / 2
      // 整组高于可视区：父菜单平滑置顶，优先露出头部与前排子项
      : nav.scrollTop + currentTopOffset - paddingTop
    const maxScrollTop = Math.max(0, nav.scrollHeight - nav.clientHeight)
    const clampedTop = Math.min(Math.max(0, desiredTop), maxScrollTop)
    if (Math.abs(clampedTop - nav.scrollTop) > 1) {
      scrollOptions.top = clampedTop
    }
  }

  const isHorizontalOverflow = nav.scrollWidth > nav.clientWidth + 1
  if (isHorizontalOverflow && activeItem) {
    const activeRect = activeItem.getBoundingClientRect()
    const currentLeftOffset = activeRect.left - navRect.left
    const desiredLeft = nav.scrollLeft + currentLeftOffset - (navRect.width - activeRect.width) / 2
    const maxScrollLeft = Math.max(0, nav.scrollWidth - nav.clientWidth)
    const clampedLeft = Math.min(Math.max(0, desiredLeft), maxScrollLeft)
    if (Math.abs(clampedLeft - nav.scrollLeft) > 1) {
      scrollOptions.left = clampedLeft
    }
  }

  if (scrollOptions.top === undefined && scrollOptions.left === undefined) return
  if (typeof nav.scrollTo === 'function') {
    nav.scrollTo({ ...scrollOptions, behavior })
  } else {
    // 兼容 jsdom 等无 scrollTo 实现的运行环境
    if (scrollOptions.top !== undefined) nav.scrollTop = scrollOptions.top
    if (scrollOptions.left !== undefined) nav.scrollLeft = scrollOptions.left
  }
}

const { overview, dueReviewCount, dueFlashcardCount, reload } = useLearningMetrics(computed(() => session.user.value?.role))
const { adminUnresolvedCount, reload: reloadAdminUnresolvedCount } = useAdminUnresolvedCount(computed(() => session.user.value?.role))
const wrongPendingCount = computed(() => Math.max(0, Number(overview.value?.wrongCount || 0)))
const reviewDuePendingCount = computed(() => Math.max(0, Number(dueReviewCount?.value || 0)))
const flashcardDuePendingCount = computed(() => Math.max(0, Number(dueFlashcardCount?.value || 0)))
const practicePendingCount = computed(() => (
  wrongPendingCount.value + reviewDuePendingCount.value + flashcardDuePendingCount.value
))
const userRole = computed(() => session.user.value?.role)
const { status: systemStatus, loading: statusLoading, error: statusError, reload: reloadStatus, reset: resetStatus } = useSystemStatus(userRole)
const healthOpen = ref(false)
const healthWrapRef = ref<HTMLElement | null>(null)
const primaryNav = ref<HTMLElement | null>(null)
const userName = computed(() => session.user.value?.displayName || session.user.value?.username || (session.loading.value ? '正在确认账户' : '账户未确认'))
const avatar = computed(() => Array.from(session.user.value?.displayName || session.user.value?.username || '')[0] || '·')
const homePath = computed(() => isAdmin.value ? '/teaching-dashboard' : '/dashboard')
const roleNotice = computed(() => route.query.notice === 'admin' ? '当前为管理员视图，不包含学生个人学习记录。' : route.query.notice === 'student' ? '当前为学生视图，管理功能仅对管理员开放。' : '')
const titles: Record<string, string> = { '/': '学习空间', '/dashboard': '学习概览', '/courses': '课程阅读', '/notes': '笔记与收藏', '/knowledge': '知识图谱', '/mastery-map': '掌握图谱', '/tutor': 'AI 学习助教', '/practice': '课程练习', '/adaptive-practice': '专项练习', '/wrong-book': '错题整理', '/review': '到期复习', '/flashcards': '概念闪卡', '/study-plan': '每日计划', '/micro-lessons': '证据微课', '/evaluation': '学习评估', '/learning-report': '学习报告', '/recommendations': '为我推荐', '/experiment-tasks': '实验任务', '/experiment-run': '实验运行', '/guide': '使用文档', '/teaching-dashboard': '教学总览', '/admin/content': '内容与题库中心', '/admin/experiments': '实验与评价中心', '/admin/users': '用户管理' }

interface NavGroup {
  id: string
  path: string
  label: string
  icon: any
  subRoutes: string[]
}

const studentNavGroups: NavGroup[] = [
  { id: 'overview', path: '/dashboard', label: '概览与课程', icon: LayoutDashboard, subRoutes: ['/dashboard', '/courses', '/notes'] },
  { id: 'graph-tutor', path: '/knowledge', label: '图谱与助教', icon: Network, subRoutes: ['/knowledge', '/mastery-map', '/tutor', '/micro-lessons'] },
  { id: 'practice', path: '/practice', label: '练习与复习', icon: BookOpenCheck, subRoutes: ['/practice', '/adaptive-practice', '/wrong-book', '/review', '/flashcards'] },
  { id: 'plan', path: '/study-plan', label: '计划与推荐', icon: CalendarCheck, subRoutes: ['/study-plan', '/recommendations'] },
  { id: 'experiment', path: '/experiment-tasks', label: '实验与评估', icon: FlaskConical, subRoutes: ['/experiment-tasks', '/evaluation', '/learning-report'] },
]

const adminNavGroups: NavGroup[] = [
  { id: 'admin-teaching', path: '/teaching-dashboard', label: '教学与用户', icon: BarChart3, subRoutes: ['/teaching-dashboard', '/admin/users'] },
  { id: 'admin-content', path: '/admin/content', label: '内容与题库中心', icon: BookOpenCheck, subRoutes: ['/admin/content'] },
  { id: 'admin-experiments', path: '/admin/experiments', label: '实验与评价中心', icon: FlaskConical, subRoutes: ['/admin/experiments', '/experiments'] },
]

const activeNavGroups = computed(() => (isAdmin.value ? adminNavGroups : studentNavGroups))
const activeSectionsMap = computed(() => (isAdmin.value ? ADMIN_SECTIONS : STUDENT_SECTIONS))

function subItemsOf(groupId: string): SectionItem[] {
  return activeSectionsMap.value[groupId] || []
}

function subItemKey(item: SectionItem) {
  return item.query?.tab ? `${item.path}?tab=${item.query.tab}` : item.path
}

function isSubItemActive(item: SectionItem) {
  return isNavSubItemActive(item, activeNavPath.value, route.query)
}

function subItemBadgeKey(item: SectionItem): string {
  const pathKey = item.path.slice(1)
  if (item.path === '/admin/content' && item.query?.tab) {
    return `admin-content-${item.query.tab}`
  }
  return item.query?.tab ? `${pathKey.replace(/\//g, '-')}-${item.query.tab}` : pathKey
}

function subItemPendingCount(item: SectionItem): number {
  if (isAdmin.value) {
    if (item.path === '/admin/content' && item.query?.tab === 'unresolved') {
      return adminUnresolvedCount.value
    }
    return 0
  }
  if (item.path === '/wrong-book') return wrongPendingCount.value
  if (item.path === '/review') return reviewDuePendingCount.value
  if (item.path === '/flashcards') return flashcardDuePendingCount.value
  return 0
}

const adminContentPendingCount = computed(() => (isAdmin.value ? adminUnresolvedCount.value : 0))

function formatNavCount(count: number): string {
  return count > 99 ? '99+' : String(count)
}

// 顶栏面包屑与当前菜单项同步及快捷切页控制
const breadcrumbMenuOpen = ref(false)
const activeNavGroup = computed<NavGroup | null>(() => {
  const matched = activeNavGroups.value.find(item => item.subRoutes.includes(activeNavPath.value))
  if (matched) return matched
  if (!isAdmin.value && activeNavPath.value === '/experiment-run') {
    return studentNavGroups.find(item => item.id === 'experiment') || null
  }
  return null
})
const breadcrumbGroup = computed(() => {
  const group = activeNavGroup.value
  if (!group) return isAdmin.value ? { label: '管理工作台', to: { path: '/teaching-dashboard' } } : null
  const entryQuery = isAdmin.value ? undefined : resolveItemQuery(group.path, route.query)
  return { label: group.label, to: entryQuery ? { path: group.path, query: entryQuery } : { path: group.path } }
})
const breadcrumbSiblings = computed(() => {
  const group = activeNavGroup.value
  if (!group) return []
  return subItemsOf(group.id).map(item => ({
    key: subItemKey(item),
    path: item.path,
    label: item.label,
    active: isSubItemActive(item),
    to: resolveSubItemTo(item, route.query),
    pendingCount: subItemPendingCount(item),
  }))
})
const breadcrumbCurrentLabel = computed(() => {
  const matched = breadcrumbSiblings.value.find(item => item.active)
  if (matched) return matched.label
  return titles[activeNavPath.value] || titles[route.path] || (isAdmin.value ? '管理工作台' : '学习空间')
})
const showBreadcrumbSubSegment = computed(() => (
  Boolean(breadcrumbGroup.value || breadcrumbSiblings.value.length || activePath.value !== '/')
))
const routeSkeletonVariant = computed<SkeletonVariant>(() => {
  const path = activeNavPath.value
  if (path === '/' || path === '/dashboard' || path === '/learning-report' || path === '/evaluation') return 'report'
  if (path === '/teaching-dashboard') return 'teaching-dashboard'
  if (path === '/courses') return 'reading'
  if (path === '/notes') return 'notes'
  if (path === '/micro-lessons') return 'lesson'
  if (path === '/knowledge') return 'graph-canvas'
  if (path === '/mastery-map') return 'graph-mastery'
  if (path === '/practice' || path === '/adaptive-practice') return 'graph-quiz'
  if (path === '/review' || path === '/flashcards') return 'flashcard'
  if (path === '/recommendations') return 'deck'
  if (
    path === '/wrong-book'
    || path === '/study-plan'
    || path === '/experiment-tasks'
    || path === '/admin/users'
    || path === '/admin/content'
    || path === '/admin/experiments'
  ) {
    return 'list'
  }
  return 'cards'
})
function retryRouteLoad() {
  clearRouteLoadError()
  try {
    sessionStorage.removeItem('slp:router-chunk-reload')
  } catch {
    // 忽略隐私模式存储异常
  }
  if (typeof window !== 'undefined') {
    try {
      window.location.reload()
    } catch {
      void router.replace(route.fullPath || homePath.value)
    }
  }
}
function onBreadcrumbMenuOpen() {
  healthOpen.value = false
  userMenuOpen.value = false
  prefetchRoutes(breadcrumbSiblings.value.map(item => item.path))
}
function toggleHealthMenu() {
  if (!isAdmin.value) {
    healthOpen.value = false
    return
  }
  const next = !healthOpen.value
  healthOpen.value = next
  if (next) {
    userMenuOpen.value = false
    breadcrumbMenuOpen.value = false
  }
}
function onUserMenuOpen() {
  healthOpen.value = false
  breadcrumbMenuOpen.value = false
}
const healthTone = computed(() => statusTone(systemStatus.value?.overallStatus || 'NOT_CHECKED'))
const healthLabel = computed(() => statusLabel(systemStatus.value?.overallStatus || 'NOT_CHECKED'))
const healthIssues = computed(() => systemStatus.value?.dependencies.filter(item => item.status !== 'UP') || [])
const healthCheckedAt = computed(() => systemStatus.value ? new Intl.DateTimeFormat('zh-CN', { hour: '2-digit', minute: '2-digit' }).format(new Date(systemStatus.value.checkedAt)) : '尚未检查')
function ensureActiveSection() {
  if (currentGroupId.value) {
    expandedGroups.value = { ...expandedGroups.value, [currentGroupId.value]: true }
  }
}
function refreshShell(background = false) {
  if (route.path === '/login') {
    checkinModalOpen.value = false
    clearCheckinModalMonthState()
    resetSession()
    resetLearningMetrics()
    resetAdminUnresolvedCount()
    resetFocusTimer()
    resetCheckinState()
    resetStatus?.()
    teacherNotifications.reset?.()
    return
  }
  const opts = { force: !background }
  void session.refresh(opts)
  void reload(opts)
  void reloadAdminUnresolvedCount(opts)
  if (isAdmin.value) {
    void reloadStatus(opts)
  } else {
    healthOpen.value = false
  }
}
function onStorage(event: StorageEvent) {
  if (event.key === null || event.key === 'slp-access-token' || event.key === 'slp-user-role' || event.key === 'slp-user-id') {
    refreshShell(false)
  }
}
function onSessionChanged() {
  clearCheckinModalMonthState()
  refreshShell(false)
}
async function logout() {
  if (loggingOut.value) return
  loggingOut.value = true
  const refreshToken = localStorage.getItem('slp-refresh-token')
  const accessToken = localStorage.getItem('slp-access-token')
  try {
    if (refreshToken || accessToken) await learningApi.logout(refreshToken || '')
  } catch { /* Clear local credentials even when server sign-out is unavailable. */ }
  finally {
    localStorage.removeItem('slp-access-token')
    localStorage.removeItem('slp-refresh-token')
    localStorage.removeItem('slp-user-name')
    localStorage.removeItem('slp-user-role')
    localStorage.removeItem('slp-user-id')
    try {
      for (let i = sessionStorage.length - 1; i >= 0; i--) {
        const key = sessionStorage.key(i)
        if (key && key.startsWith('slp:feynman-')) {
          sessionStorage.removeItem(key)
        }
      }
    } catch { /* Ignore sessionStorage errors */ }
    if (typeof teacherNotifications.reset === 'function') {
      teacherNotifications.reset()
    } else {
      teacherNotifications.stop()
      teacherNotifications.dismissToast()
    }
    checkinModalOpen.value = false
    clearCheckinModalMonthState()
    resetSession()
    resetLearningMetrics()
    resetAdminUnresolvedCount()
    resetFocusTimer()
    resetCheckinState()
    resetStatus?.()
    window.dispatchEvent(new Event('session:changed'))
    loggingOut.value = false
    void router.replace('/login')
  }
}
watch(() => route.path, (newPath, oldPath) => {
  hoveredGroupId.value = null
  if (newPath === '/tutor' || oldPath === '/tutor') {
    manualSidebarCollapsed.value = null
  }
})
watch([() => route.path, breadcrumbCurrentLabel], ([path, label]) => {
  if (typeof document === 'undefined') return
  const pageTitle = path === '/login' ? '登录' : (label || '学习空间')
  document.title = `${pageTitle} · 知序学习平台`
}, { immediate: true })
watch(() => route.fullPath, () => {
  userMenuOpen.value = false
  healthOpen.value = false
  breadcrumbMenuOpen.value = false
  refreshShell(true)
  ensureActiveSection()
}, { immediate: true })
watch(() => session.user.value?.id, (nextId, prevId) => {
  if (prevId !== undefined && nextId !== prevId) {
    checkinModalOpen.value = false
    clearCheckinModalMonthState()
    teacherNotifications.reset?.()
    resetFocusTimer()
    resetCheckinState()
    if (nextId != null && showCheckinTrigger.value && activePath.value !== '/login') {
      void checkin.refresh()
    }
  }
})
watch([isStudent, activePath], ([student, path]) => {
  const normalized = path.replace(/\/+$/, '')
  if (student && path !== '/login') {
    teacherNotifications.start()
  } else {
    teacherNotifications.stop()
  }
  if (!student || path === '/login' || normalized === '/experiment-run') {
    checkinModalOpen.value = false
    clearCheckinModalMonthState()
  } else if (!checkin.summary.value && !checkin.loading.value) {
    void checkin.refresh()
  }
}, { immediate: true })
watch([primaryNav, activeNavPath, () => route.query.tab], () => {
  scrollNavGroupToCenter(currentGroupId.value)
}, { flush: 'post' })
watch(() => route.query.entity, (entity) => {
  if (typeof entity === 'string' && route.path === '/knowledge') window.dispatchEvent(new CustomEvent('knowledge:select', { detail: entity }))
})
function onGlobalKeydown(event: KeyboardEvent) {
  if (!event.isComposing && (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
    if (activePath.value === '/login') return
    event.preventDefault()
    shortcutsHelpOpen.value = false
    commandPaletteOpen.value = !commandPaletteOpen.value
    if (commandPaletteOpen.value) {
      checkinModalOpen.value = false
      clearCheckinModalMonthState()
      hoveredGroupId.value = null
      breadcrumbMenuOpen.value = false
      userMenuOpen.value = false
      healthOpen.value = false
    }
    return
  }
  if (event.key === '?' && !isEditableShortcutContext(event)) {
    if (activePath.value === '/login' || commandPaletteOpen.value || showChangePassword.value) return
    event.preventDefault()
    shortcutsHelpOpen.value = !shortcutsHelpOpen.value
    if (shortcutsHelpOpen.value) {
      checkinModalOpen.value = false
      clearCheckinModalMonthState()
      hoveredGroupId.value = null
      breadcrumbMenuOpen.value = false
      userMenuOpen.value = false
      healthOpen.value = false
    }
    return
  }
  if (event.key === 'Escape') {
    hoveredGroupId.value = null
    breadcrumbMenuOpen.value = false
    userMenuOpen.value = false
    healthOpen.value = false
  }
}
function onGlobalOutsideInteract(event: Event) {
  const target = event.target as Node | null
  const menus: Array<[Ref<boolean>, Ref<HTMLElement | null>]> = [
    [healthOpen, healthWrapRef],
  ]
  for (const [open, container] of menus) {
    if (open.value && (!container.value || !target || !container.value.contains(target))) {
      open.value = false
    }
  }
}
onMounted(() => {
  registerGlobalUnsavedConfirm(requestGlobalUnsavedConfirm)
  if (showCheckinTrigger.value && activePath.value !== '/login' && !checkin.summary.value && !checkin.loading.value) {
    void checkin.refresh()
  }
  window.addEventListener('storage', onStorage)
  window.addEventListener('session:changed', onSessionChanged)
  window.addEventListener('keydown', onGlobalKeydown)
  window.addEventListener('pointerdown', onGlobalOutsideInteract, true)
  window.addEventListener('click', onGlobalOutsideInteract, true)
  window.addEventListener('beforeinstallprompt', onBeforeInstallPrompt)
  window.addEventListener('appinstalled', onAppInstalled)
})
onBeforeUnmount(() => {
  registerGlobalUnsavedConfirm(null)
  resolveGlobalUnsavedConfirm(false)
  cancelFlyoutClose()
  teacherNotifications.stop()
  window.removeEventListener('storage', onStorage)
  window.removeEventListener('session:changed', onSessionChanged)
  window.removeEventListener('keydown', onGlobalKeydown)
  window.removeEventListener('pointerdown', onGlobalOutsideInteract, true)
  window.removeEventListener('click', onGlobalOutsideInteract, true)
  window.removeEventListener('beforeinstallprompt', onBeforeInstallPrompt)
  window.removeEventListener('appinstalled', onAppInstalled)
})
function onRouteBeforeEnter() {
  if (!route.hash && typeof window !== 'undefined' && !/jsdom/i.test(navigator.userAgent || '')) {
    try {
      window.scrollTo?.({ top: 0, left: 0, behavior: 'instant' })
    } catch {
      window.scrollTo?.(0, 0)
    }
  }
}
const currentYear = new Date().getFullYear()
</script>

<template>
  <div v-if="activePath !== '/login'" class="app-shell" :class="{ 'is-sidebar-collapsed': isSidebarCollapsed }">
    <a class="skip-to-main" href="#main-content">跳转到主内容</a>
    <aside class="sidebar">
      <a class="brand" :href="homePath" @mouseenter="prefetchRoute(homePath)" @focus="prefetchRoute(homePath)" @click.prevent="router.push(homePath)"><span class="brand-mark"><GraduationCap :size="21" /></span><span><strong>知序</strong><small>{{ isAdmin ? '管理工作台' : '学习平台' }}</small></span></a>
      <nav ref="primaryNav" class="primary-nav" :aria-label="isAdmin ? '管理员主导航' : '学生主导航'">
        <div class="nav-group">
          <div
            v-squash-track="{ itemSelector: '.nav-item', variant: 'nav-primary' }"
            v-floating-dock="{
              itemSelector: '.nav-item',
              variant: 'menu',
              axis: 'auto',
              labelSelector: isSidebarCollapsed ? false : '.dock-label',
              maxScale: isSidebarCollapsed ? 1.14 : 1.045,
              maxLiftPx: 2,
              radiusPx: 118,
              maxMarginBonusPx: isSidebarCollapsed ? 4 : 3,
              maxTotalExpandPx: 12,
              maxCrossExpandPx: isSidebarCollapsed ? 8 : 10,
              singleRowScroll: false,
            }"
            class="nav-group-items sidebar-nav-enter"
          >
            <div
              v-for="(item, navIdx) in activeNavGroups"
              :key="item.id"
              :data-nav-group-id="item.id"
              class="nav-group-wrap"
              :style="{ '--nav-index': navIdx }"
            >
              <button
                class="nav-item"
                :class="{ active: item.subRoutes.includes(activeNavPath) }"
                :aria-current="item.subRoutes.includes(activeNavPath) ? 'page' : undefined"
                :aria-label="item.label"
                :aria-expanded="!isSidebarCollapsed ? isGroupOpen(item.id) : hoveredGroupId === item.id"
                :title="isSidebarCollapsed ? undefined : item.label"
                @mouseenter="openFlyout(item.id, $event)"
                @mouseleave="scheduleFlyoutClose"
                @focusin="openFlyout(item.id, $event)"
                @click="onPrimaryItemClick(item)"
              >
                <component :is="item.icon" :size="18" :stroke-width="1.8" />
                <span class="dock-label">{{ item.label }}</span>
                <em
                  v-if="!isAdmin && item.id === 'practice' && practicePendingCount > 0"
                  class="nav-count"
                  data-testid="nav-group-count-practice"
                  :aria-label="`待处理练习与复习 ${practicePendingCount} 项`"
                >{{ formatNavCount(practicePendingCount) }}</em>
                <em
                  v-else-if="isAdmin && item.id === 'admin-content' && adminContentPendingCount > 0"
                  class="nav-count"
                  data-testid="nav-group-count-admin-content"
                  :aria-label="`待处理学生答疑 ${adminContentPendingCount} 项`"
                >{{ formatNavCount(adminContentPendingCount) }}</em>
              </button>
              <div
                v-if="!isSidebarCollapsed && isGroupOpen(item.id)"
                v-squash-track="{ itemSelector: '.nav-subitem', variant: 'nav-sub' }"
                v-floating-dock="{
                  itemSelector: '.nav-subitem',
                  variant: 'menu',
                  axis: 'y',
                  maxScale: 1.045,
                  maxLiftPx: 1.5,
                  radiusPx: 96,
                  maxMarginBonusPx: 2.5,
                  maxTotalExpandPx: 10,
                  maxCrossExpandPx: 8,
                  singleRowScroll: false,
                }"
                class="nav-sublist"
                :aria-label="`${item.label}子菜单`"
              >
                <RouterLink
                  v-for="sub in subItemsOf(item.id)"
                  :key="subItemKey(sub)"
                  custom
                  :to="resolveSubItemTo(sub, route.query)"
                  v-slot="{ href, navigate }"
                >
                  <a
                    :href="href"
                    class="nav-subitem"
                    :class="{ active: isSubItemActive(sub) }"
                    :aria-current="isSubItemActive(sub) ? 'page' : undefined"
                    @mouseenter="prefetchRoute(sub.path)"
                    @focus="prefetchRoute(sub.path)"
                    @click="onSubItemClick(item.id, navigate, $event)"
                  >
                    <span class="dock-label">{{ sub.label }}</span>
                    <em
                      v-if="subItemPendingCount(sub) > 0"
                      class="nav-sub-count"
                      :data-testid="`nav-sub-count-${subItemBadgeKey(sub)}`"
                      :aria-label="`${sub.label}待处理 ${subItemPendingCount(sub)} 项`"
                    >{{ formatNavCount(subItemPendingCount(sub)) }}</em>
                  </a>
                </RouterLink>
              </div>
            </div>
          </div>
        </div>
      </nav>
      <div class="sidebar-bottom"><small class="sidebar-version">知序学习平台 · {{ currentYear }}</small></div>
    </aside>
    <main class="main-area">
      <header class="topbar">
        <div class="topbar-left">
          <button
            type="button"
            class="sidebar-toggle-btn"
            data-testid="sidebar-collapse-toggle"
            :title="isSidebarCollapsed ? '展开左侧主导航' : '收起左侧主导航'"
            :aria-label="isSidebarCollapsed ? '展开左侧主导航' : '收起左侧主导航'"
            @click="togglePlatformSidebar"
          >
            <PanelLeftOpen v-if="isSidebarCollapsed" :size="16" />
            <PanelLeftClose v-else :size="16" />
          </button>
          <span class="topbar-divider" aria-hidden="true"></span>
          <nav class="breadcrumb" aria-label="页面导航路径">
            <RouterLink
              class="breadcrumb-link breadcrumb-root"
              :to="homePath"
              @mouseenter="prefetchRoute(homePath)"
              @focus="prefetchRoute(homePath)"
            >
              {{ isAdmin ? '管理空间' : '学习空间' }}
            </RouterLink>
            <i v-if="breadcrumbGroup" class="breadcrumb-root-sep" aria-hidden="true">/</i>
            <RouterLink
              v-if="breadcrumbGroup"
              class="breadcrumb-link"
              :to="breadcrumbGroup.to"
              @mouseenter="prefetchRoute(breadcrumbGroup.to.path)"
              @focus="prefetchRoute(breadcrumbGroup.to.path)"
            >
              {{ breadcrumbGroup.label }}
            </RouterLink>
            <i v-if="showBreadcrumbSubSegment" aria-hidden="true">/</i>
            <HoverMenu
              v-if="breadcrumbSiblings.length"
              v-model:open="breadcrumbMenuOpen"
              class="breadcrumb-switcher"
              align="start"
              menu-class="breadcrumb-menu"
              menu-label="切换页面"
              menu-test-id="breadcrumb-menu"
              :menu-squash="{ itemSelector: '.breadcrumb-menu-item', trackHover: true, variant: 'menu', durationMs: 280 }"
              :open-delay="100"
              :close-delay="210"
              @open="onBreadcrumbMenuOpen"
            >
              <template #trigger="{ isOpen, toggle, onTriggerKeydown }">
                <button
                  type="button"
                  class="breadcrumb-current-btn"
                  data-testid="breadcrumb-page-switcher"
                  :aria-expanded="isOpen"
                  aria-haspopup="menu"
                  title="切换当前分组下的页面"
                  @mouseenter="prefetchRoutes(breadcrumbSiblings.map(item => item.path))"
                  @click="toggle()"
                  @keydown="onTriggerKeydown"
                >
                  <span>{{ breadcrumbCurrentLabel }}</span>
                  <ChevronDown :size="13" aria-hidden="true" />
                </button>
              </template>
              <template #default="{ close }">
                <RouterLink
                  v-for="item in breadcrumbSiblings"
                  :key="item.key"
                  custom
                  :to="item.to"
                  v-slot="{ href, navigate }"
                >
                  <a
                    :href="href"
                    class="breadcrumb-menu-item"
                    :class="{ active: item.active }"
                    :aria-current="item.active ? 'page' : undefined"
                    role="menuitem"
                    @mouseenter="prefetchRoute(item.path)"
                    @focus="prefetchRoute(item.path)"
                    @click="close(); void navigate($event)"
                  >
                    <span>{{ item.label }}</span>
                    <span v-if="item.pendingCount > 0 || item.active" class="nav-flyout-meta">
                      <em
                        v-if="item.pendingCount > 0"
                        class="nav-sub-count"
                        :aria-label="`${item.label}待处理 ${item.pendingCount} 项`"
                      >{{ formatNavCount(item.pendingCount) }}</em>
                      <Check v-if="item.active" :size="13" aria-hidden="true" />
                    </span>
                  </a>
                </RouterLink>
              </template>
            </HoverMenu>
            <strong v-else-if="showBreadcrumbSubSegment">{{ breadcrumbCurrentLabel }}</strong>
          </nav>
        </div>

        <div class="topbar-actions">
          <button
            type="button"
            class="cmd-k-trigger"
            data-testid="command-palette-trigger"
            title="快速搜索与命令跳转 (Ctrl+K)"
            aria-label="打开全局快速检索 (Ctrl+K)"
            @click="commandPaletteOpen = true"
          >
            <Search :size="14" aria-hidden="true" />
            <span class="cmd-k-label">快速检索</span>
            <kbd class="cmd-k-kbd">Ctrl K</kbd>
          </button>
          <button
            v-if="showCheckinTrigger"
            ref="checkinTriggerRef"
            type="button"
            class="checkin-trigger"
            :class="{ 'is-qualified': checkinQualified, 'is-checked': checkinChecked && !checkinQualified }"
            data-testid="topbar-checkin-trigger"
            :title="checkinTitle"
            :aria-label="checkinAriaLabel"
            aria-haspopup="dialog"
            :aria-expanded="checkinModalOpen"
            @click="toggleCheckinModal"
          >
            <CalendarCheck v-if="checkinChecked" :size="14" class="checkin-icon" aria-hidden="true" />
            <CalendarDays v-else :size="14" class="checkin-icon" aria-hidden="true" />
            <span class="checkin-trigger-label">签到</span>
            <span v-if="checkinQualified" class="checkin-badge is-qualified">
              <Star :size="12" aria-hidden="true" />{{ checkinStreakText }}
            </span>
            <span v-else-if="checkinChecked" class="checkin-badge is-checked">{{ checkinStreakText }}</span>
            <span v-else class="checkin-dot" aria-hidden="true"></span>
          </button>
          <button
            v-if="isStudent"
            type="button"
            class="guide-trigger"
            :class="{ active: activePath === '/guide' }"
            data-testid="topbar-student-guide"
            title="查看学生端平台使用文档"
            aria-label="打开学生端平台使用文档"
            @mouseenter="prefetchRoute('/guide')"
            @focus="prefetchRoute('/guide')"
            @click="router.push('/guide')"
          >
            <BookOpen :size="14" aria-hidden="true" />
            <span class="guide-trigger-label">使用文档</span>
          </button>
          <div v-if="isAdmin" ref="healthWrapRef" class="system-status-wrap">
            <button
              class="system-status-button"
              :class="'tone-' + healthTone"
              :aria-expanded="healthOpen"
              aria-haspopup="dialog"
              title="查看系统依赖状态"
              @click="toggleHealthMenu"
            >
              <Activity :size="15" />
              <span>依赖 {{ healthLabel }}</span>
              <ChevronDown :size="13" />
            </button>
            <div v-if="healthOpen" class="system-status-panel" role="dialog" aria-label="系统依赖状态">
              <div class="system-status-heading">
                <strong>系统依赖状态</strong>
                <button class="icon-button" title="重新检查依赖" aria-label="重新检查系统依赖" :disabled="statusLoading" @click="reloadStatus()">
                  <RefreshCw :size="15" :class="{ spinning: statusLoading }" />
                </button>
              </div>
              <p v-if="statusError" class="system-status-error">{{ statusError }}</p>
              <ul v-if="systemStatus" class="system-status-list">
                <li v-for="item in systemStatus.dependencies" :key="item.key">
                  <span class="system-status-item-name"><i :class="'status-dot tone-' + statusTone(item.status)"></i>{{ item.label }}</span>
                  <strong :class="'tone-text-' + statusTone(item.status)">{{ statusLabel(item.status) }}</strong>
                  <small v-if="item.status !== 'UP'">{{ item.impact }}</small>
                </li>
              </ul>
              <p v-if="systemStatus && !healthIssues.length" class="system-status-ok">课程、题库、错题和推荐依赖均可访问。</p>
              <p class="system-status-foot">最近检查 {{ healthCheckedAt }} · 状态异常时不会影响已加载的本地学习内容。</p>
            </div>
          </div>
          <span class="topbar-actions-divider" aria-hidden="true"></span>
          <button
            type="button"
            class="theme-toggle-btn"
            data-testid="shortcuts-help-trigger"
            title="快捷键速查 (?)"
            aria-label="打开快捷键速查 (?)"
            :aria-expanded="shortcutsHelpOpen"
            @click="shortcutsHelpOpen = true"
          >
            <Keyboard :size="17" aria-hidden="true" />
          </button>
          <button
            type="button"
            class="theme-toggle-btn"
            data-testid="theme-toggle-btn"
            :title="isDark ? '切换到浅色模式' : '切换到深色护眼模式'"
            :aria-label="isDark ? '切换到浅色模式' : '切换到深色护眼模式'"
            :aria-pressed="isDark"
            @click="toggleTheme()"
          >
            <Sun v-if="isDark" :size="17" />
            <Moon v-else :size="17" />
          </button>
          <span v-if="!session.user.value" class="course-status"><i></i>账户待确认</span>
          <HoverMenu
            v-model:open="userMenuOpen"
            class="user-menu-wrap"
            align="end"
            menu-class="user-menu-dropdown"
            menu-label="用户菜单"
            :menu-squash="{ itemSelector: '.user-menu-item', trackHover: true, variant: 'menu', durationMs: 280 }"
            :open-delay="110"
            :close-delay="210"
            :disabled="loggingOut"
            @open="onUserMenuOpen"
          >
            <template #trigger="{ isOpen, toggle, onTriggerKeydown }">
              <button
                class="user-menu"
                :aria-expanded="isOpen"
                aria-haspopup="menu"
                :title="loggingOut ? '正在退出' : '用户菜单'"
                :disabled="loggingOut"
                @click="toggle()"
                @keydown="onTriggerKeydown"
              >
                <span class="avatar">{{ avatar }}</span>
                <span>{{ userName }}</span>
                <ChevronDown :size="14" :class="{ rotated: isOpen }" />
              </button>
            </template>
            <template #default="{ close }">
              <button
                v-if="installPromptEvent"
                class="user-menu-item"
                role="menuitem"
                data-testid="pwa-install-btn"
                @click="close(); installDesktopApp()"
              >
                <Download :size="15" />
                <span>安装桌面应用</span>
              </button>
              <button class="user-menu-item" role="menuitem" @click="close(); showChangePassword = true">
                <KeyRound :size="15" />
                <span>修改密码</span>
              </button>
              <button class="user-menu-item" role="menuitem" :disabled="loggingOut" @click="close(); logout()">
                <LogOut :size="15" />
                <span>{{ loggingOut ? '正在退出' : '退出登录' }}</span>
              </button>
            </template>
          </HoverMenu>
        </div>
      </header>
      <div id="main-content" class="page-content" tabindex="-1">
        <div v-if="roleNotice" class="inline-notice role-notice" role="status">{{ roleNotice }}</div>
        <div v-if="session.error.value" class="inline-notice" role="alert">{{ session.error.value }}<button class="text-button" @click="session.refresh()">重试</button></div>
        <RouterView v-slot="{ Component }">
          <div v-if="routeLoadError && Component" class="inline-notice" role="alert" data-testid="route-load-error-banner">{{ routeLoadError }}<button class="text-button" @click="retryRouteLoad">重新加载</button></div>
          <Transition name="route-fade" mode="out-in" @before-enter="onRouteBeforeEnter">
            <section
              v-if="routeLoadError && !Component"
              key="route-error"
              class="route-fallback-error"
              role="alert"
              data-testid="route-load-error"
            >
              <p>{{ routeLoadError }}</p>
              <button type="button" class="button button-outline" @click="retryRouteLoad">重新加载</button>
            </section>
            <component :is="Component" v-else-if="Component" :key="route.path" />
            <div
              v-else
              key="route-skeleton"
              class="route-fallback-skeleton"
              data-testid="route-loading-skeleton"
            >
              <ContentSkeleton :variant="routeSkeletonVariant" :delay-ms="0" label="正在加载页面…" />
            </div>
          </Transition>
        </RouterView>
      </div>
      <ChangePasswordDialog v-model="showChangePassword" />
    </main>
  </div>
  <RouterView v-else />

  <!-- 主导航折叠态下的悬浮弹出子菜单浮层 -->
  <Teleport to="body">
    <Transition name="nav-flyout-pop">
      <div
        v-if="isSidebarCollapsed && hoveredGroup && hoveredSubItems.length"
        v-squash-track="{ itemSelector: '.nav-flyout-item', trackHover: true, variant: 'menu', durationMs: 280 }"
        class="nav-flyout-menu"
        role="menu"
        :aria-label="`${hoveredGroup.label}菜单`"
        :style="{ top: `${flyoutPosition.top}px`, left: `${flyoutPosition.left}px` }"
        data-testid="sidebar-flyout-menu"
        @mouseenter="cancelFlyoutClose"
        @mouseleave="scheduleFlyoutClose"
      >
        <div class="nav-flyout-title">{{ hoveredGroup.label }}</div>
        <RouterLink
          v-for="sub in hoveredSubItems"
          :key="subItemKey(sub)"
          custom
          :to="resolveSubItemTo(sub, route.query)"
          v-slot="{ href, navigate }"
        >
          <a
            :href="href"
            class="nav-flyout-item"
            :class="{ active: isSubItemActive(sub) }"
            :aria-current="isSubItemActive(sub) ? 'page' : undefined"
            role="menuitem"
            @mouseenter="prefetchRoute(sub.path)"
            @focus="prefetchRoute(sub.path)"
            @click="hoveredGroupId = null; void navigate($event)"
          >
            <span class="nav-flyout-label">{{ sub.label }}</span>
            <span class="nav-flyout-meta">
              <em
                v-if="subItemPendingCount(sub) > 0"
                class="nav-sub-count"
                :data-testid="`nav-flyout-count-${subItemBadgeKey(sub)}`"
                :aria-label="`${sub.label}待处理 ${subItemPendingCount(sub)} 项`"
              >{{ formatNavCount(subItemPendingCount(sub)) }}</em>
              <ChevronRight :size="13" aria-hidden="true" />
            </span>
          </a>
        </RouterLink>
      </div>
    </Transition>
  </Teleport>
  <CommandPalette v-if="activePath !== '/login'" v-model:open="commandPaletteOpen" :role="session.user.value?.role || 'STUDENT'" :is-dark="isDark" @toggle-theme="toggleTheme()" />
  <KeyboardShortcutsModal v-if="activePath !== '/login'" v-model:open="shortcutsHelpOpen" :role="session.user.value?.role || 'STUDENT'" />
  <ConfirmDialog
    :open="unsavedConfirmOpen"
    title="有未保存的修改"
    :message="unsavedConfirmMessage"
    confirm-label="放弃修改并离开"
    cancel-label="继续编辑"
    tone="warning"
    @confirm="resolveGlobalUnsavedConfirm(true)"
    @cancel="resolveGlobalUnsavedConfirm(false)"
  />
  <CheckinCalendarModal
    v-if="showCheckinTrigger"
    :open="checkinModalOpen"
    :summary="displayedCheckinModalSummary"
    :loading="displayedCheckinModalLoading"
    :submitting="checkin.submitting.value"
    :error="displayedCheckinModalError"
    :last-reward="checkin.lastReward.value"
    @close="closeCheckinModal"
    @checkin="handleCheckinModalSubmit"
    @change-month="handleCheckinModalChangeMonth"
  />
  <FocusTimerFloatingWidget
    :enabled="isStudent && activePath !== '/login'"
    :avoid-bottom-toast="Boolean(teacherNotifications.latestToast.value)"
  />
  <BackToTopCapsule
    :enabled="activePath !== '/login'"
    :avoid-bottom-toast="Boolean(isStudent && teacherNotifications.latestToast.value)"
    :avoid-focus-mode="focusWidgetDockMode"
    :is-on-tutor="activePath === '/tutor'"
  />
  <GlobalSelectOverlay />
  <Teleport to="body">
    <aside
      v-if="isStudent && activePath !== '/login' && teacherNotifications.latestToast.value"
      class="teacher-reply-toast"
      role="status"
      aria-live="polite"
      data-testid="teacher-reply-toast"
    >
      <div class="teacher-reply-toast-icon" aria-hidden="true">
        <Bell :size="16" />
      </div>
      <div class="teacher-reply-toast-copy">
        <strong>{{ teacherNotifications.latestToast.value.teacherName || '任课教师' }} 已解答你的提问</strong>
        <p>{{ teacherNotifications.latestToast.value.questionSummary }}</p>
      </div>
      <div class="teacher-reply-toast-actions">
        <button
          type="button"
          class="button button-dark button-small"
          data-testid="teacher-reply-toast-open"
          @click="openTeacherReplyFromToast(teacherNotifications.latestToast.value.questionId)"
        >
          查看解答
        </button>
        <button
          type="button"
          class="teacher-reply-toast-close"
          aria-label="关闭教师回复提醒"
          data-testid="teacher-reply-toast-dismiss"
          @click="teacherNotifications.dismissToast()"
        >
          <X :size="14" />
        </button>
      </div>
    </aside>
  </Teleport>
</template>

<style scoped>
.route-fallback-skeleton {
  min-width: 0;
}

.route-fallback-error {
  display: grid;
  justify-items: center;
  gap: 12px;
  padding: 40px 24px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  color: var(--text-muted);
  font-size: var(--fs-body);
  text-align: center;
}

.route-fallback-error p {
  margin: 0;
}
</style>
