export interface ShortcutEntry {
  keys: string[]
  separator?: string
  label: string
}

export interface ShortcutGroup {
  id: string
  title: string
  items: ShortcutEntry[]
}

const EDITABLE_SELECTOR = 'input, textarea, select, [contenteditable], .el-input__inner, .el-textarea__inner'

function isNodeEditable(node: unknown): boolean {
  if (!node || typeof Element === 'undefined' || !(node instanceof Element)) return false
  if ((node as HTMLElement).isContentEditable) return true
  if (node.matches(EDITABLE_SELECTOR)) return true
  return Boolean(node.closest('input, textarea, select, [contenteditable="true"], [contenteditable=""]'))
}

/** 严格判断当前键盘事件是否发生于可编辑控件或输入法组合态，避免输入 `?` 误触快捷键弹窗 */
export function isEditableShortcutContext(event: KeyboardEvent): boolean {
  if (event.isComposing || event.keyCode === 229) return true
  if (event.ctrlKey || event.metaKey || event.altKey) return true
  if (isNodeEditable(event.target)) return true
  if (typeof document !== 'undefined' && isNodeEditable(document.activeElement)) return true
  return false
}

export function getShortcutGroups(role?: string): ShortcutGroup[] {
  const isAdmin = role === 'ADMIN'
  const groups: ShortcutGroup[] = [
    {
      id: 'global',
      title: '全局导航与界面控制',
      items: [
        {
          keys: ['Ctrl', 'K'],
          label: isAdmin
            ? '打开全局命令面板（直达 13 项工作台 Tab、待处理答疑与图谱缺口，macOS 为 ⌘ + K）'
            : '打开全局命令面板（检索课程、微课、错题、历史会话或开关番茄专注计时，macOS 为 ⌘ + K）',
        },
        { keys: ['?'], label: '打开或关闭当前快捷键速查浮层' },
        { keys: ['Esc'], label: '关闭当前弹窗、抽屉、浮层或退出全屏画布' },
      ],
    },
  ]

  if (!isAdmin) {
    groups.push(
      {
        id: 'tutor',
        title: 'AI 学习助教',
        items: [
          { keys: ['Enter'], label: '发送当前提问（输入法选词期间自动拦截）' },
          { keys: ['Shift', 'Enter'], label: '在多行提问框内插入换行' },
        ],
      },
      {
        id: 'exam',
        title: '限时模拟考场',
        items: [
          { keys: ['1', '4'], separator: '~', label: '在模拟考场中快速选择或切换当前题目选项' },
          { keys: ['←', '→'], separator: '/', label: '在模拟考场中切换上一题或下一题' },
        ],
      },
      {
        id: 'review',
        title: '到期复习',
        items: [
          { keys: ['1', '9'], separator: '~', label: '在到期复习中快速选择或切换当前题目选项' },
          { keys: ['Enter'], label: '提交判题后按回车进入下一道待复习错题' },
        ],
      },
      {
        id: 'flashcards',
        title: '概念闪卡主动回忆',
        items: [
          { keys: ['Space'], label: '翻转卡片查看参考要点与学习目标（正面可点「三元组骨架提示」按需揭晓关系）' },
          { keys: ['←', '→'], separator: '/', label: '切换上一张或下一张概念闪卡' },
          { keys: ['1', '4'], separator: '~', label: '翻面后按重记 / 较难 / 记得 / 熟练直接评分' },
        ],
      },
      {
        id: 'study',
        title: '课程阅读与知识图谱',
        items: [
          { keys: ['Ctrl', 'K'], label: '跨课程检索知识点、微课、笔记，或直达薄弱边诊断（/knowledge?weakEdges=1）' },
          { keys: ['Esc'], label: '关闭记笔记弹窗或退出图谱点阵全屏视图' },
        ],
      },
    )
  }

  return groups
}
