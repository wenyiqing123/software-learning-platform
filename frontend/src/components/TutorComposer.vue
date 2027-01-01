<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ArrowUp, Command, FileText, Lightbulb, Paperclip, PauseCircle, RefreshCw, Sparkles, Square, X } from '@lucide/vue'
import type { TutorUploadedAttachment } from '../api/files'
import type { AttachedLocalFile } from '../composables/useLocalDirectoryWorkspace'
import type { AgentSteerAction, PedagogicalOverrideMode } from '../api/types'
import { formatLoopStateLabel } from '../domain/agentRuntime'
import type { TutorContextChip } from '../domain/tutorChat'
import { animateSquashThumb, type SquashAnimationHandle } from '../domain/squashStretchMotion'

interface SlashSkillItem {
  command: string
  hint: string
  label: string
  description: string
}

const SLASH_SKILLS: SlashSkillItem[] = [
  { command: '/doc', hint: 'doc', label: '生成讲义', description: '整理结构化笔记、流程图或复习清单写入工作区' },
  { command: '/diff', hint: 'diff', label: '审阅修订本机文件', description: '对照已挂载本机目录文件生成 Diff 修订建议' },
  { command: '/diag', hint: 'diag', label: '学情薄弱点诊断', description: '读取掌握度、错题原因与复习计划定位薄弱项' },
  { command: '/plan', hint: 'plan', label: '多步学习规划', description: '触发 Plan-and-Execute 拆解多步学习协同任务' },
  { command: '/action', hint: 'action', label: '笔记 / 闪卡 / 计划提案', description: '生成待确认写操作提案（经人工确认后才落库）' },
  { command: '/socratic', hint: 'socratic', label: '苏格拉底启发', description: '先肯定思考方向，再循序提出启发式反问' },
]

const ACCEPTED_FILE_TYPES = '.docx,.pdf,.pptx,.xlsx,.xlsm,.csv,.tsv,.txt,.md,.markdown,.json,.yaml,.yml,.xml,.sql,.java,.py,.ts,.tsx,.js,.jsx,.vue,.html,.css,.c,.cpp,.h,.png,.jpg,.jpeg,.webp,.bmp,.gif'

const props = withDefaults(defineProps<{
  question: string
  loading: boolean
  hintLoading?: boolean
  uploadingFiles?: boolean
  stepHintEnabled?: boolean
  socraticMode?: boolean
  pedagogicalStyle?: PedagogicalOverrideMode
  intentHint?: string
  context?: TutorContextChip[]
  attachments?: TutorUploadedAttachment[]
  localFiles?: AttachedLocalFile[]
  uploadError?: string
  activeRunId?: string
  activeLoopState?: string | null
  activeLoopStep?: number
  steerBusy?: boolean
  steerFeedback?: string
  steerError?: string
}>(), {
  hintLoading: false,
  uploadingFiles: false,
  stepHintEnabled: false,
  socraticMode: false,
  pedagogicalStyle: 'AUTO',
  intentHint: '',
  context: () => [],
  attachments: () => [],
  localFiles: () => [],
  uploadError: '',
  activeRunId: '',
  activeLoopState: null,
  activeLoopStep: 0,
  steerBusy: false,
  steerFeedback: '',
  steerError: '',
})

const emit = defineEmits<{
  'update:question': [value: string]
  'update:stepHintEnabled': [value: boolean]
  'update:socraticMode': [value: boolean]
  'update:pedagogicalStyle': [value: PedagogicalOverrideMode]
  'update:intentHint': [value: string]
  submit: []
  stop: []
  steer: [payload: { action: AgentSteerAction; instruction?: string }]
  'dismiss-context': []
  'add-files': [files: File[]]
  'remove-attachment': [id: string]
  'remove-local-file': [filename: string]
}>()

const textareaRef = ref<HTMLTextAreaElement | null>(null)
const fileInputRef = ref<HTMLInputElement | null>(null)
const switchThumbRef = ref<HTMLElement | null>(null)
let switchThumbHandle: SquashAnimationHandle | null = null

watch(
  () => props.stepHintEnabled,
  (next, prev) => {
    if (Boolean(next) === Boolean(prev) || !switchThumbRef.value) return
    const offRect = { left: 2, top: 2, width: 10, height: 10 }
    const onRect = { left: 12, top: 2, width: 10, height: 10 }
    switchThumbHandle?.cancel()
    switchThumbHandle = animateSquashThumb(
      switchThumbRef.value,
      next ? offRect : onRect,
      next ? onRect : offRect,
      { durationMs: 260 },
    )
  },
)

onBeforeUnmount(() => {
  switchThumbHandle?.cancel()
  switchThumbHandle = null
})
const isComposing = ref(false)
const isDragOver = ref(false)
const slashDismissed = ref(false)
const activeSlashIndex = ref(0)
const steerText = ref('')
const isBusy = computed(() => props.loading || props.hintLoading)
const steerBarVisible = computed(() => Boolean(props.loading && props.activeRunId))
const activeLoopStateText = computed(() => formatLoopStateLabel(props.activeLoopState) || '协同推理中')
const canSendInstructionSteer = computed(() => Boolean(steerText.value.trim()) && !props.steerBusy)

watch(
  () => [props.loading, props.activeRunId],
  ([loading, runId]) => {
    if (!loading || !runId) {
      steerText.value = ''
    }
  },
)

function triggerSteer(action: AgentSteerAction) {
  if (props.steerBusy || !props.activeRunId) return
  if (action === 'ABORT') {
    emit('steer', { action: 'ABORT' })
    return
  }
  const instruction = steerText.value.trim()
  if (!instruction) return
  emit('steer', { action, instruction })
  steerText.value = ''
}
const readyAttachments = computed(() => props.attachments.filter(item => item.status !== 'parsing' && item.status !== 'error'))
const hasParsingAttachments = computed(() => props.uploadingFiles || props.attachments.some(item => item.status === 'parsing'))
const canSubmit = computed(
  () =>
    !isBusy.value &&
    !hasParsingAttachments.value &&
    (Boolean(props.question.trim()) || readyAttachments.value.length > 0 || props.localFiles.length > 0),
)

const activeSlashSkill = computed(() => {
  const hint = String(props.intentHint || '').trim().toLowerCase()
  if (!hint) return null
  return SLASH_SKILLS.find(item => item.hint === hint) || { command: `/${hint}`, hint, label: hint.toUpperCase(), description: '' }
})

const filteredSlashSkills = computed(() => {
  const raw = props.question
  if (!raw.startsWith('/') || /\s/.test(raw)) return []
  const keyword = raw.toLowerCase()
  if (keyword === '/') return SLASH_SKILLS
  return SLASH_SKILLS.filter(
    item => item.command.startsWith(keyword) || item.label.toLowerCase().includes(keyword.slice(1)),
  )
})

const slashMenuVisible = computed(
  () => !isBusy.value && !slashDismissed.value && props.question.startsWith('/') && !/\s/.test(props.question) && filteredSlashSkills.value.length > 0,
)

const CATEGORY_BADGE: Record<string, string> = {
  word: 'W',
  pdf: 'PDF',
  ppt: 'P',
  excel: 'X',
  code: '</>',
  text: 'TXT',
}

function docBadgeText(item: TutorUploadedAttachment): string {
  return CATEGORY_BADGE[item.category] || (item.extension || 'FILE').slice(0, 4).toUpperCase()
}

function triggerFilePicker() {
  if (isBusy.value) return
  fileInputRef.value?.click()
}

function onFileInputChange(event: Event) {
  const input = event.target as HTMLInputElement
  const selected = input.files ? Array.from(input.files) : []
  input.value = ''
  if (selected.length) {
    emit('add-files', selected)
  }
}

function onDropFiles(event: DragEvent) {
  isDragOver.value = false
  if (isBusy.value) return
  const dropped = event.dataTransfer?.files ? Array.from(event.dataTransfer.files) : []
  if (dropped.length) {
    emit('add-files', dropped)
  }
}

function onPaste(event: ClipboardEvent) {
  if (isBusy.value || !event.clipboardData) return
  const pastedFiles: File[] = []
  for (const item of Array.from(event.clipboardData.items)) {
    if (item.kind === 'file') {
      const file = item.getAsFile()
      if (file) pastedFiles.push(file)
    }
  }
  if (pastedFiles.length) {
    event.preventDefault()
    emit('add-files', pastedFiles)
  }
}
const placeholderText = computed(() => {
  if (props.attachments.length) {
    return '输入针对文件的分析或提问要求（留空直接发送将自动解析总结）（Enter 发送，Shift + Enter 换行）'
  }
  if (props.socraticMode) {
    return '已开启苏格拉底引导，输入问题后将循序启发自主推导（Enter 发送，Shift + Enter 换行）'
  }
  return props.stepHintEnabled
    ? '已开启分步提示，输入问题后将优先引导思考方向（Enter 发送，Shift + Enter 换行）'
    : '向助教提问，如：黑盒测试与白盒测试的核心区别是什么？（Enter 发送，Shift + Enter 换行）'
})

function adjustHeight() {
  const el = textareaRef.value
  if (!el) return
  el.style.height = 'auto'
  const nextHeight = Math.min(Math.max(el.scrollHeight, 36), 180)
  el.style.height = `${nextHeight}px`
}

function onInput(event: Event) {
  slashDismissed.value = false
  activeSlashIndex.value = 0
  emit('update:question', (event.target as HTMLTextAreaElement).value)
  adjustHeight()
}

function applySlashSkill(skill: SlashSkillItem) {
  emit('update:intentHint', skill.hint)
  if (skill.hint === 'socratic' && !props.socraticMode) {
    emit('update:socraticMode', true)
  }
  const remainder = props.question.replace(/^\/\S*\s*/, '')
  emit('update:question', remainder)
  slashDismissed.value = true
  activeSlashIndex.value = 0
  nextTick(() => {
    textareaRef.value?.focus()
    adjustHeight()
  })
}

function clearIntentHint() {
  emit('update:intentHint', '')
}

function onKeydown(event: KeyboardEvent) {
  if (!slashMenuVisible.value) return
  const count = filteredSlashSkills.value.length
  if (!count) return
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    activeSlashIndex.value = (activeSlashIndex.value + 1) % count
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    activeSlashIndex.value = (activeSlashIndex.value - 1 + count) % count
  } else if (event.key === 'Escape') {
    event.preventDefault()
    slashDismissed.value = true
  }
}

function onEnterKey(event: KeyboardEvent) {
  if (event.shiftKey || event.isComposing || isComposing.value || event.keyCode === 229) {
    return
  }
  event.preventDefault()
  if (slashMenuVisible.value && filteredSlashSkills.value.length > 0) {
    const picked = filteredSlashSkills.value[activeSlashIndex.value] || filteredSlashSkills.value[0]
    if (picked) {
      applySlashSkill(picked)
    }
    return
  }
  if (canSubmit.value) {
    emit('submit')
  }
}

watch(
  () => props.question,
  async () => {
    await nextTick()
    adjustHeight()
  },
  { immediate: true }
)

defineExpose({
  focus: () => textareaRef.value?.focus(),
})
</script>

<template>
  <section class="tutor-composer" aria-label="学习助手输入区">
    <div
      v-if="steerBarVisible"
      class="tutor-steer-bar"
      data-testid="tutor-steer-bar"
      aria-label="运行中中途控制"
    >
      <div class="tutor-steer-head">
        <span class="tutor-steer-status">
          <span class="tutor-steer-dot" aria-hidden="true"></span>
          <span>{{ activeLoopStateText }}</span>
          <span v-if="activeLoopStep && activeLoopStep > 0" class="tutor-steer-step">第 {{ activeLoopStep }} 步</span>
        </span>
        <span class="tutor-steer-hint">可在当前步骤完成后即时调整约束或暂停保留快照</span>
      </div>

      <div class="tutor-steer-row">
        <input
          v-model="steerText"
          type="text"
          class="tutor-steer-input"
          data-testid="tutor-steer-input"
          maxlength="500"
          :disabled="steerBusy"
          placeholder="运行中可补充要求或切换方向（如：改用对比表格展示）…"
          aria-label="运行中补充或转向指令"
          @keydown.enter.prevent="canSendInstructionSteer && triggerSteer('APPEND')"
        />
        <div class="tutor-steer-actions">
          <button
            type="button"
            class="tutor-steer-btn"
            data-testid="tutor-steer-append"
            :disabled="!canSendInstructionSteer"
            @click="triggerSteer('APPEND')"
          >
            <span>补充约束</span>
          </button>
          <button
            type="button"
            class="tutor-steer-btn is-redirect"
            data-testid="tutor-steer-redirect"
            :disabled="!canSendInstructionSteer"
            @click="triggerSteer('REDIRECT')"
          >
            <RefreshCw :size="12" aria-hidden="true" />
            <span>改道重规划</span>
          </button>
          <button
            type="button"
            class="tutor-steer-btn is-abort"
            data-testid="tutor-steer-abort"
            :disabled="steerBusy"
            @click="triggerSteer('ABORT')"
          >
            <PauseCircle :size="12" aria-hidden="true" />
            <span>暂停并存快照</span>
          </button>
        </div>
      </div>

      <p v-if="steerError" class="tutor-steer-msg is-error" role="alert" data-testid="tutor-steer-error">
        {{ steerError }}
      </p>
      <p v-else-if="steerFeedback" class="tutor-steer-msg is-ok" role="status" data-testid="tutor-steer-feedback">
        {{ steerFeedback }}
      </p>
    </div>

    <div
      class="tutor-composer-capsule"
      :class="{ 'is-dragover': isDragOver }"
      @dragover.prevent="isDragOver = true"
      @dragleave.self="isDragOver = false"
      @drop.prevent="onDropFiles"
    >
      <div
        v-if="slashMenuVisible"
        class="tutor-slash-menu"
        role="listbox"
        aria-label="学习助手斜杠技能菜单"
        data-testid="tutor-slash-menu"
      >
        <div class="tutor-slash-header">
          <span>选择快捷学习技能</span>
          <span class="tutor-slash-kbd">↑↓ 选择 · Enter 应用 · Esc 关闭</span>
        </div>
        <button
          v-for="(skill, idx) in filteredSlashSkills"
          :key="skill.command"
          type="button"
          role="option"
          class="tutor-slash-item"
          :class="{ 'is-active': idx === activeSlashIndex }"
          :aria-selected="idx === activeSlashIndex"
          :data-testid="`tutor-slash-option-${skill.hint}`"
          @mouseenter="activeSlashIndex = idx"
          @mousedown.prevent="applySlashSkill(skill)"
        >
          <span class="tutor-slash-cmd">{{ skill.command }}</span>
          <span class="tutor-slash-label">{{ skill.label }}</span>
          <span class="tutor-slash-desc">{{ skill.description }}</span>
        </button>
      </div>

      <input
        ref="fileInputRef"
        type="file"
        multiple
        :accept="ACCEPTED_FILE_TYPES"
        class="tutor-file-input-hidden"
        data-testid="tutor-file-input"
        aria-label="选择要上传的文件或图片"
        @change="onFileInputChange"
      />

      <div
        v-if="attachments.length"
        class="tutor-attachment-strip"
        data-testid="tutor-attachment-strip"
        aria-label="已上传待发送附件"
      >
        <div
          v-for="item in attachments"
          :key="item.id"
          class="tutor-attachment-card"
          :class="[`is-${item.category}`, item.status ? `is-status-${item.status}` : '']"
          data-testid="tutor-attachment-card"
        >
          <div class="tutor-attachment-top">
            <img
              v-if="item.category === 'image' && (item.previewUrl || item.imageDataUrl)"
              class="tutor-attachment-thumb"
              :src="item.previewUrl || item.imageDataUrl || ''"
              :alt="item.name"
            />
            <div v-else class="tutor-doc-icon" :class="`is-${item.category}`" aria-hidden="true">
              <span class="tutor-doc-fold"></span>
              <span class="tutor-doc-badge">{{ docBadgeText(item) }}</span>
            </div>

            <button
              type="button"
              class="tutor-attachment-remove"
              data-testid="tutor-attachment-remove"
              :aria-label="`移除附件 ${item.name}`"
              title="移除附件"
              :disabled="isBusy"
              @click="emit('remove-attachment', item.id)"
            >
              <X :size="12" />
            </button>
          </div>

          <div class="tutor-attachment-name" :title="item.name">{{ item.name }}</div>
          <div class="tutor-attachment-meta">
            <template v-if="item.status === 'parsing'">正在解析...</template>
            <template v-else-if="item.status === 'error'">{{ item.error || '解析失败' }}</template>
            <template v-else>{{ item.summaryHint || item.extension.toUpperCase() }}</template>
          </div>
        </div>
      </div>

      <p v-if="uploadError" class="tutor-upload-error" role="alert">{{ uploadError }}</p>

      <div
        v-if="activeSlashSkill || localFiles.length"
        class="tutor-active-pills-row"
        data-testid="tutor-composer-skill-and-local-row"
      >
        <span
          v-if="activeSlashSkill"
          class="tutor-intent-hint-chip"
          data-testid="tutor-intent-hint-chip"
        >
          <Command :size="12" aria-hidden="true" />
          <span>{{ activeSlashSkill.command }} · {{ activeSlashSkill.label }}</span>
          <button
            type="button"
            class="tutor-pill-close"
            data-testid="tutor-intent-hint-clear"
            aria-label="清除当前斜杠意图指令"
            :disabled="isBusy"
            @click="clearIntentHint"
          >
            <X :size="12" />
          </button>
        </span>

        <span
          v-for="lf in localFiles"
          :key="lf.filename"
          class="tutor-local-file-pill"
          data-testid="tutor-local-file-pill"
          :title="lf.truncated ? `${lf.filename}（已截断前 14,500 字）` : lf.filename"
        >
          <FileText :size="12" aria-hidden="true" />
          <span>本机 · {{ lf.filename }}</span>
          <span v-if="lf.truncated" class="tutor-local-trunc-tag">节选</span>
          <button
            type="button"
            class="tutor-pill-close"
            data-testid="tutor-local-file-remove"
            :aria-label="`取消引用本机文件 ${lf.filename}`"
            :disabled="isBusy"
            @click="emit('remove-local-file', lf.filename)"
          >
            <X :size="12" />
          </button>
        </span>
      </div>

      <label class="tutor-sr-label" for="question-input">输入你的学习问题</label>
      <textarea
        ref="textareaRef"
        id="question-input"
        class="tutor-composer-textarea"
        :value="question"
        rows="1"
        maxlength="2000"
        :placeholder="placeholderText"
        :disabled="isBusy"
        @input="onInput"
        @paste="onPaste"
        @compositionstart="isComposing = true"
        @compositionend="isComposing = false"
        @keydown="onKeydown"
        @keydown.enter="onEnterKey"
      />

      <div class="tutor-composer-footer">
        <div class="tutor-composer-left">
          <button
            type="button"
            class="tutor-upload-btn"
            data-testid="tutor-upload-trigger"
            title="上传 Word / PDF / PPT / Excel / 文本代码 / 图片（也支持拖拽或 Ctrl+V 粘贴截图）"
            :disabled="isBusy"
            @click="triggerFilePicker"
          >
            <Paperclip :size="14" aria-hidden="true" />
            <span>上传文件</span>
          </button>

          <div v-if="context?.length" class="tutor-context-row" aria-label="当前学习上下文">
            <span class="tutor-context-chip">
              <span v-for="(item, idx) in context" :key="item.label + item.value" class="tutor-context-item">
                <span v-if="idx > 0" class="tutor-context-sep">·</span>
                <strong>{{ item.label }}</strong>{{ item.value }}
              </span>
              <button
                type="button"
                class="tutor-context-close"
                aria-label="关闭当前学习上下文标签"
                title="关闭上下文标签"
                @click="emit('dismiss-context')"
              >
                <X :size="12" />
              </button>
            </span>
          </div>

          <button
            type="button"
            role="switch"
            class="tutor-hint-switch"
            :class="{ 'is-active': stepHintEnabled }"
            data-testid="tutor-hint-toggle"
            :aria-checked="Boolean(stepHintEnabled)"
            :title="stepHintEnabled ? '分步提示已开启：当前对话提问都将先给出分步思考提示，点击可关闭' : '开启分步提示：开启后当前对话的提问都将分步引导思考'"
            :disabled="isBusy"
            @click="emit('update:stepHintEnabled', !stepHintEnabled)"
          >
            <Lightbulb :size="14" aria-hidden="true" />
            <span>分步提示</span>
            <span class="tutor-hint-switch-track" aria-hidden="true">
              <span ref="switchThumbRef" class="tutor-hint-switch-thumb"></span>
            </span>
          </button>

          <button
            type="button"
            role="switch"
            class="tutor-hint-switch tutor-socratic-switch"
            :class="{ 'is-active': socraticMode }"
            data-testid="tutor-socratic-switch"
            :aria-checked="Boolean(socraticMode)"
            :title="socraticMode ? '苏格拉底引导已开启：回答将先肯定思考方向并用启发式反问引导自主推导，点击可关闭' : '开启苏格拉底引导：由智能体以启发式反问循序引导自主推导'"
            :disabled="isBusy"
            @click="emit('update:socraticMode', !socraticMode)"
          >
            <Sparkles :size="14" aria-hidden="true" />
            <span>苏格拉底引导</span>
            <span class="tutor-hint-switch-track" aria-hidden="true">
              <span class="tutor-hint-switch-thumb"></span>
            </span>
          </button>

          <label class="tutor-style-select-wrap" title="LearnLM 教学法指令档位（显式切换助教讲解风格）">
            <span class="tutor-sr-label">讲解风格</span>
            <select
              class="tutor-style-select"
              :value="pedagogicalStyle"
              :disabled="isBusy"
              data-testid="tutor-pedagogical-style-select"
              @change="emit('update:pedagogicalStyle', ($event.target as HTMLSelectElement).value as PedagogicalOverrideMode)"
            >
              <option value="AUTO">讲解：智能适配</option>
              <option value="ERROR_DIAGNOSIS">讲解：错因定位</option>
              <option value="ANALOGY">讲解：类比通俗讲</option>
              <option value="EXAM_SPRINT">讲解：考前速览</option>
              <option value="SOCRATIC">讲解：苏格拉底启发</option>
            </select>
          </label>
        </div>

        <div class="tutor-composer-right">
          <button
            v-if="loading"
            class="tutor-stop-btn"
            type="button"
            data-testid="tutor-stop"
            aria-label="停止生成"
            @click="emit('stop')"
          >
            <Square :size="12" />
            <span>停止生成</span>
          </button>
          <button
            v-else
            class="tutor-send-btn"
            type="button"
            data-testid="tutor-send"
            aria-label="发送问题"
            title="发送问题"
            :disabled="!canSubmit"
            @click="emit('submit')"
          >
            <ArrowUp :size="17" />
          </button>
        </div>
      </div>
    </div>

    <p class="tutor-composer-disclaimer">内容结合课程知识图谱与教材资料生成，重要结论请对照课件核对。</p>
  </section>
</template>

<style scoped>
.tutor-composer {
  max-width: 760px;
  width: 100%;
  margin: 0 auto;
  min-width: 0;
}

.tutor-composer-capsule {
  position: relative;
  display: grid;
  gap: 6px;
  min-width: 0;
  padding: 12px 16px 8px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-sm);
  transition: border-color var(--motion), box-shadow var(--motion);
}

.tutor-composer-capsule:focus-within {
  border-color: var(--border-focus);
  box-shadow: var(--shadow-sm), var(--focus-ring);
}

.tutor-sr-label {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}

.tutor-composer-textarea {
  width: 100%;
  min-height: 36px;
  max-height: 180px;
  padding: 3px 4px;
  color: var(--text);
  background: transparent;
  border: 0;
  border-radius: 0;
  box-shadow: none;
  font-size: var(--fs-reading);
  line-height: 1.55;
  resize: none;
  outline: none;
  overflow-y: auto;
}

.tutor-composer-textarea:hover,
.tutor-composer-textarea:focus,
.tutor-composer-textarea:focus-visible,
.tutor-composer-textarea:-moz-ui-invalid {
  outline: none;
  border: 0;
  box-shadow: none;
  background: transparent;
}

.tutor-composer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.tutor-composer-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
  flex: 1;
}

.tutor-context-row {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  min-width: 0;
}

.tutor-context-chip {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
  max-width: 100%;
  padding: 4px 8px 4px 12px;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 20%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.tutor-context-item {
  display: inline-flex;
  align-items: center;
  gap: 3px;
}

.tutor-context-sep {
  margin-right: 2px;
  color: var(--text-subtle);
}

.tutor-context-close {
  display: inline-grid;
  place-items: center;
  width: 18px;
  height: 18px;
  min-height: 18px;
  margin-left: 2px;
  padding: 0;
  color: var(--accent-strong);
  background: transparent;
  border: 1px solid transparent;
  border-radius: 50%;
  cursor: pointer;
}

.tutor-context-close:hover {
  background: color-mix(in srgb, var(--accent) 16%, transparent);
}

.tutor-hint-switch {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 30px;
  padding: 4px 8px 4px 12px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 550;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.tutor-hint-switch:hover:not(:disabled) {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-default);
}

.tutor-hint-switch.is-active {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-focus);
  font-weight: 600;
}

.tutor-hint-switch:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.tutor-hint-switch-track {
  position: relative;
  width: 24px;
  height: 14px;
  border-radius: var(--radius-pill);
  background: var(--border-strong);
  transition: background-color var(--motion);
  flex-shrink: 0;
}

.tutor-hint-switch.is-active .tutor-hint-switch-track {
  background: var(--accent);
}

.tutor-hint-switch-thumb {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 10px;
  height: 10px;
  border-radius: var(--radius-pill);
  background: var(--surface);
  transition: left var(--motion);
  transform-origin: center center;
}

.tutor-hint-switch.is-active .tutor-hint-switch-thumb {
  left: 12px;
}

.tutor-socratic-switch {
  flex-shrink: 0;
  white-space: nowrap;
}

.tutor-composer-right {
  display: flex;
  align-items: center;
  flex-shrink: 0;
}

.tutor-send-btn {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  min-height: 34px;
  padding: 0;
  color: var(--surface);
  background: var(--accent);
  border: 1px solid transparent;
  border-radius: 50%;
  cursor: pointer;
}

.tutor-send-btn:hover:not(:disabled) {
  background: var(--accent-strong);
}

.tutor-stop-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 34px;
  padding: 0 12px;
  color: var(--text);
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-pill);
  font-size: var(--fs-small);
  font-weight: 600;
  cursor: pointer;
}

.tutor-stop-btn:hover {
  color: var(--danger);
  background: var(--danger-soft);
  border-color: var(--danger-border);
}

.tutor-composer-disclaimer {
  margin: 7px 0 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  text-align: center;
}

.tutor-composer-capsule.is-dragover {
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring);
}

.tutor-file-input-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  opacity: 0;
  pointer-events: none;
}

.tutor-attachment-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding-bottom: 4px;
}

.tutor-attachment-card {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 8px;
  width: 124px;
  min-height: 112px;
  padding: 10px 10px 9px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-md);
  transition: border-color var(--motion), background-color var(--motion);
}

.tutor-attachment-card.is-status-error {
  background: var(--danger-soft);
  border-color: var(--danger-border);
}

.tutor-attachment-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 6px;
}

.tutor-attachment-thumb {
  width: 34px;
  height: 34px;
  object-fit: cover;
  border-radius: var(--radius-sm);
  border: 1px solid var(--border-default);
  background: var(--surface);
}

.tutor-doc-icon {
  position: relative;
  width: 28px;
  height: 32px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  flex-shrink: 0;
}

.tutor-doc-fold {
  position: absolute;
  top: 0;
  right: 0;
  width: 8px;
  height: 8px;
  background: var(--surface-tint);
  border-left: 1px solid var(--border-default);
  border-bottom: 1px solid var(--border-default);
  border-bottom-left-radius: 3px;
}

.tutor-doc-badge {
  position: absolute;
  left: -4px;
  bottom: 3px;
  min-width: 18px;
  padding: 1px 4px;
  color: var(--on-accent);
  background: var(--text-muted);
  border-radius: 4px;
  font-size: var(--fs-caption);
  font-weight: 700;
  line-height: 1.15;
  text-align: center;
}

.tutor-doc-icon.is-word .tutor-doc-badge {
  background: var(--info);
}

.tutor-doc-icon.is-pdf .tutor-doc-badge {
  background: var(--danger);
}

.tutor-doc-icon.is-ppt .tutor-doc-badge {
  background: var(--warning);
}

.tutor-doc-icon.is-excel .tutor-doc-badge,
.tutor-doc-icon.is-code .tutor-doc-badge {
  background: var(--accent);
}

.tutor-attachment-remove {
  display: inline-grid;
  place-items: center;
  width: 20px;
  height: 20px;
  min-height: 20px;
  padding: 0;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: 50%;
  cursor: pointer;
  transition: color var(--motion), border-color var(--motion), background-color var(--motion);
}

.tutor-attachment-remove:hover:not(:disabled) {
  color: var(--danger);
  background: var(--danger-soft);
  border-color: var(--danger-border);
}

.tutor-attachment-name {
  color: var(--text);
  font-size: var(--fs-caption);
  font-weight: 550;
  line-height: 1.35;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
}

.tutor-attachment-meta {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  line-height: 1.25;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.tutor-attachment-card.is-status-error .tutor-attachment-meta {
  color: var(--danger);
}

.tutor-upload-error {
  margin: 0;
  color: var(--danger);
  font-size: var(--fs-caption);
}

.tutor-upload-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 30px;
  padding: 4px 11px;
  color: var(--text-muted);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 550;
  cursor: pointer;
  transition: color var(--motion), background-color var(--motion), border-color var(--motion);
}

.tutor-upload-btn:hover:not(:disabled) {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border-color: var(--border-default);
}

.tutor-upload-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.tutor-slash-menu {
  position: absolute;
  left: 0;
  right: 0;
  bottom: calc(100% + 8px);
  z-index: 30;
  display: grid;
  gap: 2px;
  padding: 6px;
  background: var(--surface-elevated, var(--surface));
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-shadow: var(--shadow-md);
  max-height: 280px;
  overflow-y: auto;
}

.tutor-slash-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 4px 8px 6px;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  border-bottom: 1px solid var(--border-soft);
}

.tutor-slash-kbd {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.tutor-slash-item {
  display: grid;
  grid-template-columns: 76px auto 1fr;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 7px 10px;
  text-align: left;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion);
}

.tutor-slash-item:hover,
.tutor-slash-item.is-active {
  background: var(--accent-soft);
  border-color: var(--border-default);
}

.tutor-slash-cmd {
  color: var(--accent-strong);
  font-family: var(--font-mono);
  font-size: var(--fs-caption);
  font-weight: 600;
}

.tutor-slash-label {
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 600;
  white-space: nowrap;
}

.tutor-slash-desc {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tutor-active-pills-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.tutor-intent-hint-chip,
.tutor-local-file-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 24px;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 550;
}

.tutor-intent-hint-chip {
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid var(--border-default);
}

.tutor-local-file-pill {
  color: var(--text);
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
}

.tutor-local-trunc-tag {
  padding: 0 5px;
  color: var(--warning);
  background: var(--warning-soft);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
}

.tutor-pill-close {
  display: inline-grid;
  place-items: center;
  width: 18px;
  height: 18px;
  padding: 0;
  color: var(--text-muted);
  background: transparent;
  border: 0;
  border-radius: 50%;
  cursor: pointer;
}

.tutor-pill-close:hover:not(:disabled) {
  color: var(--danger);
  background: var(--danger-soft);
}

.tutor-steer-bar {
  display: grid;
  gap: 8px;
  margin-bottom: 8px;
  padding: 10px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
}

.tutor-steer-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 12px;
  font-size: var(--fs-caption);
}

.tutor-steer-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--accent-strong);
  font-weight: 600;
}

.tutor-steer-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--accent);
}

.tutor-steer-step {
  padding: 1px 7px;
  color: var(--text-muted);
  background: var(--surface);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-pill);
  font-variant-numeric: tabular-nums;
}

.tutor-steer-hint {
  color: var(--text-subtle);
  font-size: var(--fs-caption);
}

.tutor-steer-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.tutor-steer-input {
  flex: 1 1 220px;
  min-width: 0;
  min-height: 32px;
  padding: 5px 10px;
  color: var(--text);
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
}

.tutor-steer-input:focus {
  outline: none;
  border-color: var(--border-focus);
  box-shadow: var(--focus-ring-soft);
}

.tutor-steer-actions {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.tutor-steer-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 32px;
  padding: 4px 10px;
  white-space: nowrap;
  flex-shrink: 0;
  color: var(--accent-strong);
  background: var(--accent-soft);
  border: 1px solid color-mix(in srgb, var(--accent) 22%, transparent);
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  cursor: pointer;
  transition: background-color var(--motion), border-color var(--motion), color var(--motion);
}

.tutor-steer-btn:hover:not(:disabled) {
  border-color: var(--border-focus);
  background: var(--surface);
}

.tutor-steer-btn.is-redirect {
  color: var(--info-strong);
  background: var(--info-soft);
  border-color: color-mix(in srgb, var(--info) 24%, transparent);
}

.tutor-steer-btn.is-abort {
  color: var(--warning-strong);
  background: var(--warning-soft);
  border-color: color-mix(in srgb, var(--warning) 24%, transparent);
}

.tutor-steer-btn:disabled {
  opacity: 0.52;
  cursor: not-allowed;
}

.tutor-steer-msg {
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.45;
}

.tutor-steer-msg.is-ok {
  color: var(--accent-strong);
}

.tutor-steer-msg.is-error {
  color: var(--danger-strong);
}

@media (max-width: 620px) {
  .tutor-composer-capsule {
    padding: 12px var(--card-padding) 8px;
    border-radius: var(--radius-md);
  }

  .tutor-composer-disclaimer {
    display: none;
  }
}
.tutor-style-select-wrap {
  display: inline-flex;
  align-items: center;
  min-width: 0;
}

.tutor-style-select {
  height: 28px;
  min-height: 28px;
  padding: 0 8px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--border-default);
  background: var(--surface-soft);
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 500;
  cursor: pointer;
}

.tutor-style-select:hover:not(:disabled) {
  border-color: var(--border-focus);
  color: var(--accent-strong);
}

</style>
