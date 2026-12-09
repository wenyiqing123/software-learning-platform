import type {
  StudyPortfolio,
  StudyPortfolioRetentionWarning,
} from '../api/types'

export type ReviewHandoutSectionKey =
  | 'overview'
  | 'retention'
  | 'wrongQuestions'
  | 'feynman'
  | 'notes'

export type ReviewHandoutSelection = Record<ReviewHandoutSectionKey, boolean>

export interface ReviewHandoutSectionMeta {
  key: ReviewHandoutSectionKey
  label: string
  description: string
}

export const REVIEW_HANDOUT_SECTIONS: ReviewHandoutSectionMeta[] = [
  { key: 'overview', label: '学习概况与诊断摘要', description: '阅读、作答、复习执行指标与可解释诊断概览' },
  { key: 'retention', label: '遗忘预警与薄弱点', description: '基于 14 天半衰期保持估值与到期复习优先级排序' },
  { key: 'wrongQuestions', label: '错题归因要点', description: '已入错题本的错因类型、核心根因、概念辨析与关联三元组' },
  { key: 'feynman', label: '费曼自检遗漏点', description: '费曼复述覆盖度、概念偏差与补充复述建议' },
  { key: 'notes', label: '个人笔记与收藏', description: '沉淀笔记要点与已收藏重点小节/知识点' },
]

export function createDefaultHandoutSelection(): ReviewHandoutSelection {
  return {
    overview: true,
    retention: true,
    wrongQuestions: true,
    feynman: true,
    notes: true,
  }
}

/**
 * 对进入 Markdown 表格或行内标题的用户输入进行安全转义，防止破坏文档结构。
 */
export function sanitizeMarkdownInline(value: unknown): string {
  const raw = value == null ? '' : String(value)
  return raw
    .replace(/\r?\n|\t/g, ' ')
    .replace(/\\/g, '\\\\')
    .replace(/\|/g, '\\|')
    .replace(/`/g, '\\`')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/\s{2,}/g, ' ')
    .trim()
}

/**
 * 防止标题中意外注入多级 Markdown `#` 标记。
 */
export function sanitizeMarkdownHeading(value: unknown): string {
  return sanitizeMarkdownInline(value).replace(/^#+/, '').trim()
}

export function formatUrgencyLabel(urgency?: string): string {
  if (urgency === 'DUE') return '急需复习'
  if (urgency === 'FADING') return '保持回落'
  return '状态平稳'
}

export function formatWrongStatusLabel(status?: string): string {
  return status === 'MASTERED' ? '已消错验证' : '待巩固攻克'
}

export function formatHandoutDateTime(value?: string | null): string {
  if (!value) return '暂无时间记录'
  return value.replace('T', ' ').slice(0, 16)
}

export function buildReviewHandoutFilename(portfolio: Pick<StudyPortfolio, 'from' | 'courseName'>): string {
  const datePart = (portfolio.from || 'export').replace(/[^0-9A-Za-z_-]/g, '') || 'export'
  return `review-handout-${datePart}.md`
}

function formatRetentionLine(item: StudyPortfolioRetentionWarning): string {
  const point = sanitizeMarkdownInline(item.pointName) || '未命名知识点'
  const effective = `${Math.round(item.effectiveMastery)}%`
  const peak = `${Math.round(item.peakMastery)}%`
  const days = `${item.daysSinceLastPractice} 天`
  const urgency = formatUrgencyLabel(item.reviewUrgency)
  return `| ${point} | ${effective} | ${peak} | ${days} | ${urgency} | ${item.dueReviewCount} |`
}

/**
 * 将学生个人真实学习档案汇编为可阅读、可归档的 UTF-8 Markdown 复习讲义。
 * 严格基于真实数据渲染，不包含任何未作答标准答案或模型内部约束。
 */
export function buildReviewHandoutMarkdown(
  portfolio: StudyPortfolio,
  selection: ReviewHandoutSelection,
): string {
  const lines: string[] = []
  const courseTitle = sanitizeMarkdownHeading(portfolio.courseName || '全部启用课程')
  lines.push(`# ${courseTitle} · 个人考前复习讲义`)
  lines.push('')
  lines.push(`- 统计周期：${sanitizeMarkdownInline(portfolio.from)} 至 ${sanitizeMarkdownInline(portfolio.to)}（近 ${portfolio.days} 天）`)
  lines.push(`- 生成时间：${formatHandoutDateTime(portfolio.generatedAt)}`)
  lines.push('- 说明：本讲义基于个人真实阅读、练习、错题、费曼复述与笔记记录汇编生成，遗忘预警按确定性 14 天记忆半衰期规则估算。')

  const hasAnySection = Object.values(selection).some(Boolean)
  if (!hasAnySection) {
    lines.push('')
    lines.push('暂无勾选导出板块，请在页面勾选至少一项后再生成讲义。')
    return lines.join('\n')
  }

  if (selection.overview) {
    lines.push('')
    lines.push('## 一、学习概况与认知诊断摘要')
    lines.push('')
    lines.push(`- 课程阅读：已完成 **${portfolio.reading.completedSections} / ${portfolio.reading.totalSections}** 节（本期新增 ${portfolio.reading.completedInPeriod} 节）`)
    lines.push(`- 练习表现：作答 **${portfolio.practice.attempts}** 次，答对 **${portfolio.practice.correct}** 次（正确率 ${portfolio.practice.accuracy}%）`)
    lines.push(`- 间隔复习：复习 **${portfolio.reviews.reviews}** 次，答对 **${portfolio.reviews.correct}** 次（正确率 ${portfolio.reviews.accuracy}%）`)
    lines.push(`- 计划执行：完成 **${portfolio.plans.completedTasks} / ${portfolio.plans.totalTasks}** 项任务（累计 ${portfolio.plans.completedMinutes} / ${portfolio.plans.plannedMinutes} 分钟）`)
    if (portfolio.diagnosis) {
      const diag = portfolio.diagnosis
      lines.push('')
      lines.push(`### 最新认知诊断摘要（${sanitizeMarkdownHeading(diag.courseName)}）`)
      lines.push('')
      lines.push(`- 画像类型：**${sanitizeMarkdownInline(diag.profileLabel)}**（状态：${diag.status === 'COMPLETED' ? '已完成闭环' : '持续巩固中'}，达标阈值 ${Math.round(diag.thresholdPercent)}%）`)
      lines.push(`- 规则诊断说明：${sanitizeMarkdownInline(diag.overview)}`)
      if (diag.evidenceHighlights.length) {
        lines.push('- 关键薄弱信号：')
        for (const evidence of diag.evidenceHighlights) {
          lines.push(`  - ${sanitizeMarkdownInline(evidence)}`)
        }
      }
      if (diag.encouragement) {
        lines.push(`- 阶段复习建议：${sanitizeMarkdownInline(diag.encouragement)}`)
      }
    } else {
      lines.push('')
      lines.push('> 认知诊断摘要：暂无记录（可先前往「个性化导学」运行诊断）。')
    }
  }

  if (selection.retention) {
    lines.push('')
    lines.push('## 二、遗忘预警与薄弱知识点清单')
    lines.push('')
    if (portfolio.retentionWarnings.length) {
      lines.push('| 知识点 | 当前保持估值 | 历史峰值 | 距上次练习 | 复习状态 | 待复习错题 |')
      lines.push('| --- | --- | --- | --- | --- | --- |')
      for (const item of portfolio.retentionWarnings) {
        lines.push(formatRetentionLine(item))
      }
    } else {
      lines.push('暂无记录')
    }
  }

  if (selection.wrongQuestions) {
    lines.push('')
    lines.push('## 三、错题本归因总结')
    lines.push('')
    if (portfolio.wrongQuestions.length) {
      portfolio.wrongQuestions.forEach((wrong, index) => {
        const point = sanitizeMarkdownInline(wrong.pointName || '未关联知识点')
        const statusLabel = formatWrongStatusLabel(wrong.status)
        lines.push(`### ${index + 1}. [${point}] ${statusLabel}（累计错 ${wrong.wrongCount} 次）`)
        lines.push('')
        lines.push(`- 题干要点：${sanitizeMarkdownInline(wrong.stem)}`)
        lines.push(`- 归因类型：${sanitizeMarkdownInline(wrong.errorType || '待补充归因')}`)
        if (wrong.rootCause) {
          lines.push(`- 核心根因：${sanitizeMarkdownInline(wrong.rootCause)}`)
        }
        if (wrong.conceptContrast) {
          lines.push(`- 概念辨析：${sanitizeMarkdownInline(wrong.conceptContrast)}`)
        }
        if (wrong.relatedTriples.length) {
          lines.push(`- 关联图谱三元组：${wrong.relatedTriples.map(t => sanitizeMarkdownInline(t)).join('；')}`)
        }
        lines.push('')
      })
    } else {
      lines.push('暂无记录')
    }
  }

  if (selection.feynman) {
    lines.push('')
    lines.push('## 四、费曼自检遗漏点摘要')
    lines.push('')
    if (portfolio.feynmanRecords.length) {
      for (const rec of portfolio.feynmanRecords) {
        const point = sanitizeMarkdownInline(rec.pointName)
        lines.push(`- **${point}**（理解度 ${Math.round(rec.comprehensionScore)}%，覆盖 ${rec.coveredCount} / 遗漏 ${rec.missingCount} / 偏差 ${rec.misconceptionCount}）：${sanitizeMarkdownInline(rec.guidanceHint)}`)
      }
    } else {
      lines.push('暂无记录')
    }
  }

  if (selection.notes) {
    lines.push('')
    lines.push('## 五、个人学习笔记与收藏精华')
    lines.push('')
    lines.push('### 学习笔记要点')
    lines.push('')
    if (portfolio.notes.length) {
      for (const note of portfolio.notes) {
        const title = sanitizeMarkdownHeading(note.title || '未命名笔记')
        const tags = note.tags.length ? `（标签：${note.tags.map(t => sanitizeMarkdownInline(t)).join('、')}）` : ''
        const meta = [sanitizeMarkdownInline(note.courseName), sanitizeMarkdownInline(note.targetName)].filter(Boolean).join(' · ')
        lines.push(`- **${title}**${tags}${meta ? ` — ${meta}` : ''}`)
        lines.push(`  - 内容摘录：${sanitizeMarkdownInline(note.content)}`)
      }
    } else {
      lines.push('暂无记录')
    }
    lines.push('')
    lines.push('### 重点收藏清单')
    lines.push('')
    if (portfolio.bookmarks.length) {
      for (const bm of portfolio.bookmarks) {
        const kind = bm.targetType === 'SECTION' ? '课程小节' : '知识点'
        const meta = sanitizeMarkdownInline(bm.courseName)
        const entity = bm.graphEntity ? ` · 图谱实体：${sanitizeMarkdownInline(bm.graphEntity)}` : ''
        lines.push(`- [${kind}] **${sanitizeMarkdownInline(bm.title)}**（${meta}${entity}）`)
      }
    } else {
      lines.push('暂无记录')
    }
  }

  return lines.join('\n')
}
