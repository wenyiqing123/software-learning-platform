<script setup lang="ts">
import { computed, reactive } from 'vue'
import { Download, Printer } from '@lucide/vue'
import type { StudyPortfolio } from '../api/types'
import {
  REVIEW_HANDOUT_SECTIONS,
  buildReviewHandoutFilename,
  buildReviewHandoutMarkdown,
  createDefaultHandoutSelection,
  formatHandoutDateTime,
  formatUrgencyLabel,
  formatWrongStatusLabel,
} from '../domain/reviewHandout'

const props = defineProps<{
  portfolio: StudyPortfolio
}>()

const selection = reactive(createDefaultHandoutSelection())

const hasSelectedSection = computed(() => Object.values(selection).some(Boolean))

function urgencyBadgeClass(urgency?: string): string {
  if (urgency === 'DUE') return 'handout-badge handout-badge-danger'
  if (urgency === 'FADING') return 'handout-badge handout-badge-warn'
  return 'handout-badge handout-badge-ok'
}

function wrongStatusBadgeClass(status?: string): string {
  return status === 'MASTERED'
    ? 'handout-badge handout-badge-ok'
    : 'handout-badge handout-badge-warn'
}

function exportMarkdown() {
  if (!hasSelectedSection.value) return
  const markdown = buildReviewHandoutMarkdown(props.portfolio, { ...selection })
  const blob = new Blob(['\uFEFF', markdown], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = buildReviewHandoutFilename(props.portfolio)
  link.click()
  URL.revokeObjectURL(url)
}

function printHandout() {
  if (!hasSelectedSection.value) return
  window.print()
}
</script>

<template>
  <section class="handout-workspace" data-testid="study-portfolio-handout">
    <div class="handout-controls no-print">
      <div class="handout-checks" role="group" aria-label="选择要纳入讲义的模块">
        <label
          v-for="sec in REVIEW_HANDOUT_SECTIONS"
          :key="sec.key"
          class="handout-check-item"
          :title="sec.description"
        >
          <input
            v-model="selection[sec.key]"
            type="checkbox"
            :data-testid="`handout-toggle-${sec.key}`"
          />
          <span>{{ sec.label }}</span>
        </label>
      </div>
      <div class="handout-control-actions">
        <button
          type="button"
          class="button button-outline"
          data-testid="handout-print-btn"
          :disabled="!hasSelectedSection"
          @click="printHandout"
        >
          <Printer :size="15" />
          打印 / 另存 PDF
        </button>
        <button
          type="button"
          class="button button-dark"
          data-testid="handout-export-md"
          :disabled="!hasSelectedSection"
          @click="exportMarkdown"
        >
          <Download :size="15" />
          导出 Markdown
        </button>
      </div>
    </div>

    <article class="handout-sheet">
      <header class="handout-sheet-header">
        <p class="handout-eyebrow">PERSONAL EXAM REVIEW HANDOUT</p>
        <h2>{{ portfolio.courseName || '全部启用课程' }} · 个人考前复习讲义</h2>
        <div class="handout-meta-row">
          <span>统计周期：{{ portfolio.from }} 至 {{ portfolio.to }}（近 {{ portfolio.days }} 天）</span>
          <span>汇总时间：{{ formatHandoutDateTime(portfolio.generatedAt) }}</span>
        </div>
        <p class="handout-compliance-note">
          本讲义基于本人真实学习过程数据汇编，遗忘风险按确定性 14 天记忆半衰期规则估算，仅作考前复盘参考。
        </p>
      </header>

      <p v-if="!hasSelectedSection" class="handout-empty-tip" data-testid="handout-no-selection">
        请至少勾选上方一个板块以生成讲义预览。
      </p>

      <section
        v-if="selection.overview"
        class="handout-section"
        data-testid="handout-section-overview"
      >
        <h3>一、学习概况与认知诊断摘要</h3>
        <div class="handout-overview-grid">
          <div class="handout-stat-box">
            <span>课程阅读</span>
            <strong>{{ portfolio.reading.completedSections }} / {{ portfolio.reading.totalSections }} 节</strong>
            <small>本期完成 {{ portfolio.reading.completedInPeriod }} 节</small>
          </div>
          <div class="handout-stat-box">
            <span>练习表现</span>
            <strong>{{ portfolio.practice.accuracy }}%</strong>
            <small>{{ portfolio.practice.correct }} / {{ portfolio.practice.attempts }} 次答对</small>
          </div>
          <div class="handout-stat-box">
            <span>间隔复习</span>
            <strong>{{ portfolio.reviews.accuracy }}%</strong>
            <small>{{ portfolio.reviews.correct }} / {{ portfolio.reviews.reviews }} 次答对</small>
          </div>
          <div class="handout-stat-box">
            <span>计划执行</span>
            <strong>{{ portfolio.plans.completedTasks }} / {{ portfolio.plans.totalTasks }}</strong>
            <small>完成 {{ portfolio.plans.completedMinutes }} 分钟</small>
          </div>
        </div>

        <div v-if="portfolio.diagnosis" class="handout-diagnosis-box">
          <div class="handout-diagnosis-head">
            <strong>{{ portfolio.diagnosis.profileLabel }}</strong>
            <span>{{ portfolio.diagnosis.courseName }} · 阈值 {{ Math.round(portfolio.diagnosis.thresholdPercent) }}%</span>
          </div>
          <p>{{ portfolio.diagnosis.overview }}</p>
          <ul v-if="portfolio.diagnosis.evidenceHighlights.length" class="handout-bullet-list">
            <li v-for="(item, idx) in portfolio.diagnosis.evidenceHighlights" :key="idx">{{ item }}</li>
          </ul>
          <p v-if="portfolio.diagnosis.encouragement" class="handout-encouragement">
            复习提示：{{ portfolio.diagnosis.encouragement }}
          </p>
        </div>
        <p v-else class="handout-empty-state">暂无记录（尚未生成认知诊断档案，可先前往个性化导学运行诊断）。</p>
      </section>

      <section
        v-if="selection.retention"
        class="handout-section"
        data-testid="handout-section-retention"
      >
        <h3>二、遗忘预警与薄弱知识点清单</h3>
        <div v-if="portfolio.retentionWarnings.length" class="handout-table-wrap">
          <table class="handout-table">
            <thead>
              <tr>
                <th scope="col">知识点</th>
                <th scope="col">当前保持估值</th>
                <th scope="col">历史峰值</th>
                <th scope="col">距上次练习</th>
                <th scope="col">复习优先级</th>
                <th scope="col">待复习题数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in portfolio.retentionWarnings" :key="item.pointId">
                <td>{{ item.pointName }}</td>
                <td>{{ Math.round(item.effectiveMastery) }}%</td>
                <td>{{ Math.round(item.peakMastery) }}%</td>
                <td>{{ item.daysSinceLastPractice }} 天</td>
                <td><span :class="urgencyBadgeClass(item.reviewUrgency)">{{ formatUrgencyLabel(item.reviewUrgency) }}</span></td>
                <td>{{ item.dueReviewCount }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="handout-empty-state">暂无记录</p>
      </section>

      <section
        v-if="selection.wrongQuestions"
        class="handout-section"
        data-testid="handout-section-wrongQuestions"
      >
        <h3>三、错题本归因总结</h3>
        <div v-if="portfolio.wrongQuestions.length" class="handout-card-stack">
          <div v-for="(wrong, idx) in portfolio.wrongQuestions" :key="wrong.wrongId" class="handout-subcard">
            <div class="handout-subcard-head">
              <strong>{{ idx + 1 }}. [{{ wrong.pointName || '未关联知识点' }}] {{ wrong.errorType }}</strong>
              <span :class="wrongStatusBadgeClass(wrong.status)">
                {{ formatWrongStatusLabel(wrong.status) }} · 错 {{ wrong.wrongCount }} 次
              </span>
            </div>
            <p class="handout-stem">{{ wrong.stem }}</p>
            <p v-if="wrong.rootCause" class="handout-detail-line">
              <strong>核心根因：</strong>{{ wrong.rootCause }}
            </p>
            <p v-if="wrong.conceptContrast" class="handout-detail-line">
              <strong>概念辨析：</strong>{{ wrong.conceptContrast }}
            </p>
            <div v-if="wrong.relatedTriples.length" class="handout-triple-list">
              <span v-for="(triple, tIdx) in wrong.relatedTriples" :key="tIdx" class="handout-triple-chip">
                {{ triple }}
              </span>
            </div>
          </div>
        </div>
        <p v-else class="handout-empty-state">暂无记录</p>
      </section>

      <section
        v-if="selection.feynman"
        class="handout-section"
        data-testid="handout-section-feynman"
      >
        <h3>四、费曼自检遗漏点摘要</h3>
        <div v-if="portfolio.feynmanRecords.length" class="handout-card-stack">
          <div v-for="rec in portfolio.feynmanRecords" :key="rec.recordId" class="handout-subcard">
            <div class="handout-subcard-head">
              <strong>{{ rec.pointName }}</strong>
              <span class="handout-badge handout-badge-info">
                理解度 {{ Math.round(rec.comprehensionScore) }}% · 覆盖 {{ rec.coveredCount }} / 遗漏 {{ rec.missingCount }} / 偏差 {{ rec.misconceptionCount }}
              </span>
            </div>
            <p class="handout-detail-line">{{ rec.guidanceHint }}</p>
          </div>
        </div>
        <p v-else class="handout-empty-state">暂无记录</p>
      </section>

      <section
        v-if="selection.notes"
        class="handout-section"
        data-testid="handout-section-notes"
      >
        <h3>五、个人学习笔记与收藏精华</h3>
        <div class="handout-notes-columns">
          <div class="handout-notes-block">
            <h4>学习笔记</h4>
            <div v-if="portfolio.notes.length" class="handout-card-stack">
              <div v-for="note in portfolio.notes" :key="note.noteId" class="handout-subcard">
                <div class="handout-subcard-head">
                  <strong>{{ note.title || '未命名笔记' }}</strong>
                  <span class="handout-meta-text">{{ note.courseName }}<template v-if="note.targetName"> · {{ note.targetName }}</template></span>
                </div>
                <p class="handout-detail-line">{{ note.content }}</p>
                <div v-if="note.tags.length" class="handout-triple-list">
                  <span v-for="tag in note.tags" :key="tag" class="handout-triple-chip"># {{ tag }}</span>
                </div>
              </div>
            </div>
            <p v-else class="handout-empty-state">暂无记录</p>
          </div>

          <div class="handout-notes-block">
            <h4>重点收藏</h4>
            <ul v-if="portfolio.bookmarks.length" class="handout-bookmark-list">
              <li v-for="bm in portfolio.bookmarks" :key="`${bm.targetType}-${bm.targetId}`">
                <strong>[{{ bm.targetType === 'SECTION' ? '课程小节' : '知识点' }}] {{ bm.title }}</strong>
                <span>{{ bm.courseName }}<template v-if="bm.graphEntity"> · 图谱实体：{{ bm.graphEntity }}</template></span>
              </li>
            </ul>
            <p v-else class="handout-empty-state">暂无记录</p>
          </div>
        </div>
      </section>
    </article>
  </section>
</template>

<style scoped>
.handout-workspace {
  display: grid;
  gap: 16px;
  min-width: 0;
}

.handout-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px 16px;
  padding: 14px 16px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
}

.handout-checks {
  display: flex;
  flex-wrap: wrap;
  gap: 10px 16px;
  min-width: 0;
}

.handout-check-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--text);
  font-size: var(--fs-small);
  font-weight: 500;
  cursor: pointer;
}

.handout-check-item input[type='checkbox'] {
  width: 15px;
  height: 15px;
  accent-color: var(--accent);
  cursor: pointer;
}

.handout-control-actions {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 8px;
}

.handout-sheet {
  display: grid;
  gap: 20px;
  min-width: 0;
  padding: 24px 28px;
  background: var(--surface);
  border: 1px solid var(--border-default);
  border-radius: var(--card-radius);
  box-shadow: var(--shadow-xs);
  overflow-wrap: anywhere;
}

.handout-sheet-header {
  display: grid;
  gap: 6px;
  padding-bottom: 16px;
  border-bottom: 2px solid var(--border-default);
}

.handout-eyebrow {
  margin: 0;
  color: var(--accent);
  font-size: var(--fs-caption);
  font-weight: 700;
  letter-spacing: 0.06em;
}

.handout-sheet-header h2 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-display);
  line-height: 1.35;
}

.handout-meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
  color: var(--text-muted);
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}

.handout-compliance-note {
  margin: 2px 0 0;
  color: var(--text-subtle);
  font-size: var(--fs-caption);
  line-height: 1.5;
}

.handout-empty-tip,
.handout-empty-state {
  margin: 0;
  padding: 12px 14px;
  background: var(--surface-soft);
  border-radius: var(--radius-sm);
  color: var(--text-muted);
  font-size: var(--fs-small);
}

.handout-section {
  display: grid;
  gap: 12px;
  min-width: 0;
  padding-bottom: 16px;
  border-bottom: 1px dashed var(--border-soft);
}

.handout-section:last-child {
  padding-bottom: 0;
  border-bottom: 0;
}

.handout-section h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-title-sm);
  line-height: 1.4;
}

.handout-section h4 {
  margin: 0 0 8px;
  color: var(--text);
  font-size: var(--fs-body);
}

.handout-overview-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.handout-stat-box {
  display: grid;
  gap: 4px;
  padding: 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-variant-numeric: tabular-nums;
}

.handout-stat-box span,
.handout-stat-box small {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-stat-box strong {
  color: var(--text);
  font-size: var(--fs-title);
}

.handout-diagnosis-box {
  display: grid;
  gap: 8px;
  padding: 14px 16px;
  background: var(--surface-soft);
  border-left: 3px solid var(--accent);
  border-radius: var(--radius-sm);
}

.handout-diagnosis-box p {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.handout-diagnosis-head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 6px 12px;
  font-size: var(--fs-body);
  color: var(--accent-strong);
}

.handout-diagnosis-head span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-bullet-list {
  margin: 0;
  padding-left: 18px;
  color: var(--text-muted);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.handout-encouragement {
  color: var(--accent-strong);
  font-weight: 500;
}

.handout-table-wrap {
  overflow-x: auto;
}

.handout-table {
  width: 100%;
  min-width: 520px;
  border-collapse: collapse;
  border: 1px solid var(--border-soft);
  font-size: var(--fs-small);
  font-variant-numeric: tabular-nums;
}

.handout-table th,
.handout-table td {
  padding: 9px 10px;
  text-align: left;
  border-bottom: 1px solid var(--border-soft);
}

.handout-table th {
  color: var(--text-muted);
  font-size: var(--fs-caption);
  font-weight: 600;
  background: var(--surface-soft);
}

.handout-card-stack {
  display: grid;
  gap: 10px;
  min-width: 0;
}

.handout-subcard {
  display: grid;
  gap: 6px;
  min-width: 0;
  padding: 12px 14px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
}

.handout-subcard-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 12px;
  font-size: var(--fs-body);
  color: var(--text);
}

.handout-stem,
.handout-detail-line {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.handout-meta-text {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 600;
  white-space: nowrap;
}

.handout-badge-danger {
  color: var(--danger);
  background: var(--danger-soft);
}

.handout-badge-warn {
  color: var(--warning-strong);
  background: var(--warning-soft);
}

.handout-badge-ok {
  color: var(--success);
  background: var(--success-soft);
}

.handout-badge-info {
  color: var(--accent-strong);
  background: var(--accent-soft);
}

.handout-triple-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.handout-triple-chip {
  padding: 2px 8px;
  background: var(--surface-tint);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

.handout-notes-columns {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

.handout-notes-block {
  min-width: 0;
}

.handout-bookmark-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: grid;
  gap: 8px;
}

.handout-bookmark-list li {
  display: grid;
  gap: 2px;
  padding: 10px 12px;
  background: var(--surface-soft);
  border: 1px solid var(--border-soft);
  border-radius: var(--radius-sm);
  font-size: var(--fs-small);
}

.handout-bookmark-list li span {
  color: var(--text-muted);
  font-size: var(--fs-caption);
}

@media (max-width: 900px) {
  .handout-overview-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 900px) {
  .handout-notes-columns {
    grid-template-columns: 1fr;
  }

  .handout-sheet {
    padding: 16px;
  }
}

@media (max-width: 620px) {
  .handout-overview-grid {
    grid-template-columns: 1fr;
  }
}
</style>
