<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { KeyRound, RefreshCw, Search, ShieldAlert, UserCheck, UserCog, UserPlus, UserX, Users, X } from '@lucide/vue'
import { apiError, learningApi } from '../api/client'
import type { AdminUserProfile, AdminUserSummary } from '../api/types'
import { useSession } from '../state/session'
import SectionHeading from '../components/SectionHeading.vue'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import FeedbackState from '../components/FeedbackState.vue'
import AdminUserProfileDrawer from '../components/AdminUserProfileDrawer.vue'
import SpringModal from '../components/SpringModal.vue'

const session = useSession()
const currentUserId = computed(() => session.user.value?.id)

const initialLoading = ref(true)
const refreshing = ref(false)
const working = ref(false)
const error = ref('')
const toastMessage = ref('')
let toastTimer: ReturnType<typeof setTimeout> | null = null

const users = ref<AdminUserSummary[]>([])
const total = ref(0)
const page = ref(0)
const pageSize = 20

const keyword = ref('')
const appliedKeyword = ref('')
const roleFilter = ref<'ALL' | 'STUDENT' | 'ADMIN'>('ALL')
const statusFilter = ref<'ALL' | 'ENABLED' | 'DISABLED'>('ALL')
const pageDir = ref<1 | -1>(1)

// 独立画像抽屉状态
const profileOpen = ref(false)
const profileLoading = ref(false)
const profileError = ref('')
const profileData = ref<AdminUserProfile | null>(null)
const profileUserId = ref<number | null>(null)
const revokingTokens = ref(false)

// 表单对话框状态（新建 / 编辑 / 重置密码）
const modalKind = ref<'create' | 'edit' | 'password' | null>(null)
const displayModalKind = ref<'create' | 'edit' | 'password' | null>(null)
const modalError = ref('')
const editingUser = ref<AdminUserSummary | null>(null)
const displayEditingUser = ref<AdminUserSummary | null>(null)
watch(modalKind, (next) => {
  if (next) {
    displayModalKind.value = next
    displayEditingUser.value = editingUser.value
  }
}, { flush: 'sync' })
function onModalAfterLeave() {
  displayModalKind.value = null
  displayEditingUser.value = null
}
const formState = reactive({
  username: '',
  displayName: '',
  role: 'STUDENT' as 'STUDENT' | 'ADMIN',
  password: '',
  confirmPassword: '',
})

// 页面内二次确认弹窗（替代浏览器原生 window.confirm）
interface ConfirmDialogState {
  kind: 'disable' | 'enable' | 'revoke'
  userId: number
  title: string
  description: string
  confirmLabel: string
  danger: boolean
}
const confirmDialog = ref<ConfirmDialogState | null>(null)
const displayConfirmDialog = ref<ConfirmDialogState | null>(null)
watch(confirmDialog, (next) => {
  if (next) displayConfirmDialog.value = next
}, { flush: 'sync' })
function onConfirmAfterLeave() {
  displayConfirmDialog.value = null
}
const confirmWorking = ref(false)
const confirmError = ref('')

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize)))

function showToast(message: string) {
  toastMessage.value = message
  if (toastTimer) clearTimeout(toastTimer)
  toastTimer = setTimeout(() => {
    toastMessage.value = ''
    toastTimer = null
  }, 3200)
}

function dismissToast() {
  if (toastTimer) {
    clearTimeout(toastTimer)
    toastTimer = null
  }
  toastMessage.value = ''
}

function formatTime(iso?: string) {
  if (!iso) return '尚未活跃'
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  return new Intl.DateTimeFormat('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' }).format(date)
}

function upsertUserRow(updated: AdminUserSummary) {
  const idx = users.value.findIndex(item => item.id === updated.id)
  if (idx >= 0) {
    const next = [...users.value]
    next[idx] = updated
    users.value = next
  }
}

async function loadUsers(targetPage = page.value, silent = false) {
  const showFullLoader = !silent && initialLoading.value && !users.value.length
  const nextDir: 1 | -1 = targetPage < page.value ? -1 : 1
  if (!showFullLoader) refreshing.value = true
  error.value = ''
  try {
    const enabled = statusFilter.value === 'ALL' ? undefined : statusFilter.value === 'ENABLED'
    const nextKeyword = keyword.value.trim()
    const data = await learningApi.listAdminUsers({
      keyword: nextKeyword || undefined,
      role: roleFilter.value,
      enabled,
      page: targetPage,
      size: pageSize,
    })
    pageDir.value = nextDir
    appliedKeyword.value = nextKeyword
    users.value = data.items
    total.value = data.total
    page.value = data.page
  } catch (cause) {
    error.value = apiError(cause, '用户列表暂时无法加载。')
  } finally {
    initialLoading.value = false
    refreshing.value = false
  }
}

function searchUsers() {
  void loadUsers(0)
}

function resetFilters() {
  keyword.value = ''
  roleFilter.value = 'ALL'
  statusFilter.value = 'ALL'
  void loadUsers(0)
}

async function openProfile(user: AdminUserSummary) {
  const switchedUser = profileUserId.value !== user.id
  profileUserId.value = user.id
  if (switchedUser) {
    profileData.value = null
    profileError.value = ''
  }
  profileOpen.value = true
  await reloadProfile()
}

async function reloadProfile() {
  if (!profileUserId.value) return
  profileLoading.value = true
  profileError.value = ''
  try {
    profileData.value = await learningApi.getAdminUserProfile(profileUserId.value)
  } catch (cause) {
    profileError.value = apiError(cause, '用户独立画像加载失败。')
  } finally {
    profileLoading.value = false
  }
}

function requestRevokeTokens(userId: number) {
  const target = users.value.find(item => item.id === userId)
  const label = target ? `${target.displayName} (@${target.username})` : `UID #${userId}`
  confirmError.value = ''
  confirmDialog.value = {
    kind: 'revoke',
    userId,
    title: '强制全端下线',
    description: `确认吊销「${label}」的所有有效刷新令牌？该账号下次刷新凭证时需重新登录。`,
    confirmLabel: '确认强制下线',
    danger: true,
  }
}

function requestToggleEnabled(user: AdminUserSummary) {
  if (user.id === currentUserId.value) return
  confirmError.value = ''
  if (user.enabled) {
    confirmDialog.value = {
      kind: 'disable',
      userId: user.id,
      title: '停用用户账号',
      description: `确认停用「${user.displayName}」(@${user.username})？停用后该账号将无法继续登录，现有刷新令牌也会被立即吊销。`,
      confirmLabel: '确认停用',
      danger: true,
    }
  } else {
    confirmDialog.value = {
      kind: 'enable',
      userId: user.id,
      title: '恢复启用账号',
      description: `确认恢复启用「${user.displayName}」(@${user.username})，允许其重新登录平台？`,
      confirmLabel: '确认启用',
      danger: false,
    }
  }
}

function closeConfirmDialog() {
  if (confirmWorking.value) return
  confirmDialog.value = null
  confirmError.value = ''
}

async function submitConfirmDialog() {
  const dialog = confirmDialog.value
  if (!dialog || confirmWorking.value) return
  confirmWorking.value = true
  confirmError.value = ''
  error.value = ''

  try {
    if (dialog.kind === 'revoke') {
      revokingTokens.value = true
      const res = await learningApi.revokeAdminUserTokens(dialog.userId)
      confirmDialog.value = null
      showToast(`已吊销 ${res.revokedCount} 个活跃会话令牌。`)
      const targetRow = users.value.find(item => item.id === dialog.userId)
      if (targetRow) upsertUserRow({ ...targetRow, activeTokenCount: 0 })
      if (profileOpen.value && profileUserId.value === dialog.userId) await reloadProfile()
      return
    }

    const nextEnabled = dialog.kind === 'enable'
    const updated = await learningApi.setAdminUserEnabled(dialog.userId, nextEnabled)
    confirmDialog.value = null
    upsertUserRow(updated)
    showToast(`账号「${updated.displayName}」已${updated.enabled ? '启用' : '停用'}。`)
    if (profileOpen.value && profileUserId.value === updated.id) await reloadProfile()
  } catch (cause) {
    confirmError.value = apiError(cause, '操作未能完成，请重试。')
  } finally {
    confirmWorking.value = false
    revokingTokens.value = false
  }
}

function openCreateModal() {
  modalKind.value = 'create'
  modalError.value = ''
  editingUser.value = null
  formState.username = ''
  formState.displayName = ''
  formState.role = 'STUDENT'
  formState.password = ''
  formState.confirmPassword = ''
}

function openEditModal(user: AdminUserSummary) {
  modalKind.value = 'edit'
  modalError.value = ''
  editingUser.value = user
  formState.username = user.username
  formState.displayName = user.displayName
  formState.role = user.role
}

function openPasswordModal(user: AdminUserSummary) {
  modalKind.value = 'password'
  modalError.value = ''
  editingUser.value = user
  formState.password = ''
  formState.confirmPassword = ''
}

function closeModal() {
  if (working.value) return
  modalKind.value = null
  modalError.value = ''
  editingUser.value = null
}

function validatePasswordInputs() {
  if (!formState.password || !formState.confirmPassword) {
    return '请完整填写密码与确认密码。'
  }
  if (formState.password !== formState.confirmPassword) {
    return '两次输入的密码不一致。'
  }
  const codePoints = Array.from(formState.password).length
  if (codePoints < 8) {
    return '密码长度至少需要 8 个字符。'
  }
  if (new TextEncoder().encode(formState.password).length > 72) {
    return '密码 UTF-8 字节长度不能超过 72。'
  }
  return ''
}

async function submitModal() {
  if (working.value || !modalKind.value) return
  modalError.value = ''

  if (modalKind.value === 'create') {
    const username = formState.username.trim()
    if (!/^[A-Za-z0-9_.-]{3,60}$/.test(username)) {
      modalError.value = '用户名需为 3~60 位字母、数字或 . _ - 符号。'
      return
    }
    const pwdErr = validatePasswordInputs()
    if (pwdErr) {
      modalError.value = pwdErr
      return
    }
    working.value = true
    try {
      const created = await learningApi.createAdminUser({
        username,
        displayName: formState.displayName.trim() || username,
        role: formState.role,
        password: formState.password,
      })
      modalKind.value = null
      showToast(`已创建用户「${created.displayName}」(@${created.username})。`)
      await loadUsers(0, true)
    } catch (cause) {
      modalError.value = apiError(cause, '创建用户失败。')
    } finally {
      working.value = false
    }
    return
  }

  if (modalKind.value === 'edit' && editingUser.value) {
    if (!formState.displayName.trim()) {
      modalError.value = '请填写显示名称。'
      return
    }
    working.value = true
    try {
      const updated = await learningApi.updateAdminUser(editingUser.value.id, {
        displayName: formState.displayName.trim(),
        role: formState.role,
      })
      modalKind.value = null
      upsertUserRow(updated)
      showToast(`已更新用户「${updated.displayName}」资料。`)
      if (profileOpen.value && profileUserId.value === updated.id) await reloadProfile()
    } catch (cause) {
      modalError.value = apiError(cause, '更新用户失败。')
    } finally {
      working.value = false
    }
    return
  }

  if (modalKind.value === 'password' && editingUser.value) {
    const pwdErr = validatePasswordInputs()
    if (pwdErr) {
      modalError.value = pwdErr
      return
    }
    working.value = true
    try {
      const target = editingUser.value
      await learningApi.resetAdminUserPassword(target.id, formState.password)
      modalKind.value = null
      upsertUserRow({ ...target, activeTokenCount: 0 })
      showToast(`已重置「${target.displayName}」密码并吊销旧会话。`)
      if (profileOpen.value && profileUserId.value === target.id) await reloadProfile()
    } catch (cause) {
      modalError.value = apiError(cause, '重置密码失败。')
    } finally {
      working.value = false
    }
  }
}

onMounted(() => {
  void loadUsers(0)
})
onBeforeUnmount(() => {
  dismissToast()
})
</script>

<template>
  <div class="page-stack admin-users-page">
    <SectionHeading
      title="用户与学情管理"
      description="账号会话治理与脱敏学情概览（不含私人笔记与评价原文）"
    >
      <button type="button" class="button button-outline" :disabled="initialLoading || refreshing" @click="loadUsers(page, true)">
        <RefreshCw :size="15" :class="{ spinning: refreshing }" />刷新
      </button>
      <button type="button" class="button button-dark" data-testid="create-user-btn" @click="openCreateModal"><UserPlus :size="15" />新建用户</button>
    </SectionHeading>

    <div v-if="error" class="inline-notice" role="alert">{{ error }}</div>

    <section class="user-filters workspace-toolbar" aria-label="用户筛选条件">
      <label class="user-search-field">
        <Search :size="15" />
        <input v-model="keyword" type="search" placeholder="搜索用户名或姓名" aria-label="搜索用户" @keydown.enter.prevent="searchUsers" />
      </label>
      <label>
        <span>角色</span>
        <select v-model="roleFilter" aria-label="筛选角色" @change="searchUsers">
          <option value="ALL">全部角色</option>
          <option value="STUDENT">学生</option>
          <option value="ADMIN">管理员</option>
        </select>
      </label>
      <label>
        <span>状态</span>
        <select v-model="statusFilter" aria-label="筛选状态" @change="searchUsers">
          <option value="ALL">全部状态</option>
          <option value="ENABLED">已启用</option>
          <option value="DISABLED">已停用</option>
        </select>
      </label>
      <button type="button" class="button button-outline button-small" @click="searchUsers">查询</button>
      <button type="button" class="text-button" @click="resetFilters">重置</button>
      <span class="user-total-count"><Users :size="14" />共 {{ total }} 位用户</span>
    </section>

    <FeedbackState v-if="initialLoading" :loading="true" :delay-ms="150" skeleton="list" :skeleton-rows="5" min-height="320px" loading-title="正在加载用户与学习概览" loading-text="正在读取账号目录及汇总进度数据。" />
    <FeedbackState v-else-if="!users.length" :empty="true" empty-title="没有匹配的用户记录" empty-text="尝试调整搜索关键词或角色筛选条件。" action-label="新建用户" @action="openCreateModal" />
    <section v-else class="user-table-card" :class="{ 'is-refreshing': refreshing }">
      <ContentSwapStage
        :swap-key="`${roleFilter}-${statusFilter}-${page}`"
        :filter-key="appliedKeyword"
        :direction="pageDir"
        variant="rise"
        :clip="false"
      >
        <div class="user-table-wrap">
          <table class="user-table" aria-label="平台用户管理表">
            <thead>
              <tr>
                <th scope="col">用户账号</th>
                <th scope="col">角色</th>
                <th scope="col">状态与会话</th>
                <th scope="col">学习与掌握概况</th>
                <th scope="col">最近学习</th>
                <th scope="col">操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="user in users" :key="user.id" :data-testid="`user-row-${user.id}`">
                <td>
                  <div class="user-identity-cell">
                    <div class="user-name-line">
                      <strong>{{ user.displayName }}</strong>
                      <span v-if="user.id === currentUserId" class="self-badge">当前账号</span>
                    </div>
                    <small>@{{ user.username }} · #{{ user.id }}</small>
                  </div>
                </td>
                <td>
                  <span class="role-badge" :class="user.role === 'ADMIN' ? 'is-admin' : 'is-student'">
                    {{ user.role === 'ADMIN' ? '管理员' : '学生' }}
                  </span>
                </td>
                <td>
                  <div class="user-status-cell">
                    <span class="status-pill" :class="user.enabled ? 'is-enabled' : 'is-disabled'">
                      {{ user.enabled ? '已启用' : '已停用' }}
                    </span>
                    <small>活跃会话 {{ user.activeTokenCount }}</small>
                  </div>
                </td>
                <td>
                  <div class="user-learning-cell">
                    <span>已读 {{ user.completedSections }} 节 · 掌握度 {{ user.averageMastery }}%</span>
                    <small>答题 {{ user.correctCount }}/{{ user.attemptCount }} ({{ user.accuracy }}%) · 错题 {{ user.openWrongCount }} · 待复习 {{ user.dueReviewCount }}</small>
                  </div>
                </td>
                <td>{{ formatTime(user.lastActiveAt) }}</td>
                <td>
                  <div class="user-row-actions">
                    <button type="button" class="button button-outline button-small" :data-testid="`user-profile-btn-${user.id}`" @click="openProfile(user)">学情画像</button>
                    <button type="button" class="icon-button" title="编辑资料与角色" aria-label="编辑用户" @click="openEditModal(user)"><UserCog :size="15" /></button>
                    <button type="button" class="icon-button" title="重置密码" aria-label="重置密码" @click="openPasswordModal(user)"><KeyRound :size="15" /></button>
                    <button
                      type="button"
                      class="icon-button"
                      :disabled="user.id === currentUserId"
                      :title="user.id === currentUserId ? '不能停用当前登录账号' : (user.enabled ? '停用账号' : '启用账号')"
                      :aria-label="user.enabled ? '停用账号' : '启用账号'"
                      @click="requestToggleEnabled(user)"
                    >
                      <UserX v-if="user.enabled" :size="15" />
                      <UserCheck v-else :size="15" />
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </ContentSwapStage>

      <footer v-if="totalPages > 1" class="user-pagination">
        <span>第 {{ page + 1 }} / {{ totalPages }} 页</span>
        <div class="user-pagination-btns">
          <button type="button" class="button button-outline button-small" :disabled="page <= 0" @click="loadUsers(page - 1, true)">上一页</button>
          <button type="button" class="button button-outline button-small" :disabled="page + 1 >= totalPages" @click="loadUsers(page + 1, true)">下一页</button>
        </div>
      </footer>
    </section>

    <AdminUserProfileDrawer
      :open="profileOpen"
      :profile="profileData"
      :loading="profileLoading"
      :error="profileError"
      :is-self="profileUserId === currentUserId"
      :revoking="revokingTokens"
      :block-escape="Boolean(confirmDialog || modalKind)"
      @close="profileOpen = false"
      @retry="reloadProfile"
      @revoke-tokens="requestRevokeTokens"
    />

    <Teleport to="body">
      <div v-if="toastMessage" class="user-toast" role="status" data-testid="user-toast">
        <span>{{ toastMessage }}</span>
        <button type="button" class="icon-button" aria-label="关闭提示" @click="dismissToast"><X :size="14" /></button>
      </div>
    </Teleport>

    <SpringModal
      :open="Boolean(modalKind)"
      :z-index="1150"
      :busy="working"
      @close="closeModal"
      @after-leave="onModalAfterLeave"
    >
      <div
        v-if="displayModalKind"
        class="user-modal-card"
        role="dialog"
        aria-modal="true"
        :aria-label="displayModalKind === 'create' ? '新建用户' : displayModalKind === 'edit' ? '编辑用户资料' : '重置用户密码'"
      >
        <header class="user-modal-head">
          <h3>{{ displayModalKind === 'create' ? '新建平台账号' : displayModalKind === 'edit' ? `编辑账号 · ${displayEditingUser?.displayName}` : `重置密码 · ${displayEditingUser?.displayName}` }}</h3>
          <button type="button" class="icon-button" aria-label="关闭窗口" :disabled="working" @click="closeModal"><X :size="16" /></button>
        </header>

        <form class="user-modal-form" @submit.prevent="submitModal">
          <div class="form-error-slot" :class="{ 'is-visible': Boolean(modalError) }" aria-live="polite">
            <div class="form-error-inner">
              <div v-if="modalError" class="form-error-banner" role="alert">{{ modalError }}</div>
            </div>
          </div>

          <template v-if="displayModalKind === 'create'">
            <label class="form-field">
              <span class="form-label">用户名<span class="form-required" aria-hidden="true">*</span></span>
              <input v-model="formState.username" type="text" required autocomplete="off" placeholder="例如 stu_2026_01" />
              <p class="form-helper">支持 3~60 位字母、数字或 . _ - 符号。</p>
            </label>
            <label class="form-field">
              <span class="form-label">显示名称</span>
              <input v-model="formState.displayName" type="text" maxlength="80" placeholder="例如 张三" />
            </label>
            <label class="form-field">
              <span class="form-label">用户角色<span class="form-required" aria-hidden="true">*</span></span>
              <select v-model="formState.role">
                <option value="STUDENT">学生 (STUDENT)</option>
                <option value="ADMIN">管理员 (ADMIN)</option>
              </select>
            </label>
          </template>

          <template v-if="displayModalKind === 'edit'">
            <label class="form-field">
              <span class="form-label">显示名称<span class="form-required" aria-hidden="true">*</span></span>
              <input v-model="formState.displayName" type="text" required maxlength="80" />
            </label>
            <label class="form-field">
              <span class="form-label">用户角色</span>
              <select v-model="formState.role" :disabled="displayEditingUser?.id === currentUserId">
                <option value="STUDENT">学生 (STUDENT)</option>
                <option value="ADMIN">管理员 (ADMIN)</option>
              </select>
              <small v-if="displayEditingUser?.id === currentUserId" class="modal-hint form-helper">安全策略：不可修改当前登录管理员自身角色。</small>
            </label>
          </template>

          <template v-if="displayModalKind === 'create' || displayModalKind === 'password'">
            <label class="form-field">
              <span class="form-label">{{ displayModalKind === 'create' ? '初始密码' : '新临时密码' }}<span class="form-required" aria-hidden="true">*</span></span>
              <input v-model="formState.password" type="password" required autocomplete="new-password" placeholder="至少 8 个字符" />
              <p class="form-helper">长度 8~72 字符，建议包含字母与数字组合。</p>
            </label>
            <label class="form-field">
              <span class="form-label">确认密码<span class="form-required" aria-hidden="true">*</span></span>
              <input v-model="formState.confirmPassword" type="password" required autocomplete="new-password" placeholder="请再次输入密码" />
            </label>
            <p v-if="displayModalKind === 'password'" class="modal-hint form-helper">重置成功后将立刻吊销该账号的所有活跃登录会话。</p>
          </template>

          <footer class="user-modal-actions form-actions">
            <button type="button" class="button button-outline" :disabled="working" @click="closeModal">取消</button>
            <button type="submit" class="button button-dark" :disabled="working">
              <span v-if="working" class="button-spinner" aria-hidden="true"></span>
              <span>{{ working ? '提交中...' : '确认提交' }}</span>
            </button>
          </footer>
        </form>
      </div>
    </SpringModal>

    <SpringModal
      :open="Boolean(confirmDialog)"
      :z-index="1160"
      :busy="confirmWorking"
      backdrop-test-id="user-confirm-backdrop"
      @close="closeConfirmDialog"
      @after-leave="onConfirmAfterLeave"
    >
      <div v-if="displayConfirmDialog" class="user-modal-card" role="dialog" aria-modal="true" :aria-label="displayConfirmDialog.title" data-testid="user-confirm-dialog">
        <header class="user-modal-head">
          <div class="confirm-head-title">
            <span class="confirm-head-icon" :class="{ 'is-danger': displayConfirmDialog.danger }"><ShieldAlert :size="16" /></span>
            <h3>{{ displayConfirmDialog.title }}</h3>
          </div>
          <button type="button" class="icon-button" aria-label="关闭确认窗口" :disabled="confirmWorking" @click="closeConfirmDialog"><X :size="16" /></button>
        </header>
        <div class="user-modal-form">
          <div v-if="confirmError" class="inline-notice" role="alert">{{ confirmError }}</div>
          <p class="confirm-description">{{ displayConfirmDialog.description }}</p>
          <footer class="user-modal-actions">
            <button type="button" class="button button-outline" :disabled="confirmWorking" @click="closeConfirmDialog">取消</button>
            <button
              type="button"
              class="button"
              :class="displayConfirmDialog.danger ? 'button-danger' : 'button-dark'"
              :disabled="confirmWorking"
              data-testid="confirm-dialog-submit"
              @click="submitConfirmDialog"
            >
              {{ confirmWorking ? '处理中...' : displayConfirmDialog.confirmLabel }}
            </button>
          </footer>
        </div>
      </div>
    </SpringModal>
  </div>
</template>

<style scoped>
.admin-users-page{min-width:0}
.user-filters{gap:12px 16px}
.user-filters label{display:flex;align-items:center;gap:8px;min-width:0;color:var(--text-muted);font-size:var(--fs-small)}
.user-search-field{flex:1 1 210px;flex-wrap:nowrap;min-width:0;min-height:var(--control-height-small);padding:0 12px;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-sm);transition:border-color var(--motion),box-shadow var(--motion)}
.user-search-field:hover{border-color:var(--border-strong)}
.user-search-field:focus-within{border-color:var(--border-focus);box-shadow:var(--focus-ring);outline:2px solid transparent;outline-offset:0}
.user-search-field>svg{flex:none;pointer-events:none}
.user-search-field input{flex:1 1 auto;width:auto;min-width:0;min-height:calc(var(--control-height-small) - 2px);padding:0;border:0;border-radius:0;outline:0;background:transparent;box-shadow:none;color:var(--text);font-size:var(--fs-small)}
.user-search-field input:is(:hover,:focus,:focus-visible,:-moz-ui-invalid){border:0;outline:0;box-shadow:none;background:transparent}
.user-search-field input:is(:autofill,:-webkit-autofill,:-webkit-autofill:hover,:-webkit-autofill:focus){-webkit-text-fill-color:var(--text);-webkit-box-shadow:0 0 0 1000px var(--surface) inset;box-shadow:0 0 0 1000px var(--surface) inset;caret-color:var(--text)}
.user-filters select{min-height:var(--control-height-small)}
.user-total-count{margin-left:auto;display:inline-flex;align-items:center;gap:6px;color:var(--text-muted);font-size:var(--fs-small);font-variant-numeric:tabular-nums}
.user-table-card{background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);box-shadow:var(--shadow-xs);overflow:hidden;transition:opacity var(--motion)}
.user-table-card.is-refreshing{opacity:.78}
.user-table-wrap{overflow-x:auto}
.user-table{width:100%;border-collapse:collapse;border:1px solid var(--border-soft);font-size:var(--fs-small);font-variant-numeric:tabular-nums}
.user-table th,.user-table td{padding:12px 16px;border-top:1px solid var(--border-soft);text-align:left;vertical-align:middle}
.user-table th{background:var(--surface-soft);color:var(--text-muted);font-size:var(--fs-caption);font-weight:650;white-space:nowrap}
.user-table tbody tr:first-child td{border-top:0}
.user-table tbody tr:hover{background:var(--surface-soft)}
.user-identity-cell,.user-status-cell,.user-learning-cell{display:grid;gap:3px;min-width:0;overflow-wrap:anywhere}
.user-name-line{display:flex;align-items:center;gap:8px}
.user-identity-cell small,.user-status-cell small,.user-learning-cell small{color:var(--text-muted);font-size:var(--fs-caption)}
.self-badge{padding:1px 7px;color:var(--accent-strong);background:var(--accent-soft);border-radius:var(--radius-pill);font-size:var(--fs-caption);font-weight:600}
.role-badge,.status-pill{display:inline-flex;width:fit-content;align-items:center;padding:2px 8px;border-radius:var(--radius-pill);font-size:var(--fs-caption);font-weight:600;white-space:nowrap}
.role-badge.is-admin{color:var(--info);background:var(--info-soft)}
.role-badge.is-student{color:var(--accent-strong);background:var(--accent-soft)}
.status-pill.is-enabled{color:var(--accent-strong);background:var(--accent-soft)}
.status-pill.is-disabled{color:var(--danger);background:var(--danger-soft)}
.user-row-actions{display:flex;align-items:center;gap:4px}
.user-pagination{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:12px;padding:12px 16px;border-top:1px solid var(--border-soft);color:var(--text-muted);font-size:var(--fs-small);font-variant-numeric:tabular-nums}
.user-pagination-btns{display:flex;gap:8px}
.user-modal-card{width:min(440px,100%);min-width:0;max-height:min(88dvh,640px);overflow-y:auto;overscroll-behavior:contain;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);box-shadow:var(--shadow-lg)}
.user-modal-head{display:flex;align-items:center;justify-content:space-between;padding:16px 20px;border-bottom:1px solid var(--border-soft)}
.user-modal-head h3{margin:0;font-size:var(--fs-title-sm);color:var(--text);overflow-wrap:anywhere}
.confirm-head-title{display:flex;align-items:center;gap:12px;min-width:0}
.confirm-head-icon{width:30px;height:30px;display:grid;place-items:center;color:var(--accent-strong);background:var(--accent-soft);border-radius:var(--radius-sm)}
.confirm-head-icon.is-danger{color:var(--danger);background:var(--danger-soft)}
.confirm-description{margin:0;color:var(--text-muted);font-size:var(--fs-body);line-height:1.6;overflow-wrap:anywhere}
.user-modal-form{padding:var(--card-padding);display:grid;gap:16px}
.user-modal-form label{display:grid;gap:6px;font-size:var(--fs-small);color:var(--text-muted)}
.user-modal-form input,.user-modal-form select{min-height:var(--control-height);padding:6px 12px;color:var(--text);background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-sm);font:inherit}
.modal-hint{margin:0;color:var(--text-muted);font-size:var(--fs-caption)}
.user-modal-actions{display:flex;justify-content:flex-end;gap:12px;margin-top:4px}
.button-danger{color:var(--surface);background:var(--danger)}
.button-danger:hover:not(:disabled){opacity:.9}
.user-toast{position:fixed;right:24px;bottom:24px;z-index:var(--z-toast);display:flex;align-items:center;gap:12px;max-width:min(420px,calc(100vw - 32px));padding:12px 12px 12px 16px;color:var(--accent-strong);background:var(--surface);border:1px solid var(--border-default);border-left:3px solid var(--accent);border-radius:var(--radius-md);box-shadow:var(--shadow-md);font-size:var(--fs-small);font-weight:500}
.spinning{animation:spin 1s linear infinite}
@keyframes spin{to{transform:rotate(360deg)}}
@media(prefers-reduced-motion:reduce){.spinning{animation:none}}
@media(max-width:900px){.user-total-count{width:100%;margin-left:0}}
@media(max-width:620px){.user-filters,.user-modal-head,.user-modal-form{padding:var(--card-padding)}.user-toast{right:16px;left:16px;bottom:72px;max-width:none}}
</style>
