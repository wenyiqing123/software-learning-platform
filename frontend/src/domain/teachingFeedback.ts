export type TeachingFeedbackSource = 'unresolved' | 'teaching-weak' | 'teaching-mistake' | 'coverage'
export type TeachingFeedbackTargetTab = 'micro-lessons' | 'course' | 'question-bank' | 'diagnosis'

export interface TeachingFeedbackContext {
  source?: TeachingFeedbackSource
  courseId?: number
  knowledgePointId?: number
  knowledgePointName?: string
  questionId?: number
  topWrongOption?: string
  gapCode?: string
  topic?: string
  mistakeHint?: string
  referenceSummary?: string
}

const ALLOWED_SOURCES = new Set<TeachingFeedbackSource>([
  'unresolved',
  'teaching-weak',
  'teaching-mistake',
  'coverage',
])

function firstValue(raw: unknown): unknown {
  return Array.isArray(raw) ? raw[0] : raw
}

function sanitizeText(raw: unknown, maxLen: number): string {
  const val = firstValue(raw)
  if (typeof val !== 'string') return ''
  // 清除控制字符并将换行压平，防止查询串或文本注入异常排版
  const cleaned = val
    .replace(/[\r\n\t]+/g, ' ')
    .replace(/[\u0000-\u001f\u007f]/g, '')
    .replace(/\s{2,}/g, ' ')
    .trim()
  if (!cleaned) return ''
  return cleaned.length > maxLen ? `${cleaned.slice(0, maxLen).trim()}…` : cleaned
}

function parsePositiveInt(raw: unknown): number | undefined {
  const val = firstValue(raw)
  if (val === null || val === undefined || val === '') return undefined
  const num = Number(val)
  return Number.isInteger(num) && num > 0 ? num : undefined
}

export function buildTeachingFeedbackRoute(
  tab: TeachingFeedbackTargetTab,
  context: TeachingFeedbackContext,
): { path: '/admin/content'; query: Record<string, string> } {
  const query: Record<string, string> = { tab }
  if (context.source && ALLOWED_SOURCES.has(context.source)) {
    query.source = context.source
  }
  if (context.courseId && Number.isInteger(context.courseId) && context.courseId > 0) {
    query.courseId = String(context.courseId)
  }
  if (context.knowledgePointId && Number.isInteger(context.knowledgePointId) && context.knowledgePointId > 0) {
    query.knowledgePointId = String(context.knowledgePointId)
  }
  if (context.questionId && Number.isInteger(context.questionId) && context.questionId > 0) {
    query.questionId = String(context.questionId)
  }
  const kpName = sanitizeText(context.knowledgePointName, 80)
  if (kpName) query.knowledgePointName = kpName

  const wrongOption = sanitizeText(context.topWrongOption, 16)
  if (wrongOption) query.topWrongOption = wrongOption

  const gapCode = sanitizeText(context.gapCode, 40)
  if (gapCode) query.gapCode = gapCode

  const topic = sanitizeText(context.topic, 140)
  if (topic) query.topic = topic

  const mistakeHint = sanitizeText(context.mistakeHint, 240)
  if (mistakeHint) query.mistakeHint = mistakeHint

  const referenceSummary = sanitizeText(context.referenceSummary, 400)
  if (referenceSummary) query.referenceSummary = referenceSummary

  return { path: '/admin/content', query }
}

export function parseTeachingFeedbackQuery(
  rawQuery: Record<string, unknown> | null | undefined,
): TeachingFeedbackContext {
  if (!rawQuery) return {}
  const sourceCandidate = sanitizeText(rawQuery.source, 32) as TeachingFeedbackSource
  const source = ALLOWED_SOURCES.has(sourceCandidate) ? sourceCandidate : undefined
  const courseId = parsePositiveInt(rawQuery.courseId)
  const knowledgePointId = parsePositiveInt(rawQuery.knowledgePointId)
  const questionId = parsePositiveInt(rawQuery.questionId)
  const knowledgePointName = sanitizeText(rawQuery.knowledgePointName, 80) || undefined
  const topWrongOption = sanitizeText(rawQuery.topWrongOption, 16) || undefined
  const gapCode = sanitizeText(rawQuery.gapCode, 40) || undefined
  const topic = sanitizeText(rawQuery.topic, 140) || undefined
  const mistakeHint = sanitizeText(rawQuery.mistakeHint, 240) || undefined
  const referenceSummary = sanitizeText(rawQuery.referenceSummary, 400) || undefined

  return {
    ...(source ? { source } : {}),
    ...(courseId !== undefined ? { courseId } : {}),
    ...(knowledgePointId !== undefined ? { knowledgePointId } : {}),
    ...(knowledgePointName ? { knowledgePointName } : {}),
    ...(questionId !== undefined ? { questionId } : {}),
    ...(topWrongOption ? { topWrongOption } : {}),
    ...(gapCode ? { gapCode } : {}),
    ...(topic ? { topic } : {}),
    ...(mistakeHint ? { mistakeHint } : {}),
    ...(referenceSummary ? { referenceSummary } : {}),
  }
}

export function hasFeedbackContextSignal(ctx: TeachingFeedbackContext | null | undefined): boolean {
  if (!ctx) return false
  return Boolean(
    ctx.source
    || ctx.knowledgePointId
    || ctx.knowledgePointName
    || ctx.questionId
    || ctx.topWrongOption
    || ctx.gapCode
    || ctx.topic
    || ctx.mistakeHint
    || ctx.referenceSummary,
  )
}

export function formatFeedbackSourceLabel(source?: TeachingFeedbackSource): string {
  switch (source) {
    case 'unresolved':
      return '来自学生未解疑问'
    case 'teaching-weak':
      return '来自教学看板薄弱点'
    case 'teaching-mistake':
      return '来自班级共性错因'
    case 'coverage':
      return '来自覆盖度体检缺口'
    default:
      return '来自教研盲区洞察'
  }
}

export function buildMicroLessonAppendDraft(ctx: TeachingFeedbackContext): string {
  const heading = ctx.knowledgePointName || ctx.topic || '高频盲区补充'
  const lines = [`### 教研盲区定向点拨：${heading}`]
  if (ctx.topic) lines.push(`- 典型疑问/聚焦主题：${ctx.topic}`)
  if (ctx.mistakeHint) lines.push(`- 高频卡壳/误区：${ctx.mistakeHint}`)
  if (ctx.referenceSummary) lines.push(`- 教师点拨要点：${ctx.referenceSummary}`)
  lines.push('- 课堂核对建议：请对照课程小节实例区分核心概念边界后再完成自测。')
  return lines.join('\n')
}

export function buildQuestionBankTemplateJson(
  ctx: TeachingFeedbackContext,
  fallbackCourseId = 1,
): string {
  const resolvedCourseId = ctx.courseId || fallbackCourseId || 1
  const resolvedKpId = ctx.knowledgePointId || 1
  const label = ctx.knowledgePointName || ctx.topic || '重点概念'
  const explanationParts = [
    ctx.mistakeHint ? `针对盲区「${ctx.mistakeHint}」补充巩固。` : '',
    ctx.referenceSummary ? `解答参考：${ctx.referenceSummary}` : '',
    '请教师核对选项与解析后再导入发布。',
  ].filter(Boolean)

  const sample = [
    {
      courseId: resolvedCourseId,
      knowledgePointId: resolvedKpId,
      type: 'SINGLE',
      stem: `【待教师完善题干】围绕「${label}」的易混概念辨析`,
      options: [
        { key: 'A', text: '符合课程定义的规范表述（待完善）' },
        { key: 'B', text: '典型混淆干扰表述（待完善）' },
        { key: 'C', text: '无关干扰项（待完善）' },
        { key: 'D', text: '边界外推错误表述（待完善）' },
      ],
      answer: ['A'],
      explanation: explanationParts.join(' '),
      difficulty: 2,
    },
  ]
  return JSON.stringify(sample, null, 2)
}
