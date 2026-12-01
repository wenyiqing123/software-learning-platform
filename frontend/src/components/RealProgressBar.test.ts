import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import RealProgressBar from './RealProgressBar.vue'

describe('RealProgressBar', () => {
  it('renders determinate bar with accessible attributes and scaled fill', () => {
    const wrapper = mount(RealProgressBar, {
      props: {
        visible: true,
        mode: 'determinate',
        status: 'active',
        value: 42.6,
        label: '正在导出报告',
        detail: '12.4 KB / 29.1 KB',
      },
    })

    const bar = wrapper.get('[role="progressbar"]')
    expect(bar.attributes('aria-valuenow')).toBe('43')
    expect(wrapper.get('[data-testid="real-progress-percent"]').text()).toBe('43%')
    expect(wrapper.get('[data-testid="real-progress-fill"]').attributes('style')).toContain('scaleX(0.426)')
    expect(wrapper.text()).toContain('正在导出报告')
    expect(wrapper.text()).toContain('12.4 KB / 29.1 KB')
    wrapper.unmount()
  })

  it('omits aria-valuenow and percentage in indeterminate mode', () => {
    const wrapper = mount(RealProgressBar, {
      props: {
        visible: true,
        mode: 'indeterminate',
        label: '服务端逐行校验中',
        detail: '2.4 KB',
      },
    })

    const bar = wrapper.get('[role="progressbar"]')
    expect(bar.attributes('aria-valuenow')).toBeUndefined()
    expect(wrapper.find('[data-testid="real-progress-percent"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="real-progress-indeterminate"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('renders multi-tone segments and legend in segmented mode', () => {
    const wrapper = mount(RealProgressBar, {
      props: {
        visible: true,
        mode: 'segmented',
        status: 'active',
        value: 62.5,
        label: '串行批量运行进度',
        segments: [
          { key: 'success', count: 4, tone: 'success', label: '成功', targetPercent: 50, displayPercent: 50 },
          { key: 'failed', count: 1, tone: 'danger', label: '失败', targetPercent: 12.5, displayPercent: 12.5 },
          { key: 'running', count: 1, tone: 'active', label: '运行中', targetPercent: 12.5, displayPercent: 12.5 },
          { key: 'pending', count: 2, tone: 'pending', label: '待执行', targetPercent: 25, displayPercent: 25 },
        ],
      },
    })

    const segs = wrapper.findAll('.real-progress-segment')
    expect(segs).toHaveLength(3)
    expect(segs[0].classes()).toContain('is-tone-success')
    expect(segs[1].classes()).toContain('is-tone-danger')
    expect(segs[2].classes()).toContain('is-tone-active')
    expect(wrapper.text()).toContain('成功 4')
    expect(wrapper.text()).toContain('失败 1')
    expect(wrapper.text()).toContain('运行中 1')
    expect(wrapper.text()).toContain('待执行 2')
    wrapper.unmount()
  })

  it('renders discrete milestones without fake percentages for SSE phases', () => {
    const wrapper = mount(RealProgressBar, {
      props: {
        visible: true,
        mode: 'stepped',
        showPercentage: false,
        milestones: [
          { key: 'connect', label: '连接服务', detail: '已连接', state: 'done' },
          { key: 'knowledge', label: '图谱检索', detail: '命中 6 条证据', state: 'done' },
          { key: 'delta', label: '流式生成', detail: '已接收 128 字', state: 'active' },
          { key: 'done', label: '整理完成', state: 'pending' },
        ],
      },
    })

    expect(wrapper.find('[data-testid="real-progress-percent"]').exists()).toBe(false)
    const items = wrapper.findAll('.real-progress-milestone-item')
    expect(items).toHaveLength(4)
    expect(items[1].classes()).toContain('is-done')
    expect(items[2].classes()).toContain('is-current')
    expect(wrapper.text()).toContain('命中 6 条证据')
    expect(wrapper.text()).toContain('已接收 128 字')
    wrapper.unmount()
  })

  it('applies error and canceled status semantics and hides cleanly when visible is false', () => {
    const errWrapper = mount(RealProgressBar, {
      props: { visible: true, status: 'error', value: 30, label: '导入失败' },
    })
    expect(errWrapper.get('.real-progress-root').classes()).toContain('is-error')
    errWrapper.unmount()

    const hiddenWrapper = mount(RealProgressBar, {
      props: { visible: false, value: 50 },
    })
    expect(hiddenWrapper.find('.real-progress-root').exists()).toBe(false)
    hiddenWrapper.unmount()
  })
})
