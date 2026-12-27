import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TutorWorkspaceDrawer from './TutorWorkspaceDrawer.vue'

describe('TutorWorkspaceDrawer', () => {
  const sampleWorkspace = {
    sessionId: '1',
    totalBytes: 512,
    fileCount: 2,
    maxFiles: 10,
    maxSessionBytes: 1048576,
    files: [
      {
        filename: '需求分析讲义.md',
        extension: '.md',
        sizeBytes: 320,
        revision: 2,
        summary: '补充父子图数据流平衡要点',
        content: '### 需求分析\n- 数据流图遵循父子图平衡\n- <script>alert(1)</script>',
        lastDiffPreview: '--- previous\n+++ current\n@@ -2,1 +2,2 @@\n- - 数据流图\n+ - 数据流图遵循父子图平衡',
        addedLines: 1,
        removedLines: 1,
        revisions: [
          {
            revision: 1,
            action: 'CREATED',
            summary: '初始创建讲义',
            diffPreview: '+ ### 需求分析',
            addedLines: 1,
            removedLines: 0,
            updatedAt: '2026-12-15T08:00:00Z',
          },
          {
            revision: 2,
            action: 'PATCHED',
            summary: '补充父子图数据流平衡要点',
            diffPreview: '--- previous\n+++ current\n@@ -2,1 +2,2 @@\n- - 数据流图\n+ - 数据流图遵循父子图平衡',
            addedLines: 1,
            removedLines: 1,
            updatedAt: '2026-12-15T08:02:00Z',
          },
        ],
        updatedAt: '2026-12-15T08:02:00Z',
      },
      {
        filename: '复习清单.csv',
        extension: '.csv',
        sizeBytes: 192,
        revision: 1,
        summary: '导出薄弱点复习表',
        content: '知识点,优先级\n数据流图,高',
        lastDiffPreview: '+ 知识点,优先级',
        addedLines: 2,
        removedLines: 0,
        revisions: [
          {
            revision: 1,
            action: 'CREATED',
            summary: '导出薄弱点复习表',
            diffPreview: '+ 知识点,优先级',
            addedLines: 2,
            removedLines: 0,
            updatedAt: '2026-12-15T08:05:00Z',
          },
        ],
        updatedAt: '2026-12-15T08:05:00Z',
      },
    ],
  }

  const courses = [
    { id: 3, code: 'SE', name: '软件工程', term: '2026 秋', description: '' },
    { id: 4, code: 'DB', name: '数据库', term: '2026 秋', description: '' },
  ]
  const points = [
    { id: 12, courseId: 3, chapterId: 1, name: '数据流图', graphEntity: '数据流图', mastery: 45, sortOrder: 1 },
    { id: 25, courseId: 4, chapterId: 2, name: '事务隔离', graphEntity: '事务隔离', mastery: 60, sortOrder: 1 },
  ]

  it('safely previews markdown and csv, switches to unified diff, downloads, and saves note with selected course and point', async () => {
    const wrapper = mount(TutorWorkspaceDrawer, {
      props: {
        open: true,
        workspace: sampleWorkspace,
        courses,
        knowledgePoints: points,
        defaultCourseId: 3,
      },
    })

    const preview = wrapper.get('[data-testid="tutor-workspace-preview"]')
    expect(preview.text()).toContain('数据流图遵循父子图平衡')
    expect(preview.find('script').exists()).toBe(false)

    await wrapper.get('[data-testid="tutor-workspace-tab-diff"]').trigger('click')
    const diffBox = wrapper.get('[data-testid="tutor-workspace-diff"]')
    expect(diffBox.text()).toContain('补充父子图数据流平衡要点')
    expect(diffBox.text()).toContain('+ - 数据流图遵循父子图平衡')

    await wrapper.get('[data-testid="tutor-workspace-file-复习清单.csv"]').trigger('click')
    await wrapper.get('[data-testid="tutor-workspace-tab-preview"]').trigger('click')
    expect(wrapper.get('.ws-csv-table').text()).toContain('数据流图')

    await wrapper.get('[data-testid="tutor-workspace-download"]').trigger('click')
    expect(wrapper.emitted('download')?.[0]).toEqual(['复习清单.csv'])

    await wrapper.get('[data-testid="tutor-workspace-save-note-toggle"]').trigger('click')
    await wrapper.get('[data-testid="tutor-workspace-note-course"]').setValue(4)
    expect(wrapper.get('[data-testid="tutor-workspace-note-point"]').text()).toContain('事务隔离')
    await wrapper.get('[data-testid="tutor-workspace-save-note-submit"]').trigger('click')

    const emittedSave = wrapper.emitted('save-note')?.[0]?.[0] as {
      filename: string
      request: { courseId: number; knowledgePointId: number; title?: string; tags?: string[] }
    }
    expect(emittedSave.filename).toBe('复习清单.csv')
    expect(emittedSave.request.courseId).toBe(4)
    expect(emittedSave.request.knowledgePointId).toBe(25)
  })

  it('renders clear empty state when workspace has no files', () => {
    const wrapper = mount(TutorWorkspaceDrawer, {
      props: {
        open: true,
        workspace: { sessionId: '1', totalBytes: 0, fileCount: 0, maxFiles: 10, maxSessionBytes: 1048576, files: [] },
      },
    })
    expect(wrapper.get('[data-testid="tutor-workspace-empty"]').text()).toContain('当前会话尚无工作区产物')
  })

  it('supports IDEA split pane resizing, list collapse/restore memory, keyboard adjustment, and outer drawer pull-to-close', async () => {
    const dispatchPointer = (target: EventTarget, type: string, clientX: number) => {
      const ev = new MouseEvent(type, { clientX, button: 0, bubbles: true, cancelable: true })
      target.dispatchEvent(ev)
    }

    const wrapper = mount(TutorWorkspaceDrawer, {
      props: {
        open: true,
        workspace: sampleWorkspace,
        courses,
        knowledgePoints: points,
        defaultCourseId: 3,
      },
      attachTo: document.body,
    })

    const drawerEl = wrapper.get('[data-testid="tutor-workspace-drawer"]').element as HTMLElement
    const listPane = wrapper.get('[data-testid="tutor-workspace-list-pane"]')
    const paneResizer = wrapper.get('[data-testid="tutor-workspace-pane-resizer"]')
    const edgeResizer = wrapper.get('[data-testid="tutor-workspace-edge-resizer"]')

    expect(wrapper.find('[data-testid="tutor-workspace-split"]').exists()).toBe(true)
    expect(wrapper.get('.ws-file-list').attributes('role')).toBe('list')
    expect(drawerEl.style.getPropertyValue('--ws-list-width')).toBe('228px')

    // 向右拖拽中间分界线 60px，应加宽列表至 288px
    dispatchPointer(paneResizer.element, 'pointerdown', 300)
    dispatchPointer(window, 'pointermove', 360)
    dispatchPointer(window, 'pointerup', 360)
    await wrapper.vm.$nextTick()
    expect(drawerEl.style.getPropertyValue('--ws-list-width')).toBe('288px')

    // 键盘 ← 微调减小 16px，再拖动越过折叠阈值收起列表，展开时记忆恢复原宽
    await paneResizer.trigger('keydown', { key: 'ArrowLeft' })
    expect(drawerEl.style.getPropertyValue('--ws-list-width')).toBe('272px')

    dispatchPointer(paneResizer.element, 'pointerdown', 350)
    dispatchPointer(window, 'pointermove', 120)
    dispatchPointer(window, 'pointerup', 120)
    await wrapper.vm.$nextTick()
    expect(listPane.classes()).toContain('is-collapsed')
    expect(drawerEl.style.getPropertyValue('--ws-list-width')).toBe('0px')

    await wrapper.get('[data-testid="tutor-workspace-list-toggle"]').trigger('click')
    expect(listPane.classes()).not.toContain('is-collapsed')
    expect(drawerEl.style.getPropertyValue('--ws-list-width')).toBe('272px')

    await paneResizer.trigger('dblclick')
    expect(drawerEl.style.getPropertyValue('--ws-list-width')).toBe('228px')

    // 外缘向左拉宽抽屉 +80px，向外向右推过关闭阈值触发关闭事件
    const beforeW = Number.parseInt(drawerEl.style.getPropertyValue('--ws-drawer-width'), 10)
    dispatchPointer(edgeResizer.element, 'pointerdown', 500)
    dispatchPointer(window, 'pointermove', 420)
    dispatchPointer(window, 'pointerup', 420)
    await wrapper.vm.$nextTick()
    const widenedW = Number.parseInt(drawerEl.style.getPropertyValue('--ws-drawer-width'), 10)
    expect(widenedW).toBeGreaterThan(beforeW)
    expect(wrapper.emitted('width-change')?.some(([w]) => w === widenedW)).toBe(true)

    dispatchPointer(edgeResizer.element, 'pointerdown', 420)
    dispatchPointer(window, 'pointermove', 1100)
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toContain('松手收起抽屉')
    dispatchPointer(window, 'pointerup', 1100)
    expect(wrapper.emitted('close')).toBeTruthy()

    wrapper.unmount()
  })

  it('supports local learning directory mount controls, silent fallback, file attach, and HITL local diff confirmation', async () => {
    const unsupportedWrapper = mount(TutorWorkspaceDrawer, {
      props: {
        open: true,
        workspace: sampleWorkspace,
        localSupported: false,
      },
    })
    expect(unsupportedWrapper.get('[data-testid="tutor-local-dir-band"]').text()).toContain('暂不支持目录直连')
    expect(unsupportedWrapper.find('[data-testid="tutor-local-dir-mount"]').exists()).toBe(false)
    expect(unsupportedWrapper.find('[data-testid="tutor-workspace-preview-local-write"]').exists()).toBe(false)

    const mountedWrapper = mount(TutorWorkspaceDrawer, {
      props: {
        open: true,
        workspace: sampleWorkspace,
        localSupported: true,
        localMounted: true,
        localDirectoryName: '软工复习笔记本',
        localWritable: true,
        localFiles: [
          {
            name: '需求分析笔记.md',
            extension: '.md',
            sizeBytes: 340,
            lastModified: 1700000000000,
            oversized: false,
            handle: {} as never,
          },
          {
            name: '超大资料.txt',
            extension: '.txt',
            sizeBytes: 300_000,
            lastModified: 1700000000000,
            oversized: true,
            handle: {} as never,
          },
        ],
        attachedLocalFilenames: [],
        pendingLocalWrite: null,
      },
    })

    expect(mountedWrapper.get('[data-testid="tutor-local-dir-name"]').text()).toBe('软工复习笔记本')
    expect(mountedWrapper.get('[data-testid="tutor-local-file-list"]').text()).toContain('超 256 KB')

    await mountedWrapper.get('[data-testid="tutor-local-chip-需求分析笔记.md"]').trigger('click')
    expect(mountedWrapper.emitted('attach-local-file')?.[0]).toEqual(['需求分析笔记.md'])

    await mountedWrapper.get('[data-testid="tutor-workspace-preview-local-write"]').trigger('click')
    expect(mountedWrapper.emitted('preview-local-write')?.[0]).toMatchObject([{ filename: '需求分析讲义.md' }])

    // 切入 A1 全高审核视图后，不再与双栏预览和重复 Diff 同屏拥挤堆叠
    await mountedWrapper.setProps({
      pendingLocalWrite: {
        filename: '需求分析讲义.md',
        directoryName: '软工复习笔记本',
        mode: 'OVERWRITE',
        beforeText: '旧',
        afterText: '新',
        diff: {
          changed: true,
          addedLines: 1,
          removedLines: 1,
          diffText: '--- a\n+++ b\n@@ -1,1 +1,1 @@\n- 旧\n+ 新',
          lines: [
            { id: 0, kind: 'meta', text: '--- 本机原版' },
            { id: 1, kind: 'meta', text: '+++ AI 建议版' },
            { id: 2, kind: 'hunk', text: '@@ -1,1 +1,1 @@' },
            { id: 3, kind: 'del', text: '- 旧' },
            { id: 4, kind: 'add', text: '+ 新' },
          ],
          degraded: false,
        },
        confirming: false,
        error: '',
      },
    })

    expect(mountedWrapper.find('[data-testid="tutor-workspace-split"]').exists()).toBe(false)
    expect(mountedWrapper.find('[data-testid="tutor-local-dir-band"]').exists()).toBe(false)

    const diffCard = mountedWrapper.get('[data-testid="tutor-local-diff-card"]')
    expect(diffCard.text()).toContain('覆盖更新')
    expect(diffCard.text()).toContain('+1 / -1')
    expect(diffCard.text()).toContain('本机原版 -> AI 工作区建议版')

    // 支持切换左右并排 Split Diff 对照
    await mountedWrapper.get('[data-testid="tutor-local-diff-layout-split"]').trigger('click')
    const splitDiff = mountedWrapper.get('[data-testid="tutor-local-split-diff"]')
    expect(splitDiff.text()).toContain('本机原版 (需求分析讲义.md)')
    expect(splitDiff.text()).toContain('旧')
    expect(splitDiff.text()).toContain('新')

    // Escape 在审核视图中优先返回工作区而非关闭整个抽屉
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await mountedWrapper.vm.$nextTick()
    expect(mountedWrapper.emitted('cancel-local-write')).toHaveLength(1)
    expect(mountedWrapper.emitted('close')).toBeUndefined()

    await mountedWrapper.get('[data-testid="tutor-local-write-confirm"]').trigger('click')
    expect(mountedWrapper.emitted('confirm-local-write')).toHaveLength(1)

    await mountedWrapper.get('[data-testid="tutor-local-write-cancel"]').trigger('click')
    expect(mountedWrapper.emitted('cancel-local-write')).toHaveLength(2)
  })

  it('renders target selector and mapping hint when synced artifact maps to an existing local file', async () => {
    const wrapper = mount(TutorWorkspaceDrawer, {
      props: {
        open: true,
        workspace: sampleWorkspace,
        localSupported: true,
        localMounted: true,
        localDirectoryName: '软工复习',
        localWritable: true,
        localFiles: [
          {
            name: 'test.txt',
            extension: '.txt',
            sizeBytes: 32,
            lastModified: 1700000000000,
            oversized: false,
            handle: {} as never,
          },
          {
            name: '需求分析笔记.md',
            extension: '.md',
            sizeBytes: 340,
            lastModified: 1700000000000,
            oversized: false,
            handle: {} as never,
          },
        ],
        pendingLocalWrite: {
          filename: 'test.txt',
          sourceFilename: 'mysql的存储引擎学习笔记.txt',
          matchedReason: 'UNIQUE_EXTENSION',
          directoryName: '软工复习',
          mode: 'OVERWRITE',
          beforeText: '123',
          afterText: 'InnoDB',
          diff: {
            changed: true,
            addedLines: 1,
            removedLines: 1,
            diffText: '--- a\n+++ b\n@@ -1,1 +1,1 @@\n- 123\n+ InnoDB',
            lines: [
              { id: 0, kind: 'del', text: '- 123' },
              { id: 1, kind: 'add', text: '+ InnoDB' },
            ],
            degraded: false,
          },
          confirming: false,
          error: '',
        },
      },
    })

    const select = wrapper.get('[data-testid="tutor-local-write-target"]')
    expect((select.element as HTMLSelectElement).value).toBe('test.txt')
    expect(wrapper.get('[data-testid="tutor-local-match-hint"]').text()).toContain('mysql的存储引擎学习笔记.txt')
    expect(wrapper.get('[data-testid="tutor-local-match-hint"]').text()).toContain('test.txt')

    await select.setValue('mysql的存储引擎学习笔记.txt')
    expect(wrapper.emitted('change-local-write-target')?.[0]).toEqual(['mysql的存储引擎学习笔记.txt'])
  })

  it('requires inline confirmation before emitting delete-file from toolbar or list row and locks while deleting', async () => {
    const wrapper = mount(TutorWorkspaceDrawer, {
      props: {
        open: true,
        workspace: sampleWorkspace,
        courses,
        knowledgePoints: points,
      },
    })

    // 1. 点击工具栏删除按钮 -> 展开二次确认条，点击取消不触发 delete-file
    expect(wrapper.find('[data-testid="tutor-workspace-delete-confirm-bar"]').exists()).toBe(false)
    await wrapper.get('[data-testid="tutor-workspace-delete"]').trigger('click')
    const bar = wrapper.get('[data-testid="tutor-workspace-delete-confirm-bar"]')
    expect(bar.text()).toContain('需求分析讲义.md')
    expect(wrapper.emitted('delete-file')).toBeUndefined()

    await wrapper.get('[data-testid="tutor-workspace-delete-cancel"]').trigger('click')
    expect(wrapper.find('[data-testid="tutor-workspace-delete-confirm-bar"]').exists()).toBe(false)

    // 2. 点击列表中第二行（复习清单.csv）的删除图标 -> 自动切换激活该文件并弹出确认条，确认后抛出准确文件名
    await wrapper.get('[data-testid="tutor-workspace-delete-row-复习清单.csv"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-workspace-delete-confirm-bar"]').text()).toContain('复习清单.csv')
    await wrapper.get('[data-testid="tutor-workspace-delete-confirm"]').trigger('click')
    expect(wrapper.emitted('delete-file')).toEqual([['复习清单.csv']])

    // 3. deletingFilename 匹配时禁用确认/取消与行删除按钮防止重复提交
    await wrapper.setProps({ deletingFilename: '复习清单.csv' })
    expect(wrapper.get('[data-testid="tutor-workspace-delete-confirm"]').text()).toContain('删除中')
    expect((wrapper.get('[data-testid="tutor-workspace-delete-confirm"]').element as HTMLButtonElement).disabled).toBe(true)
    expect((wrapper.get('[data-testid="tutor-workspace-delete"]').element as HTMLButtonElement).disabled).toBe(true)
  })

  it('renders restore-permission action, unreferenced overwrite alert, 3-state sync badges, and unsynced delete notice', async () => {
    const wrapper = mount(TutorWorkspaceDrawer, {
      props: {
        open: true,
        localSupported: true,
        localMounted: false,
        localNeedsPermissionRestore: true,
        localDirectoryName: '软工笔记',
        workspace: {
          sessionId: '7',
          totalBytes: 300,
          fileCount: 3,
          maxFiles: 10,
          maxSessionBytes: 1048576,
          files: [
            {
              filename: 'a_synced.md',
              extension: '.md',
              sizeBytes: 100,
              revision: 1,
              updatedAt: '2026-06-01T10:00:00',
              summary: '已同步文件',
              lastDiffPreview: '',
              addedLines: 3,
              removedLines: 0,
              content: '# A',
              revisions: [],
            },
            {
              filename: 'b_outdated.md',
              extension: '.md',
              sizeBytes: 100,
              revision: 2,
              updatedAt: '2026-06-01T10:05:00',
              summary: '待同步文件',
              lastDiffPreview: '',
              addedLines: 2,
              removedLines: 1,
              content: '# B new',
              revisions: [],
            },
            {
              filename: 'c_only.md',
              extension: '.md',
              sizeBytes: 100,
              revision: 1,
              updatedAt: '2026-06-01T10:10:00',
              summary: '仅工作区文件',
              lastDiffPreview: '',
              addedLines: 1,
              removedLines: 0,
              content: '# C only',
              revisions: [],
            },
          ],
        },
        workspaceSyncStatuses: {
          'a_synced.md': { status: 'SYNCED', localFilename: 'a_synced.md' },
          'b_outdated.md': { status: 'OUTDATED', localFilename: 'b_outdated.md' },
          'c_only.md': { status: 'WORKSPACE_ONLY' },
        },
      },
    })

    // 1. 需恢复授权状态按钮与事件触发
    const restoreBtn = wrapper.get('[data-testid="tutor-local-dir-restore"]')
    expect(restoreBtn.text()).toContain('恢复授权')
    await restoreBtn.trigger('click')
    expect(wrapper.emitted('restore-local-dir-permission')).toHaveLength(1)

    // 2. 未引用同名覆写告警横幅
    await wrapper.setProps({
      localMounted: true,
      localNeedsPermissionRestore: false,
      pendingLocalWrite: {
        filename: 'a_synced.md',
        directoryName: '软工笔记',
        mode: 'OVERWRITE',
        sourceFilename: 'a_synced.md',
        matchedReason: 'EXACT',
        unreferencedOverwriteWarning: true,
        beforeText: '# 原文',
        afterText: '# 新文',
        diff: {
          changed: true,
          addedLines: 1,
          removedLines: 1,
          diffText: '-# 原文\n+# 新文',
          degraded: false,
          lines: [
            { id: 1, kind: 'del', text: '-# 原文' },
            { id: 2, kind: 'add', text: '+# 新文' },
          ],
        },
        confirming: false,
        error: '',
      },
    })
    expect(wrapper.get('[data-testid="tutor-local-overwrite-warning"]').text()).toContain('未读取该本机原文件全文')
    await wrapper.setProps({ pendingLocalWrite: null })

    // 3. 三态同步徽章 + 删除未同步产物二次确认附加警示
    await wrapper.get('[data-testid="tutor-workspace-file-a_synced.md"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-workspace-sync-badge"]').text()).toBe('已同步本机')
    expect(wrapper.get('[data-testid="tutor-workspace-sync-badge"]').classes()).toContain('is-synced')
    await wrapper.get('[data-testid="tutor-workspace-delete"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-workspace-delete-confirm-bar"]').text()).not.toContain('尚未写入本机目录')
    await wrapper.get('[data-testid="tutor-workspace-delete-cancel"]').trigger('click')

    await wrapper.get('[data-testid="tutor-workspace-file-b_outdated.md"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-workspace-sync-badge"]').text()).toBe('待同步本机')
    expect(wrapper.get('[data-testid="tutor-workspace-sync-badge"]').classes()).toContain('is-outdated')
    await wrapper.get('[data-testid="tutor-workspace-delete"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-workspace-delete-confirm-bar"]').text()).toContain('尚未写入本机目录')
    await wrapper.get('[data-testid="tutor-workspace-delete-cancel"]').trigger('click')

    await wrapper.get('[data-testid="tutor-workspace-file-c_only.md"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-workspace-sync-badge"]').text()).toBe('仅在工作区')
    expect(wrapper.get('[data-testid="tutor-workspace-sync-badge"]').classes()).toContain('is-local-only')
    await wrapper.get('[data-testid="tutor-workspace-delete"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-workspace-delete-confirm-bar"]').text()).toContain('尚未写入本机目录')

    // 映射至异名本机文件时明确标出目标文件名，避免与「新建写入」产生歧义
    await wrapper.setProps({
      workspaceSyncStatuses: {
        'a_synced.md': { status: 'SYNCED', localFilename: 'a_synced.md' },
        'b_outdated.md': { status: 'OUTDATED', localFilename: 'local_other.md' },
        'c_only.md': { status: 'SYNCED', localFilename: 'test.txt' },
      },
    })
    expect(wrapper.get('[data-testid="tutor-workspace-sync-badge"]').text()).toBe('内容同 test.txt')
    await wrapper.get('[data-testid="tutor-workspace-file-b_outdated.md"]').trigger('click')
    expect(wrapper.get('[data-testid="tutor-workspace-sync-badge"]').text()).toBe('待同步至 local_other.md')
    await wrapper.get('[data-testid="tutor-workspace-file-c_only.md"]').trigger('click')
    await wrapper.get('[data-testid="tutor-workspace-delete"]').trigger('click')

    // 4. 遮罩抽屉无障碍语义与 Escape 渐进关闭（先关行内删除确认，再触发 close）
    const drawer = wrapper.get('[data-testid="tutor-workspace-drawer"]')
    expect(drawer.attributes('role')).toBe('dialog')
    expect(drawer.attributes('aria-modal')).toBe('true')
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await wrapper.vm.$nextTick()
    expect(wrapper.find('[data-testid="tutor-workspace-delete-confirm-bar"]').exists()).toBe(false)
    expect(wrapper.emitted('close')).toBeUndefined()
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await wrapper.vm.$nextTick()
    expect(wrapper.emitted('close')).toHaveLength(1)
  })

  it('shows CSV truncation notice over 60 lines and emits clear-save-note-status when switching files', async () => {
    const lines = ['col1,col2', ...Array.from({ length: 65 }, (_, i) => `k${i},v${i}`)].join('\n')
    const wrapper = mount(TutorWorkspaceDrawer, {
      props: {
        open: true,
        workspace: {
          ...sampleWorkspace,
          files: [
            {
              ...sampleWorkspace.files[0],
              filename: 'big.csv',
              extension: '.csv',
              content: lines,
            },
            sampleWorkspace.files[1],
          ],
        },
        courses,
        knowledgePoints: points,
        defaultCourseId: 3,
      },
      attachTo: document.body,
    })

    expect(wrapper.get('[data-testid="tutor-workspace-csv-truncated"]').text()).toContain('仅预览前 60 / 共 66 行')
    await wrapper.get(`[data-testid="tutor-workspace-file-${sampleWorkspace.files[1].filename}"]`).trigger('click')
    expect(wrapper.emitted('clear-save-note-status')).toHaveLength(1)
    wrapper.unmount()
  })
})
