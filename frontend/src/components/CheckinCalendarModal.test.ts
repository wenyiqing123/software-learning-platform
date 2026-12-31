import { afterEach, describe, expect, it } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { CheckinActionResult, CheckinBadgeItem, CheckinSummary } from '../api/types'
import { resetModalManagerForTests } from '../domain/springModalManager'
import CheckinCalendarModal from './CheckinCalendarModal.vue'

function makeBadges(): CheckinBadgeItem[] {
  return [
    {
      code: 'FIRST_CHECKIN',
      name: '初启知序',
      description: '累计签到达到 1 天',
      unlocked: true,
      unlockedAt: '2026-12-20T09:12:00',
      progressCurrent: 1,
      progressTarget: 1,
    },
    {
      code: 'STREAK_3',
      name: '三日成习',
      description: '最长连续签到达到 3 天',
      unlocked: true,
      unlockedAt: '2026-12-25T10:00:00',
      progressCurrent: 3,
      progressTarget: 3,
    },
    {
      code: 'STREAK_7',
      name: '七日坚守',
      description: '最长连续签到达到 7 天',
      unlocked: false,
      unlockedAt: null,
      progressCurrent: 4,
      progressTarget: 7,
    },
    {
      code: 'STREAK_21',
      name: '廿一养成',
      description: '最长连续签到达到 21 天',
      unlocked: false,
      unlockedAt: null,
      progressCurrent: 4,
      progressTarget: 21,
    },
    {
      code: 'GOLDEN_5',
      name: '星光求知',
      description: '累计金星学习日达到 5 天',
      unlocked: false,
      unlockedAt: null,
      progressCurrent: 3,
      progressTarget: 5,
    },
    {
      code: 'POINTS_100',
      name: '百学积微',
      description: '累计签到积分达到 100 分',
      unlocked: false,
      unlockedAt: null,
      progressCurrent: 65,
      progressTarget: 100,
    },
  ]
}

function makeSummary(overrides: Partial<CheckinSummary> = {}): CheckinSummary {
  return {
    today: '2026-12-31',
    month: '2026-12',
    checkedInToday: false,
    qualifiedToday: false,
    qualifiedReason: null,
    todayPointsEarned: 0,
    totalPoints: 65,
    totalCheckinDays: 9,
    totalQualifiedDays: 3,
    currentStreak: 4,
    longestStreak: 6,
    streakAtRisk: true,
    dailyTip: '软件测试小贴士：等价类划分配合边界值分析，能以最少用例覆盖最易出错的临界点。',
    days: [
      {
        date: '2026-12-28',
        source: 'AUTO_STUDY',
        studyQualified: true,
        qualifiedReason: 'QUIZ',
        pointsEarned: 15,
      },
      {
        date: '2026-12-29',
        source: 'MANUAL',
        studyQualified: false,
        qualifiedReason: null,
        pointsEarned: 5,
      },
    ],
    weekDays: [],
    badges: makeBadges(),
    nextBadge: {
      code: 'STREAK_7',
      name: '七日坚守',
      progressCurrent: 4,
      progressTarget: 7,
    },
    ...overrides,
  }
}

afterEach(() => {
  resetModalManagerForTests()
  document.body.innerHTML = ''
  document.body.style.overflow = ''
})

describe('CheckinCalendarModal and CheckinBadgeGrid', () => {
  it('renders nothing when closed and renders accessible dialog when open', async () => {
    const wrapper = mount(CheckinCalendarModal, {
      attachTo: document.body,
      props: {
        open: false,
        summary: makeSummary(),
      },
    })

    expect(document.body.querySelector('[role="dialog"]')).toBeNull()

    await wrapper.setProps({ open: true })
    await flushPromises()

    const dialog = document.body.querySelector('[role="dialog"]')
    expect(dialog).not.toBeNull()
    expect(dialog!.getAttribute('aria-modal')).toBe('true')
    expect(dialog!.getAttribute('aria-label')).toBe('每日签到与学习日历')
    expect(dialog!.textContent).toContain('连续签到 4 天')
    expect(dialog!.textContent).toContain('65')

    wrapper.unmount()
  })

  it('renders month calendar cells with golden, manual, and unchecked states and correct Monday offset', async () => {
    const wrapper = mount(CheckinCalendarModal, {
      attachTo: document.body,
      props: {
        open: true,
        summary: makeSummary(),
      },
    })
    await flushPromises()

    const dialog = document.body.querySelector('[data-testid="checkin-calendar-dialog"]')!
    // 2026-12-01 是星期二，周一为第一列，因此前置 1 个占位格
    const leadingSpacers = dialog.querySelectorAll('[data-spacer="leading"]')
    expect(leadingSpacers).toHaveLength(1)

    // 验证 WAI-ARIA 1.2 grid -> row -> columnheader/gridcell 层级完整性
    const grid = dialog.querySelector('[role="grid"]')!
    expect(grid).not.toBeNull()
    const columnHeaders = Array.from(dialog.querySelectorAll('[role="columnheader"]'))
    expect(columnHeaders).toHaveLength(7)
    for (const header of columnHeaders) {
      const row = header.closest('[role="row"]')
      expect(row).not.toBeNull()
      expect(grid.contains(row)).toBe(true)
    }

    const gridCells = Array.from(dialog.querySelectorAll('[role="gridcell"]'))
    expect(gridCells).toHaveLength(35)
    for (const cell of gridCells) {
      const row = cell.closest('[role="row"]')
      expect(row).not.toBeNull()
      expect(grid.contains(row)).toBe(true)
    }

    const dayCells = dialog.querySelectorAll('.checkin-day-cell')
    expect(dayCells).toHaveLength(31)

    const goldenCell = dialog.querySelector('[data-date="2026-12-28"]')!
    expect(goldenCell.getAttribute('aria-label')).toContain('金星学习日')
    expect(goldenCell.classList.contains('is-golden')).toBe(true)
    expect(goldenCell.querySelector('svg')).not.toBeNull()

    const manualCell = dialog.querySelector('[data-date="2026-12-29"]')!
    expect(manualCell.getAttribute('aria-label')).toContain('基础签到日')
    expect(manualCell.classList.contains('is-manual')).toBe(true)
    expect(manualCell.querySelector('svg')).not.toBeNull()

    const uncheckedCell = dialog.querySelector('[data-date="2026-12-27"]')!
    expect(uncheckedCell.getAttribute('aria-label')).toContain('未签到')
    expect(uncheckedCell.classList.contains('is-unchecked')).toBe(true)

    const todayCell = dialog.querySelector('[data-date="2026-12-31"]')!
    expect(todayCell.classList.contains('is-today')).toBe(true)
    expect(todayCell.getAttribute('aria-current')).toBe('date')

    wrapper.unmount()
  })

  it('never renders any makeup UI text anywhere in the modal', async () => {
    const wrapper = mount(CheckinCalendarModal, {
      attachTo: document.body,
      props: {
        open: true,
        summary: makeSummary(),
      },
    })
    await flushPromises()

    const dialog = document.body.querySelector('[data-testid="checkin-calendar-dialog"]')!
    expect(dialog.textContent).not.toContain('补签')
    expect(dialog.textContent).not.toContain('SM-2')

    wrapper.unmount()
  })

  it('emits checkin when clicking submit button and shows streak risk hint', async () => {
    const wrapper = mount(CheckinCalendarModal, {
      attachTo: document.body,
      props: {
        open: true,
        summary: makeSummary({ checkedInToday: false, streakAtRisk: true }),
      },
    })
    await flushPromises()

    const dialog = document.body.querySelector('[data-testid="checkin-calendar-dialog"]')!
    expect(dialog.textContent).toContain('今日签到即可延续连续签到')

    const submitBtn = dialog.querySelector<HTMLButtonElement>('[data-testid="checkin-modal-submit"]')!
    expect(submitBtn.textContent).toContain('立即签到 +5')
    submitBtn.click()
    await flushPromises()

    expect(wrapper.emitted('checkin')).toHaveLength(1)

    await wrapper.setProps({
      summary: makeSummary({ checkedInToday: true, qualifiedToday: false, todayPointsEarned: 5, streakAtRisk: false }),
    })
    await flushPromises()
    expect(dialog.textContent).toContain('今日已基础签到 (+5)')
    expect(dialog.textContent).toContain('1 次闪卡')

    await wrapper.setProps({
      summary: makeSummary({
        checkedInToday: true,
        qualifiedToday: true,
        qualifiedReason: 'READING',
        todayPointsEarned: 15,
        streakAtRisk: false,
      }),
    })
    await flushPromises()
    expect(dialog.textContent).toContain('今日已点亮金星 (+15)')
    expect(dialog.textContent).toContain('课程阅读')

    wrapper.unmount()
  })

  it('emits change-month with previous YYYY-MM and disables next month at current month', async () => {
    const wrapper = mount(CheckinCalendarModal, {
      attachTo: document.body,
      props: {
        open: true,
        summary: makeSummary({ month: '2026-01', today: '2026-12-31' }),
      },
    })
    await flushPromises()

    const prevBtn = document.body.querySelector<HTMLButtonElement>('[data-testid="checkin-prev-month"]')!
    const nextBtn = document.body.querySelector<HTMLButtonElement>('[data-testid="checkin-next-month"]')!
    const calendarPanel = document.body.querySelector('.checkin-calendar-panel')!
    expect(calendarPanel.getAttribute('aria-busy')).toBe('false')
    expect(nextBtn.disabled).toBe(false)

    prevBtn.click()
    await flushPromises()
    expect(wrapper.emitted('change-month')?.[0]).toEqual(['2025-12'])

    nextBtn.click()
    await flushPromises()
    expect(wrapper.emitted('change-month')?.[1]).toEqual(['2026-02'])

    await wrapper.setProps({ loading: true })
    await flushPromises()
    expect(calendarPanel.getAttribute('aria-busy')).toBe('true')
    await wrapper.setProps({ loading: false, summary: makeSummary({ month: '2026-12', today: '2026-12-31T23:59:59+08:00' }) })
    await flushPromises()
    expect(calendarPanel.getAttribute('aria-busy')).toBe('false')
    expect(nextBtn.disabled).toBe(true)
    expect(document.body.querySelector('[data-date="2026-12-31"]')?.classList.contains('is-today')).toBe(true)

    wrapper.unmount()
  })

  it('closes on Escape only when open and stops listening after close', async () => {
    const wrapper = mount(CheckinCalendarModal, {
      attachTo: document.body,
      props: {
        open: false,
        summary: makeSummary(),
      },
    })

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
    await flushPromises()
    expect(wrapper.emitted('close')).toBeUndefined()

    await wrapper.setProps({ open: true })
    await flushPromises()

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
    await flushPromises()
    expect(wrapper.emitted('close')).toHaveLength(1)

    await wrapper.setProps({ open: false })
    await flushPromises()
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
    await flushPromises()
    expect(wrapper.emitted('close')).toHaveLength(1)

    wrapper.unmount()
  })

  it('renders lastReward newly unlocked badge banner, daily tip, error banner, and all 6 badges', async () => {
    const summary = makeSummary({ checkedInToday: true, todayPointsEarned: 5 })
    const lastReward: CheckinActionResult = {
      alreadyCheckedIn: false,
      pointsAwarded: 5,
      newlyUnlockedBadges: [summary.badges[0]!, summary.badges[1]!],
      summary,
    }

    const wrapper = mount(CheckinCalendarModal, {
      attachTo: document.body,
      props: {
        open: true,
        summary,
        lastReward,
        error: '网络稍有波动，请稍后重试',
      },
    })
    await flushPromises()

    const dialog = document.body.querySelector('[data-testid="checkin-calendar-dialog"]')!
    const rewardBanner = dialog.querySelector('[data-testid="checkin-reward-banner"]')!
    expect(rewardBanner.textContent).toContain('今日签到成功 +5 分')
    expect(rewardBanner.textContent).toContain('初启知序')
    expect(rewardBanner.textContent).toContain('三日成习')

    expect(dialog.textContent).toContain('网络稍有波动，请稍后重试')
    expect(dialog.textContent).toContain(summary.dailyTip)

    const badgeCards = dialog.querySelectorAll('.checkin-badge-card')
    expect(badgeCards).toHaveLength(6)
    expect(badgeCards[0]!.textContent).toContain('初启知序')
    expect(badgeCards[0]!.textContent).toContain('已解锁')
    expect(badgeCards[0]!.textContent).toContain('1 / 1')
    expect(badgeCards[2]!.textContent).toContain('七日坚守')
    expect(badgeCards[2]!.textContent).toContain('4 / 7')
    expect(badgeCards[2]!.querySelector('[role="progressbar"]')?.getAttribute('aria-valuenow')).toBe('57')

    wrapper.unmount()
  })
})
