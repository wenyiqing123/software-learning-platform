import type { GoldenEvalReport } from '../api/types'

function escapeLatex(text: string): string {
  return String(text ?? '')
    .replace(/\\/g, '\\textbackslash{}')
    .replace(/([&%$#_{}])/g, '\\$1')
    .replace(/~/g, '\\textasciitilde{}')
    .replace(/\^/g, '\\textasciicircum{}')
}

function pct1(ratio: number): string {
  const safe = Number.isFinite(ratio) ? ratio * 100 : 0
  return `${(Math.round(safe * 10) / 10).toFixed(1)}%`
}

function num4(value: number): string {
  const safe = Number.isFinite(value) ? value : 0
  return safe.toFixed(4)
}

/**
 * 生成可直接粘贴至毕业论文第 5 章的 LaTeX booktabs 三线实证对比表。
 */
export function buildGoldenEvalLatexTable(report: GoldenEvalReport): string {
  const rows = report.suites.map((s) => [
    escapeLatex(s.suiteLabel),
    `${s.passedCases} / ${s.totalCases}`,
    escapeLatex(pct1(s.accuracy)),
    num4(s.precision),
    num4(s.recall),
    num4(s.f1Score),
    `${s.durationMs}`,
  ].join(' & ') + ' \\\\')

  const totalLine = [
    '\\textbf{合计 / 宏平均（Macro）}',
    `\\textbf{${report.passedCases} / ${report.totalCases}}`,
    `\\textbf{${escapeLatex(pct1(report.passRate))}}`,
    '—',
    '—',
    `\\textbf{${num4(report.macroF1)}}`,
    `\\textbf{${report.durationMs}}`,
  ].join(' & ') + ' \\\\'

  return [
    '\\begin{table}[htbp]',
    '  \\centering',
    `  \\caption{智能体确定性内核离线黄金基准回归评测结果（版本 ${escapeLatex(report.benchmarkVersion)}，0 LLM Token）}`,
    '  \\label{tab:agent-golden-eval}',
    '  \\begin{tabular}{lcccccc}',
    '    \\toprule',
    '    评测模块套件 & 通过/总数 & 准确率 & Precision & Recall & F1 & 耗时(ms) \\\\',
    '    \\midrule',
    ...rows.map((r) => `    ${r}`),
    '    \\midrule',
    `    ${totalLine}`,
    '    \\bottomrule',
    '  \\end{tabular}',
    '\\end{table}',
  ].join('\n')
}

/**
 * 生成 Markdown 格式的离线黄金基准实证评测报告（含失败样例附录）。
 */
export function buildGoldenEvalMarkdown(report: GoldenEvalReport): string {
  const lines: string[] = [
    '# 智能体确定性内核离线黄金集回归报告',
    '',
    `- **基准版本**：\`${report.benchmarkVersion}\``,
    `- **评测时间**：\`${report.evaluatedAt}\``,
    `- **总体通过率**：**${report.passedCases} / ${report.totalCases}（${pct1(report.passRate)}）**`,
    `- **宏平均 F1（Macro-F1）**：**${num4(report.macroF1)}**`,
    `- **全量确定性耗时**：\`${report.durationMs} ms\`（0 外部大模型 Token 消耗）`,
    '',
    '## 一、六大确定性模块分项评测表',
    '',
    '| 评测模块套件 | 通过 / 总数 | 准确率 | Precision | Recall | F1 | 耗时 (ms) |',
    '| --- | :---: | :---: | :---: | :---: | :---: | :---: |',
  ]

  for (const s of report.suites) {
    lines.push(
      `| ${s.suiteLabel} | ${s.passedCases} / ${s.totalCases} | ${pct1(s.accuracy)} | ${num4(s.precision)} | ${num4(s.recall)} | ${num4(s.f1Score)} | ${s.durationMs} |`,
    )
  }

  lines.push(
    `| **合计 / 宏平均** | **${report.passedCases} / ${report.totalCases}** | **${pct1(report.passRate)}** | — | — | **${num4(report.macroF1)}** | **${report.durationMs}** |`,
  )

  if (report.failures.length > 0) {
    lines.push('', '## 二、未通过样例明细', '')
    for (const f of report.failures) {
      lines.push(`- \`[${f.caseId}]\`（${f.suiteKey}）${f.description}：期望 \`${f.expected}\`，实测 \`${f.actual}\``)
    }
  } else {
    lines.push('', '> 全部黄金基准用例 100% 通过，零回归偏差。')
  }

  return lines.join('\n')
}
