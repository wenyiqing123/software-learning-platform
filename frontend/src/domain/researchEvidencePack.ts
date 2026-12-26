import type {
  AgentObservabilityOverview,
  EvaluationComparisonReport,
  EvaluationSummary,
} from '../api/types'

export interface ResearchEvidencePackInput {
  evaluations: EvaluationSummary[]
  compareReport?: EvaluationComparisonReport | null
  observability?: AgentObservabilityOverview | null
  exportedAt?: Date
}

export interface ResearchEvidencePackSnapshot {
  schemaVersion: string
  exportedAt: string
  privacyAndAcademicNotice: string
  evaluations: {
    conditionCount: number
    rows: EvaluationSummary[]
    comparison: EvaluationComparisonReport | null
  }
  agentObservability: {
    available: boolean
    summary: AgentObservabilityOverview['summary'] | null
    faithfulness: AgentObservabilityOverview['faithfulness'] | null
    scaffolding: AgentObservabilityOverview['scaffolding'] | null
    runtimeResilience: AgentObservabilityOverview['runtimeResilience'] | null
  }
}

const COMPLIANCE_NOTICE =
  '本数据包仅包含去标识化匿名聚合统计，不含学生姓名、用户名、userId、私人笔记或问答原文；指标严格为描述性汇总、规则代理核验或非参数检验结果，样本不足（n < 3）时诚实标注，不作普遍因果宣称。'

function fmtNum(value?: number | null, digits = 2): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '—'
  return value.toFixed(digits)
}

function fmtPct(value?: number | null): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '—'
  return `${(value * 100).toFixed(1)}%`
}

/** 构建去标识化匿名科研实证 JSON 快照（可直接作为论文第 5 章实验可复现附录） */
export function buildResearchEvidencePackJson(input: ResearchEvidencePackInput): string {
  const exportedAt = (input.exportedAt ?? new Date()).toISOString()
  const obs = input.observability ?? null
  const snapshot: ResearchEvidencePackSnapshot = {
    schemaVersion: 'slp-evidence-pack-v1',
    exportedAt,
    privacyAndAcademicNotice: COMPLIANCE_NOTICE,
    evaluations: {
      conditionCount: input.evaluations.length,
      rows: input.evaluations,
      comparison: input.compareReport ?? null,
    },
    agentObservability: {
      available: Boolean(obs),
      summary: obs?.summary ?? null,
      faithfulness: obs?.faithfulness ?? null,
      scaffolding: obs?.scaffolding ?? null,
      runtimeResilience: obs?.runtimeResilience ?? null,
    },
  }
  return JSON.stringify(snapshot, null, 2)
}

/** 构建去标识化匿名科研实证 Markdown 报告（可直接粘贴至毕业论文实验分析章节） */
export function buildResearchEvidencePackMarkdown(input: ResearchEvidencePackInput): string {
  const exportedAt = (input.exportedAt ?? new Date()).toISOString().slice(0, 19).replace('T', ' ')
  const lines: string[] = [
    '# 知序学习平台 · 论文实证数据包（匿名聚合快照）',
    '',
    `- 导出时间：${exportedAt}`,
    '- 数据口径：slp-evidence-pack-v1（零编造、零个人身份字段）',
    `- 合规声明：${COMPLIANCE_NOTICE}`,
    '',
    '## 一、去标识化学习评估分组汇总与 Paas 效率',
    '',
  ]

  if (!input.evaluations.length) {
    lines.push('_当前暂无已完成学习评估记录。_', '')
  } else {
    lines.push(
      '| 实验条件 | n | 前测均值 | 后测均值 | 增益均值 | Paas 效率 E | R_GCL | 顺序 (A→B / B→A) |',
      '| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |',
    )
    for (const row of input.evaluations) {
      lines.push(
        `| ${row.conditionKey} | ${row.sampleCount} | ${fmtNum(row.meanPreScore, 2)} | ${fmtNum(row.meanPostScore, 2)} | ${fmtNum(row.meanGain, 2)} | ${fmtNum(row.meanInstructionalEfficiency, 2)} | ${fmtPct(row.meanGermaneLoadRatio)} | ${row.orderABCount ?? 0} / ${row.orderBACount ?? 0} |`,
      )
    }
    lines.push('')
  }

  lines.push('## 二、双条件非参数统计检验', '')
  const cmp = input.compareReport
  if (!cmp) {
    lines.push('_尚未执行或暂无可对比的双条件检验结果。_', '')
  } else {
    lines.push(
      `- 对比条件：${cmp.conditionA} (n=${cmp.sampleCountA}) vs ${cmp.conditionB} (n=${cmp.sampleCountB}) · 配对参与者 ${cmp.pairedParticipants} 人`,
      '',
      '| 维度 | nA / nB | 中位数差 | Mann-Whitney U / p | Cliff\'s δ | Hedges\' g | 配对 Wilcoxon |',
      '| --- | ---: | ---: | ---: | ---: | ---: | ---: |',
    )
    for (const m of cmp.metrics || []) {
      const mw = m.status === 'INSUFFICIENT_SAMPLE'
        ? '样本不足 (n < 3)'
        : `${fmtNum(m.mannWhitneyU, 2)} / ${fmtNum(m.mannWhitneyPValue, 4)}`
      const wilc = m.pairedN >= 5 && m.wilcoxonPValue != null
        ? `${fmtNum(m.wilcoxonW, 2)} / ${fmtNum(m.wilcoxonPValue, 4)}`
        : `配对样本不足 (${m.pairedN})`
      lines.push(
        `| ${m.metricLabel} | ${m.nA} / ${m.nB} | ${fmtNum(m.medianDiff, 2)} | ${mw} | ${m.status === 'INSUFFICIENT_SAMPLE' ? '—' : fmtNum(m.cliffsDelta, 3)} | ${m.status === 'INSUFFICIENT_SAMPLE' ? '—' : fmtNum(m.hedgesG, 3)} | ${wilc} |`,
      )
    }
    lines.push('')
  }

  lines.push('## 三、智能体观测台：符号证据忠实度（规则代理）与元认知支架汇总', '')
  const obs = input.observability
  if (!obs) {
    lines.push('_导出时智能体观测台数据暂不可用（诚实留空，未填充占位值）。_', '')
  } else {
    lines.push(
      `- 总运行次数：${obs.summary.totalRuns}（成功 ${obs.summary.successRuns} / 降级 ${obs.summary.degradedRuns} / 失败 ${obs.summary.failedRuns}）`,
      `- 平均耗时：${fmtNum(obs.summary.avgDurationMs, 0)} ms（P95 ${fmtNum(obs.summary.p95DurationMs, 0)} ms）`,
    )
    if (obs.faithfulness) {
      lines.push(
        `- KG-FVA 符号证据忠实度（规则代理）：已核验 ${obs.faithfulness.auditedRuns} 轮 · 支持率 ${fmtPct(obs.faithfulness.avgSymbolicEntailment)} · 净忠实度 ${fmtPct(obs.faithfulness.avgNetFidelity)} · 三元组覆盖 ${fmtPct(obs.faithfulness.avgTripleCoverage)}`,
      )
    }
    if (obs.scaffolding) {
      lines.push(
        `- LAS-SRL 元认知支架：P ${obs.scaffolding.planningTurns} / M ${obs.scaffolding.monitoringTurns} / A ${obs.scaffolding.adjustingTurns} / F ${obs.scaffolding.fadedTurns} · 完整闭环 ${obs.scaffolding.completedPmaLoops} 次 · 卡壳恢复率 ${fmtPct(obs.scaffolding.stallRecoveryRate)}`,
      )
    }
    lines.push('')
  }

  return lines.join('\n')
}
