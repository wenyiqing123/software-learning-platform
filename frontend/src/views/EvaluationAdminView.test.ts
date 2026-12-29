import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import EvaluationAdminView from './EvaluationAdminView.vue'

const learning = vi.hoisted(() => ({
  evaluationSummary: vi.fn(),
  exportEvaluationSummary: vi.fn(),
  compareEvaluations: vi.fn(),
  evaluationLoadCalibration: vi.fn(),
  fetchAgentObservabilityOverview: vi.fn(),
}))
vi.mock('../api/client', () => ({
  learningApi: learning,
  apiError: vi.fn((_cause: unknown, fallback: string) => fallback),
}))

beforeEach(() => {
  vi.resetAllMocks()
  learning.evaluationSummary.mockResolvedValue([{
    conditionKey: 'METHODS', sampleCount: 12,
    meanPreScore: 3.5, medianPreScore: 4, stddevPreScore: 1.1, iqrPreScore: 2,
    meanPostScore: 7.5, medianPostScore: 8, stddevPostScore: 0.9, iqrPostScore: 1,
    meanDelayedScore: 7, medianDelayedScore: 7, stddevDelayedScore: 0.5, iqrDelayedScore: 1,
    meanGain: 4,
    meanEffort: 4.2, medianEffort: 4, stddevEffort: 1.2, iqrEffort: 2,
    meanElapsedSeconds: 96, medianElapsedSeconds: 90, stddevElapsedSeconds: 12, iqrElapsedSeconds: 18,
    feedbackCount: 10,
  }])
  learning.exportEvaluationSummary.mockResolvedValue(new Blob(['participant,condition\nanon-001,METHODS']))
  vi.stubGlobal('URL', { ...URL, createObjectURL: vi.fn(() => 'blob:anonymous-export'), revokeObjectURL: vi.fn() })
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
})

describe('EvaluationAdminView', () => {
  it('renders grouped descriptive statistics with semantic table caption and scope without identity', async () => {
    const wrapper = mount(EvaluationAdminView)
    await flushPromises()
    expect(wrapper.text()).toContain('METHODS')
    expect(wrapper.text()).toContain('12')
    expect(wrapper.text()).toContain('3.5 / 4')
    expect(wrapper.text()).toContain('SD 1.1 · IQR 2')
    expect(wrapper.text()).toContain('+4')
    expect(wrapper.text()).toContain('SD 0.5 · IQR 1')

    // 验证原生语义表格、caption 与 scope
    const table = wrapper.find('table')
    expect(table.exists()).toBe(true)
    const caption = wrapper.find('caption')
    expect(caption.exists()).toBe(true)
    expect(caption.text()).toContain('描述性统计')

    const thCols = wrapper.findAll('th[scope="col"]')
    expect(thCols.length).toBeGreaterThanOrEqual(8)
    expect(wrapper.find('th[scope="row"]').text()).toContain('问答方法对照')
    expect(wrapper.find('th[scope="row"]').text()).toContain('METHODS')

    // 严禁输出用户身份或原始回答
    expect(wrapper.text()).not.toContain('userId')
    expect(wrapper.text()).not.toContain('userName')
    expect(wrapper.text()).not.toContain('学生姓名')
    expect(wrapper.text()).not.toContain('原始回答')
    wrapper.unmount()
  })

  it('requests the anonymized export from the admin API without leaking identity', async () => {
    const wrapper = mount(EvaluationAdminView)
    await flushPromises()
    await wrapper.get('button.button-dark').trigger('click')
    await flushPromises()
    expect(learning.exportEvaluationSummary).toHaveBeenCalledOnce()
    wrapper.unmount()
  })

  it('renders ICL, ECL, and GCL mean columns and new scaffolding condition filter options', async () => {
    learning.evaluationSummary.mockResolvedValueOnce([{
      conditionKey: 'HYBRID_AMS_PMS', sampleCount: 16,
      meanPreScore: 60, medianPreScore: 61, stddevPreScore: 8, iqrPreScore: 10,
      meanPostScore: 82, medianPostScore: 83, stddevPostScore: 7, iqrPostScore: 9,
      meanDelayedScore: 79, medianDelayedScore: 80, stddevDelayedScore: 6, iqrDelayedScore: 8,
      meanGain: 22,
      meanEffort: 4.5, medianEffort: 4, stddevEffort: 1.1, iqrEffort: 1.5,
      meanIcl: 4.1, meanEcl: 2.3, meanGcl: 5.8,
      meanElapsedSeconds: 180, medianElapsedSeconds: 175, stddevElapsedSeconds: 20, iqrElapsedSeconds: 25,
      feedbackCount: 14,
    }])
    const wrapper = mount(EvaluationAdminView)
    await flushPromises()

    const headers = wrapper.findAll('th[scope="col"]').map(th => th.text())
    expect(headers).toContain('ICL 均值 (1–7)')
    expect(headers).toContain('ECL 均值 (1–7)')
    expect(headers).toContain('GCL 均值 (1–7)')
    expect(wrapper.text()).toContain('4.1')
    expect(wrapper.text()).toContain('2.3')
    expect(wrapper.text()).toContain('5.8')
    expect(wrapper.text()).toContain('AMS + PMS 混合脚手架')
    expect(wrapper.text()).toContain('自主性分层与学习闭环（PAIRS-SRL）')
    wrapper.unmount()
  })

  it('renders Paas instructional efficiency E, order balance audit, and two-condition non-parametric comparison panel with INSUFFICIENT_SAMPLE honesty', async () => {
    learning.evaluationSummary.mockResolvedValueOnce([
      {
        conditionKey: 'HYBRID_AMS_PMS',
        sampleCount: 12,
        meanPreScore: 60,
        medianPreScore: 60,
        stddevPreScore: 8,
        iqrPreScore: 10,
        meanPostScore: 82,
        medianPostScore: 83,
        stddevPostScore: 7,
        iqrPostScore: 9,
        meanGain: 22,
        meanEffort: 4.0,
        medianEffort: 4,
        stddevEffort: 1.0,
        iqrEffort: 1.5,
        meanElapsedSeconds: 150,
        medianElapsedSeconds: 145,
        stddevElapsedSeconds: 18,
        iqrElapsedSeconds: 20,
        feedbackCount: 10,
        meanInstructionalEfficiency: 0.64,
        medianInstructionalEfficiency: 0.58,
        meanZPerformance: 0.45,
        meanZEffort: -0.45,
        meanGermaneLoadRatio: 0.48,
        orderABCount: 6,
        orderBACount: 6,
        orderBalanceStatus: 'BALANCED',
      },
      {
        conditionKey: 'METHODS',
        sampleCount: 2,
        meanPreScore: 59,
        medianPreScore: 59,
        stddevPreScore: 5,
        iqrPreScore: 5,
        meanPostScore: 70,
        medianPostScore: 70,
        stddevPostScore: 6,
        iqrPostScore: 6,
        meanGain: 11,
        meanEffort: 6.2,
        medianEffort: 6,
        stddevEffort: 0.8,
        iqrEffort: 1,
        meanElapsedSeconds: 210,
        medianElapsedSeconds: 210,
        stddevElapsedSeconds: 15,
        iqrElapsedSeconds: 15,
        feedbackCount: 2,
        meanInstructionalEfficiency: -0.64,
        medianInstructionalEfficiency: -0.64,
        meanZPerformance: -0.45,
        meanZEffort: 0.45,
        meanGermaneLoadRatio: 0.31,
        orderABCount: 2,
        orderBACount: 0,
        orderBalanceStatus: 'IMBALANCED',
      },
    ])
    learning.compareEvaluations.mockResolvedValueOnce({
      conditionA: 'HYBRID_AMS_PMS',
      conditionB: 'METHODS',
      sampleCountA: 12,
      sampleCountB: 2,
      pairedParticipants: 2,
      orderBalance: {
        conditionAOrderAB: 6,
        conditionAOrderBA: 6,
        conditionABalanceStatus: 'BALANCED',
        conditionBOrderAB: 2,
        conditionBOrderBA: 0,
        conditionBBalanceStatus: 'IMBALANCED',
      },
      metrics: [
        {
          metricKey: 'postScore',
          metricLabel: '后测成绩',
          status: 'OK',
          nA: 12,
          nB: 8,
          meanA: 82,
          meanB: 70,
          medianA: 83,
          medianB: 70,
          medianDiff: 13,
          mannWhitneyU: 16.5,
          mannWhitneyZ: -2.41,
          mannWhitneyPValue: 0.0158,
          cliffsDelta: 0.656,
          cliffsMagnitude: 'LARGE',
          hedgesG: 1.12,
          pairedN: 6,
          pairedMedianDiff: 11.5,
          wilcoxonW: 1.0,
          wilcoxonPValue: 0.0312,
        },
        {
          metricKey: 'instructionalEfficiency',
          metricLabel: 'Paas 相对教学效率 E',
          status: 'INSUFFICIENT_SAMPLE',
          nA: 12,
          nB: 2,
          medianDiff: 1.22,
          pairedN: 2,
        },
      ],
      complianceNotice: '仅反映当前已采集样本的条件分布与非参数统计检验结果，不构成普遍因果结论。',
    })

    const wrapper = mount(EvaluationAdminView)
    await flushPromises()

    expect(learning.compareEvaluations).toHaveBeenCalledWith('HYBRID_AMS_PMS', 'METHODS')
    const effGrid = wrapper.get('[data-testid="eval-efficiency-grid"]')
    expect(effGrid.text()).toContain('0.64 / 0.58')
    expect(effGrid.text()).toContain('48.0%')
    expect(effGrid.text()).toContain('顺序平衡')
    expect(effGrid.text()).toContain('顺序失衡')

    const comparePanel = wrapper.get('[data-testid="eval-compare-panel"]')
    expect(comparePanel.text()).toContain('16.50 / p=0.0158')
    expect(comparePanel.text()).toContain('0.656')
    expect(comparePanel.text()).toContain('大')
    expect(comparePanel.text()).toContain('1.00 / p=0.0312')
    expect(wrapper.get('[data-testid="eval-insufficient-badge"]').text()).toContain('样本不足')
    expect(wrapper.get('[data-testid="eval-compare-compliance"]').text()).toContain('不构成普遍因果结论')
    expect(comparePanel.text()).not.toContain('userId')
    wrapper.unmount()
  })

  it('exports anonymous research evidence pack as Markdown and JSON snapshots', async () => {
    learning.fetchAgentObservabilityOverview.mockRejectedValueOnce(new Error('offline'))
    const wrapper = mount(EvaluationAdminView)
    await flushPromises()

    await wrapper.get('[data-testid="eval-export-pack-md"]').trigger('click')
    await flushPromises()
    await wrapper.get('[data-testid="eval-export-pack-json"]').trigger('click')
    await flushPromises()

    expect(learning.fetchAgentObservabilityOverview).toHaveBeenCalledTimes(2)
    expect(URL.createObjectURL).toHaveBeenCalledTimes(2)
    expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('warns when observability fetch fails during evidence pack export', async () => {
    learning.fetchAgentObservabilityOverview.mockRejectedValueOnce(new Error('obs offline'))
    const wrapper = mount(EvaluationAdminView)
    await flushPromises()

    await wrapper.get('[data-testid="eval-export-pack-md"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="eval-pack-warning"]').text()).toContain('智能体运行观测数据暂不可用')
    wrapper.unmount()
  })

  it('renders Paas quadrant scatter container when >=2 valid z-score points exist and honest empty state when SD=0/missing', async () => {
    learning.evaluationSummary.mockResolvedValueOnce([
      { conditionKey: 'AMS_ADAPTIVE', sampleCount: 6, feedbackCount: 6, meanZPerformance: 0.52, meanZEffort: -0.41, meanInstructionalEfficiency: 0.658 },
      { conditionKey: 'METHODS', sampleCount: 6, feedbackCount: 6, meanZPerformance: -0.35, meanZEffort: 0.44, meanInstructionalEfficiency: -0.559 },
    ])
    const validWrapper = mount(EvaluationAdminView)
    await flushPromises()
    expect(validWrapper.find('[data-testid="eval-paas-scatter-canvas"]').exists()).toBe(true)
    expect(validWrapper.find('[data-testid="eval-paas-scatter-export"]').exists()).toBe(true)
    validWrapper.unmount()

    learning.evaluationSummary.mockResolvedValueOnce([
      { conditionKey: 'METHODS', sampleCount: 2, feedbackCount: 2, meanZPerformance: null, meanZEffort: null },
    ])
    const emptyWrapper = mount(EvaluationAdminView)
    await flushPromises()
    expect(emptyWrapper.get('[data-testid="eval-paas-scatter-empty"]').text()).toContain('有效标准化坐标点不足 2 组')
    expect(emptyWrapper.find('[data-testid="eval-paas-scatter-canvas"]').exists()).toBe(false)
    emptyWrapper.unmount()
  })

  it('renders 3D cognitive load cross-calibration 4 quadrants and Spearman correlation chips with null honesty and isolates errors', async () => {
    learning.evaluationLoadCalibration.mockResolvedValueOnce({
      totalCompletedSessions: 18,
      calibratedThreeDimSessions: 15,
      spearmanEclVsGain: -0.462,
      spearmanGclVsGain: 0.584,
      spearmanElapsedVsEffort: null,
      extraneousFrictionAlertCount: 2,
      illusionOfCompetenceCount: 3,
      academicBoundaryNote: '基于任务耗时、前后测表现与三维主观量表（ICL/ECL/GCL）的无侵入式观察性交叉参考，不构成普遍因果结论。',
      quadrants: [
        { quadrantCode: 'OPTIMAL_GERMANE_SYNERGY', quadrantLabel: '高效关联投入', count: 6, sharePercent: 40.0 },
        { quadrantCode: 'PRODUCTIVE_INTRINSIC_CHALLENGE', quadrantLabel: '高挑战有效攻坚', count: 4, sharePercent: 26.7 },
        { quadrantCode: 'ILLUSION_OF_COMPETENCE', quadrantLabel: '低负荷低增益预警', count: 3, sharePercent: 20.0 },
        { quadrantCode: 'EXTRANEOUS_FRICTION_OVERLOAD', quadrantLabel: '外在负荷摩擦预警', count: 2, sharePercent: 13.3 },
      ],
      byCondition: [],
    })

    const wrapper = mount(EvaluationAdminView)
    await flushPromises()

    expect(learning.evaluationLoadCalibration).toHaveBeenCalledWith(undefined)
    const calPanel = wrapper.get('[data-testid="eval-load-calibration-panel"]')
    expect(calPanel.text()).toContain('高效关联投入')
    expect(calPanel.text()).toContain('高挑战有效攻坚')
    expect(calPanel.text()).toContain('低负荷低增益预警')
    expect(calPanel.text()).toContain('外在负荷摩擦预警')
    expect(calPanel.text()).toContain('40.0%')
    expect(calPanel.text()).toContain('ECL vs 增益')
    expect(calPanel.text()).toContain('-0.462')
    expect(calPanel.text()).toContain('GCL vs 增益')
    expect(calPanel.text()).toContain('0.584')
    expect(calPanel.text()).toContain('任务用时 vs 主观努力')
    expect(calPanel.text()).toContain('样本不足')
    expect(calPanel.text()).toContain('不构成普遍因果结论')
    wrapper.unmount()

    // 接口异常时容错隔离，绝不阻断主表渲染
    learning.evaluationLoadCalibration.mockRejectedValueOnce(new Error('calibration endpoint offline'))
    const isolatedWrapper = mount(EvaluationAdminView)
    await flushPromises()
    expect(isolatedWrapper.find('table').exists()).toBe(true)
    expect(isolatedWrapper.text()).toContain('METHODS')
    isolatedWrapper.unmount()
  })
})
