import type { AgentLoopTransitionEvent, AgentStopCategory, AgentStopReason } from '../api/types'

export type StopBadgeTone = 'converged' | 'budget' | 'interrupt' | 'error' | 'running'

export interface StopCategoryBadge {
  category: AgentStopCategory | 'RUNNING'
  label: string
  reasonLabel: string
  tone: StopBadgeTone
}

const LOOP_STATE_LABELS: Record<string, string> = {
  CREATED: '已创建',
  ROUTING: '意图路由',
  PLANNING: '多步规划',
  REASONING: '推理决策',
  ACTING: '工具执行',
  OBSERVING: '结果观测',
  PAUSED_FOR_HITL: '待人工确认',
  PAUSED_FOR_STEER: '已暂停待续跑',
  CONVERGED: '正常收敛',
  STOPPED_BY_BUDGET: '预算保护停机',
  STOPPED_BY_ERROR: '异常降级收敛',
  CANCELLED: '已取消',
}

const STOP_REASON_META: Record<
  string,
  { category: AgentStopCategory; categoryLabel: string; label: string; tone: StopBadgeTone }
> = {
  FINAL_ANSWER: {
    category: 'NORMAL_CONVERGED',
    categoryLabel: '正常收敛',
    label: '正常收敛终答',
    tone: 'converged',
  },
  PLAN_COMPLETED: {
    category: 'NORMAL_CONVERGED',
    categoryLabel: '正常收敛',
    label: '多步学习规划完成',
    tone: 'converged',
  },
  MAX_STEPS_EXCEEDED: {
    category: 'SAFETY_OR_BUDGET_LIMIT',
    categoryLabel: '预算安全停机',
    label: '达到最大推理步数',
    tone: 'budget',
  },
  TIME_BUDGET_EXCEEDED: {
    category: 'SAFETY_OR_BUDGET_LIMIT',
    categoryLabel: '预算安全停机',
    label: '达到时间预算上限',
    tone: 'budget',
  },
  TOKEN_BUDGET_EXCEEDED: {
    category: 'SAFETY_OR_BUDGET_LIMIT',
    categoryLabel: '预算安全停机',
    label: '达到 Token 预算上限',
    tone: 'budget',
  },
  TOOL_CIRCUIT_OPEN: {
    category: 'SAFETY_OR_BUDGET_LIMIT',
    categoryLabel: '熔断保护停机',
    label: '工具连续异常触发熔断',
    tone: 'budget',
  },
  LOOP_DETECTED: {
    category: 'SAFETY_OR_BUDGET_LIMIT',
    categoryLabel: '防死循环停机',
    label: '检测到重复调用防循环',
    tone: 'budget',
  },
  HITL_CONFIRMATION_REQUIRED: {
    category: 'EXTERNAL_OR_HUMAN_INTERRUPT',
    categoryLabel: '等待人工确认',
    label: '等待人工审批确认',
    tone: 'interrupt',
  },
  USER_STEER_ABORT: {
    category: 'EXTERNAL_OR_HUMAN_INTERRUPT',
    categoryLabel: '人工干预暂停',
    label: '学生中途暂停 · 可续跑',
    tone: 'interrupt',
  },
  CLIENT_DISCONNECTED: {
    category: 'EXTERNAL_OR_HUMAN_INTERRUPT',
    categoryLabel: '连接中断保存',
    label: '连接断开已存快照',
    tone: 'interrupt',
  },
  KNOWLEDGE_UNAVAILABLE: {
    category: 'SYSTEM_ERROR',
    categoryLabel: '知识服务降级',
    label: '图谱检索服务暂不可用',
    tone: 'error',
  },
  UNRECOVERABLE_ERROR: {
    category: 'SYSTEM_ERROR',
    categoryLabel: '异常中断',
    label: '运行期异常收敛',
    tone: 'error',
  },
}

const BULKHEAD_LABELS: Record<string, string> = {
  INTERACTIVE_QA: '交互问答快通道',
  TOOL_FANOUT: '并行子智能体扇出',
  PPT_PIPELINE: 'PPT 建课异步流水线',
  COMPARE_EXPERIMENT: '对照实验隔离槽位',
}

export function formatLoopStateLabel(state?: string | null): string {
  const key = String(state || '').trim().toUpperCase()
  if (!key) return ''
  return LOOP_STATE_LABELS[key] || key
}

export function formatStopReasonLabel(reason?: string | null): string {
  const key = String(reason || '').trim().toUpperCase()
  if (!key) return ''
  return STOP_REASON_META[key]?.label || key
}

export function formatBulkheadDomainLabel(domain?: string | null, fallback?: string | null): string {
  const cleanFallback = String(fallback || '').trim()
  if (cleanFallback) return cleanFallback
  const key = String(domain || '').trim().toUpperCase()
  return BULKHEAD_LABELS[key] || key || '未知域'
}

export function resolveStopCategoryBadge(
  reason?: AgentStopReason | string | null,
  loopState?: string | null,
  streaming = false,
): StopCategoryBadge | null {
  const reasonKey = String(reason || '').trim().toUpperCase()
  if (reasonKey && STOP_REASON_META[reasonKey]) {
    const meta = STOP_REASON_META[reasonKey]
    return {
      category: meta.category,
      label: meta.categoryLabel,
      reasonLabel: meta.label,
      tone: meta.tone,
    }
  }
  const stateKey = String(loopState || '').trim().toUpperCase()
  if (!stateKey) return null
  if (stateKey === 'CONVERGED') {
    return {
      category: 'NORMAL_CONVERGED',
      label: '正常收敛',
      reasonLabel: '已完成本轮回答',
      tone: 'converged',
    }
  }
  if (stateKey === 'STOPPED_BY_BUDGET') {
    return {
      category: 'SAFETY_OR_BUDGET_LIMIT',
      label: '预算安全停机',
      reasonLabel: '已保留步级快照',
      tone: 'budget',
    }
  }
  if (stateKey === 'PAUSED_FOR_STEER' || stateKey === 'PAUSED_FOR_HITL' || stateKey === 'CANCELLED') {
    return {
      category: 'EXTERNAL_OR_HUMAN_INTERRUPT',
      label: stateKey === 'PAUSED_FOR_HITL' ? '等待人工确认' : '已暂停 · 可续跑',
      reasonLabel: formatLoopStateLabel(stateKey),
      tone: 'interrupt',
    }
  }
  if (stateKey === 'STOPPED_BY_ERROR') {
    return {
      category: 'SYSTEM_ERROR',
      label: '异常收敛',
      reasonLabel: '运行期异常终止',
      tone: 'error',
    }
  }
  if (streaming) {
    return {
      category: 'RUNNING',
      label: formatLoopStateLabel(stateKey) || '执行中',
      reasonLabel: '状态机流转中',
      tone: 'running',
    }
  }
  return null
}

export function compactLoopTransitions(
  transitions: AgentLoopTransitionEvent[] | undefined,
): Array<{ key: string; state: string; label: string; stepIndex: number; checkpointSaved: boolean }> {
  if (!Array.isArray(transitions) || !transitions.length) return []
  const items: Array<{ key: string; state: string; label: string; stepIndex: number; checkpointSaved: boolean }> = []
  for (let i = 0; i < transitions.length; i++) {
    const tr = transitions[i]
    const state = String(tr?.toState || '').trim().toUpperCase()
    if (!state) continue
    const prev = items[items.length - 1]
    if (prev && prev.state === state && prev.stepIndex === (tr.stepIndex ?? 0)) {
      if (tr.checkpointSaved) prev.checkpointSaved = true
      continue
    }
    items.push({
      key: `${i}-${tr.stepIndex ?? 0}-${state}`,
      state,
      label: formatLoopStateLabel(state),
      stepIndex: typeof tr.stepIndex === 'number' ? tr.stepIndex : 0,
      checkpointSaved: Boolean(tr.checkpointSaved),
    })
  }
  return items
}
