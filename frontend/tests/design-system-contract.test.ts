import { describe, expect, it } from 'vitest'
import { readdirSync, readFileSync, statSync } from 'node:fs'
import { extname, join, relative, resolve } from 'node:path'
import { spawnSync } from 'node:child_process'
import { getVizPalette } from '../src/domain/vizPalette'

const style = (name: string) => readFileSync(resolve(process.cwd(), 'src', name), 'utf8')

function extractCssBlock(css: string, headerPattern: RegExp): string {
  const match = headerPattern.exec(css)
  if (!match) {
    throw new Error(`Missing CSS block for ${headerPattern}`)
  }
  const start = css.indexOf('{', match.index)
  let depth = 0
  for (let i = start; i < css.length; i++) {
    if (css[i] === '{') depth++
    else if (css[i] === '}') {
      depth--
      if (depth === 0) return css.slice(start + 1, i)
    }
  }
  throw new Error(`Unclosed CSS block for ${headerPattern}`)
}

function readCssToken(block: string, tokenName: string): string {
  const escaped = tokenName.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  const match = block.match(new RegExp(`${escaped}\\s*:\\s*([^;]+);`))
  if (!match) {
    throw new Error(`Token ${tokenName} not found`)
  }
  return match[1].replace(/\s+/g, '').toLowerCase()
}

function collectFiles(dir: string, exts: string[]): string[] {
  const results: string[] = []
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry)
    const st = statSync(full)
    if (st.isDirectory()) {
      results.push(...collectFiles(full, exts))
    } else if (exts.includes(extname(full))) {
      results.push(full)
    }
  }
  return results
}

describe('design system source contracts', () => {
  it('keeps theme tokens in one authoritative root and maps Element Plus surfaces', () => {
    const css = style('styles-design-system.css')
    const compactCss = css.replace(/\s+/g, '')

    expect(css.match(/:root\s*\{/g)).toHaveLength(1)
    expect(compactCss).toContain('--el-color-primary:var(--accent)')
    expect(compactCss).toContain('--el-color-primary-rgb:15,102,94')
    expect(compactCss).toContain('--el-table-header-bg-color:var(--surface-soft)')
    expect(compactCss).toContain('--el-button-bg-color:var(--accent)')
    expect(compactCss).toContain('--el-checkbox-checked-bg-color:var(--accent)')
    expect(compactCss).toContain('--el-select-input-focus-border-color:var(--accent)')
    expect(compactCss).toContain('--el-input-border-radius:8px')
    expect(compactCss).toContain('--el-dialog-border-radius:12px')
    expect(compactCss).not.toContain('--el-select-input-focus-font-size')
  })

  it('binds native baseline scopes to app-shell and login-page without double border on el-input', () => {
    const css = style('styles-design-system.css')
    expect(css).toMatch(/:where\(:is\(\.app-shell,\s*\.login-page\)\s+button:not\(\.el-button\)/)
    expect(css).toMatch(/:where\(:is\(\.app-shell,\s*\.login-page\)\s+table\)/)
    expect(css).not.toMatch(/\.el-input__wrapper\s*\{[^}]*border:/)
  })

  it('keeps core visual roles token-driven and free of important overrides', () => {
    const files = ['styles-design-system.css', 'styles.css', 'styles-graph.css', 'styles-learning.css']
      .map(style)
      .join('\n')

    expect(files).not.toMatch(/!important/i)
    expect(files.replace(/\s+/g, '')).toContain('font-variant-numeric:tabular-nums')
    expect(files.replace(/\s+/g, '')).toContain('150mscubic-bezier(0.2,0,0,1)')
  })

  it('does not override the shared desktop page heading with a second global theme', () => {
    expect(style('styles.css')).toMatch(/\.section-heading h1,\.page-heading h1\{[^}]*font-size:var\(--fs-display\)/)
    expect(style('styles-design-system.css')).not.toMatch(/\.page-heading h1\{[^}]*font-size:(?:2[5-9]|[3-9]\d)px/)
  })

  it('keeps page and section headings visually restrained and free of decorative top-level eyebrows', () => {
    const compactDesign = style('styles-design-system.css').replace(/\s+/g, '')
    const compactStyles = style('styles.css').replace(/\s+/g, '')

    expect(compactDesign).toContain('--fs-display:20px')
    expect(compactDesign).toContain('--fs-title-lg:18px')
    expect(compactStyles).toMatch(/\.section-headingh1,\.page-headingh1\{[^}]*font-weight:600/)
    expect(compactStyles).toMatch(/\.section-description,\.page-heading>div>p:not\(\.eyebrow\)\{[^}]*color:var\(--text-subtle\)/)
    expect(compactStyles).toMatch(/\.section-description,\.page-heading>div>p:not\(\.eyebrow\)\{[^}]*font-size:var\(--fs-caption\)/)

    const viewsDir = resolve(process.cwd(), 'src', 'views')
    const offenders: string[] = []
    for (const file of collectFiles(viewsDir, ['.vue'])) {
      const content = readFileSync(file, 'utf8')
      for (const match of content.matchAll(/<SectionHeading[\s\S]*?(?:\/>|>)/g)) {
        if (/\s:?eyebrow\s*=/.test(match[0])) {
          offenders.push(relative(viewsDir, file))
        }
      }
    }
    expect(offenders).toEqual([])
  })

  it('assigns shell layout and responsive media rules exclusively to styles.css', () => {
    const styles = style('styles.css')
    const designSystem = style('styles-design-system.css')

    expect(styles).toMatch(/@media\s*\(max-width:\s*900px\)\s*\{[\s\S]*\.app-shell[\s\S]*\.sidebar[\s\S]*\}/)
    expect(styles).toMatch(/@media\s*\(max-width:\s*620px\)\s*\{[\s\S]*\.sidebar[\s\S]*\.primary-nav[\s\S]*\}/)
    expect(styles).toMatch(/\.section-heading h1,\.page-heading h1\{[^}]*font-size:var\(--fs-title-lg\)/)

    expect(designSystem).not.toMatch(/@media\s*\(max-width:\s*900px\)\s*\{[^}]*\.app-shell/)
    expect(designSystem).not.toMatch(/@media\s*\(max-width:\s*620px\)\s*\{[^}]*\.sidebar/)
    expect(designSystem).not.toContain('.course-switch:hover')
  })

  it('assigns generic feedback, spinners, and motion ownership to design system, keeping styles-learning scoped to learning domain', () => {
    const designSystem = style('styles-design-system.css')
    const learning = style('styles-learning.css')

    expect(designSystem).toContain('.feedback-state')
    expect(designSystem).toContain('.empty-state')
    expect(designSystem).toContain('.spinner')
    expect(designSystem).toContain('@keyframes spin')
    expect(designSystem).toContain('@media (prefers-reduced-motion:reduce)')

    expect(learning).not.toContain('.feedback-state')
    expect(learning).not.toContain('.empty-state')
    expect(learning).not.toContain('@keyframes spin')
    expect(learning).not.toContain('@media (prefers-reduced-motion:reduce)')
    expect(learning).toContain('.quiz-layout')
    expect(learning).toContain('.answer-option')
  })

  it('enforces accessibility, motion hygiene and theme contrast tokens without transition: all regressions', () => {
    const designSystem = style('styles-design-system.css')
    const styles = style('styles.css')
    const compactDesign = designSystem.replace(/\s+/g, '')

    expect(compactDesign).toContain('--on-accent:#ffffff')
    expect(compactDesign).toContain('--on-accent:#0d1917')
    expect(compactDesign).toContain('scroll-padding-block-start:')
    expect(compactDesign).toContain('data-theme-switching="true"')
    expect(compactDesign).toContain('text-wrap:balance')
    expect(styles).toContain('.skip-to-main')
    expect(styles).toContain('overscroll-behavior:contain')

    for (const file of ['views/EvaluationView.vue', 'views/ExperimentsView.vue', 'styles-design-system.css', 'styles.css']) {
      expect(style(file)).not.toMatch(/transition\s*:\s*all\b/i)
    }
    expect(style('components/CitationInlinePopover.vue')).toMatch(/\.citation-hover-popover\s*\{[\s\S]*position:\s*fixed;/)
  })

  it('validates all template class usages against defined CSS AST rules without genuine missing classes', () => {
    const result = spawnSync(process.execPath, ['scripts/scan-vue-classes.mjs', '--check'], {
      cwd: resolve(process.cwd()),
      encoding: 'utf8'
    })
    expect(result.status).toBe(0)
    expect(result.stdout).toContain('[PASS] All')
    expect(result.stdout).toContain('0 missing classes')
  })

  it('enforces discrete font-size scale, zero hex literals in vue <style>, and typography/space/chart tokens', () => {
    const allowedFontSizes = new Set([12, 13, 14, 15, 16, 18, 20, 24, 28, 32, 36, 40])
    const srcDir = resolve(process.cwd(), 'src')
    const vueFiles = collectFiles(srcDir, ['.vue'])
    const rootCssFiles = readdirSync(srcDir)
      .filter((name) => name.endsWith('.css'))
      .map((name) => join(srcDir, name))

    const invalidFontSizes: string[] = []
    const hexInVueStyles: string[] = []

    const checkFontSizes = (fileLabel: string, cssText: string) => {
      for (const regex of [
        /font-size\s*:\s*([\d.]+)px/g,
        /\bfont\s*:\s*(?:[\w-]+\s+)*?([\d.]+)px/g,
      ]) {
        for (const match of cssText.matchAll(regex)) {
          const px = Number(match[1])
          if (!allowedFontSizes.has(px)) {
            invalidFontSizes.push(`${fileLabel}: ${px}px`)
          }
        }
      }
    }

    for (const cssFile of rootCssFiles) {
      checkFontSizes(relative(srcDir, cssFile), readFileSync(cssFile, 'utf8'))
    }

    for (const vueFile of vueFiles) {
      const content = readFileSync(vueFile, 'utf8')
      const rel = relative(srcDir, vueFile)
      for (const block of content.matchAll(/<style\b[^>]*>([\s\S]*?)<\/style>/gi)) {
        const cssBody = block[1]
        checkFontSizes(rel, cssBody)
        const hexMatches = cssBody.match(/#[0-9a-fA-F]{3,8}\b/g)
        if (hexMatches) {
          hexInVueStyles.push(`${rel}: ${hexMatches.join(', ')}`)
        }
      }
    }

    expect(invalidFontSizes).toEqual([])
    expect(hexInVueStyles).toEqual([])

    const designSystem = style('styles-design-system.css')
    const compactDesign = designSystem.replace(/\s+/g, '')
    expect(designSystem).toContain('DM Sans Variable')
    expect(compactDesign).toContain('--fs-body:14px')
    expect(compactDesign).toContain('--space-4:16px')
    expect(compactDesign).toContain('--chart-1:')
  })

  it('keeps vizPalette light and dark semantic colors synchronized with styles-design-system.css tokens', () => {
    const css = style('styles-design-system.css')
    const rootBlock = extractCssBlock(css, /:root\s*\{/)
    const darkBlock = extractCssBlock(css, /html\[data-theme="dark"\]\s*\{/)

    const light = getVizPalette(false)
    expect(light.accent.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(rootBlock, '--accent'))
    expect(light.info.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(rootBlock, '--info'))
    expect(light.warning.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(rootBlock, '--warning'))
    expect(light.danger.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(rootBlock, '--danger'))
    expect(light.text.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(rootBlock, '--text'))
    expect(light.line.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(rootBlock, '--border-default'))

    const dark = getVizPalette(true)
    expect(dark.accent.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(darkBlock, '--accent'))
    expect(dark.info.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(darkBlock, '--info'))
    expect(dark.warning.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(darkBlock, '--warning'))
    expect(dark.danger.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(darkBlock, '--danger'))
    expect(dark.text.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(darkBlock, '--text'))
    expect(dark.line.replace(/\s+/g, '').toLowerCase()).toBe(readCssToken(darkBlock, '--border-default'))
  })

  it('keeps all composite search/icon inputs free of inner border-radius and focus box-shadow leaks', () => {
    const compositeInputChecks: Array<{ file: string; wrapper: string; control: string }> = [
      { file: 'styles-design-system.css', wrapper: '.search-field-wrap', control: 'input' },
      { file: 'styles-learning.css', wrapper: '.search-field', control: 'input' },
      { file: 'components/VisualizationViewport.vue', wrapper: '.visualization-search', control: 'input' },
      { file: 'views/NotesAndBookmarksView.vue', wrapper: '.notes-hub-search', control: 'input' },
      { file: 'views/AdminUnresolvedQuestionsView.vue', wrapper: '.unresolved-search-box', control: 'input' },
      { file: 'views/AdminUserManagementView.vue', wrapper: '.user-search-field', control: 'input' },
      { file: 'components/TutorTeacherQaPanel.vue', wrapper: '.teacher-qa-search', control: 'input' },
      { file: 'components/CommandPalette.vue', wrapper: '.command-palette-head', control: '.command-palette-input' },
      { file: 'views/LoginView.vue', wrapper: '.login-field', control: 'input' },
      { file: 'components/TutorComposer.vue', wrapper: '.tutor-composer-capsule', control: '.tutor-composer-textarea' },
    ]

    for (const { file, wrapper, control } of compositeInputChecks) {
      const compact = style(file).replace(/\s+/g, '')
      const focusSelector = wrapper === '.login-field' ? '.login-field>div:focus-within' : `${wrapper}:focus-within`
      expect(compact, `${file} missing ${focusSelector}`).toContain(focusSelector)
      expect(compact, `${file} inner ${control} must zero border-radius`).toContain('border-radius:0')
      expect(compact, `${file} inner ${control} must zero box-shadow`).toContain('box-shadow:none')
      expect(compact, `${file} inner ${control} must cover :focus-visible`).toContain(':focus-visible')
      expect(compact, `${file} inner ${control} must cover :-moz-ui-invalid`).toContain(':-moz-ui-invalid')
    }
  })

  it('keeps topbar breadcrumb containers unclipped so the HoverMenu dropdown remains visible', () => {
    const styles = style('styles.css')
    const topbarLeft = extractCssBlock(styles, /\.topbar-left\s*\{/).replace(/\s+/g, '')
    const breadcrumb = extractCssBlock(styles, /\.breadcrumb\s*\{/).replace(/\s+/g, '')

    expect(topbarLeft).not.toMatch(/overflow\s*:\s*(?:hidden|clip)/)
    expect(breadcrumb).not.toMatch(/overflow\s*:\s*(?:hidden|clip)/)
  })

  it('prevents horizontal scrollbar overflow in desktop primary-nav while keeping mobile bottom nav horizontally scrollable', () => {
    const styles = style('styles.css')
    const designSystem = style('styles-design-system.css')

    const desktopPrimaryNav = extractCssBlock(styles, /(?:^|[\r\n])\.primary-nav\s*\{/).replace(/\s+/g, '')
    const navGroupWrap = extractCssBlock(styles, /\.nav-group-wrap\s*\{/).replace(/\s+/g, '')
    const navSublist = extractCssBlock(styles, /\.nav-sublist\s*\{/)
    const navSublistCompact = navSublist.replace(/\s+/g, '')
    const navGroupItems = extractCssBlock(designSystem, /\.nav-group-items\s*\{/).replace(/\s+/g, '')
    const mobileBlocks = Array.from(styles.matchAll(/@media\s*\(max-width:\s*620px\)\s*\{/g))
      .map((m) => extractCssBlock(styles.slice(m.index!), /@media\s*\(max-width:\s*620px\)\s*\{/))
    const mobileNavBlock = mobileBlocks.find((block) => /\.primary-nav\s*\{/.test(block))
    expect(mobileNavBlock).toBeDefined()
    const mobilePrimaryNav = extractCssBlock(mobileNavBlock!, /\.primary-nav\s*\{/).replace(/\s+/g, '')

    expect(desktopPrimaryNav).toContain('overflow-x:hidden')
    expect(desktopPrimaryNav).toContain('overflow-y:auto')
    expect(navSublistCompact).toContain('min-width:0')
    expect(navSublist).not.toMatch(/margin:\s*\S+\s+-\d/)
    expect(navSublist).not.toMatch(/margin-right:\s*-/)
    expect(navGroupWrap).toContain('min-width:0')
    expect(navGroupItems).toContain('min-width:0')
    expect(mobilePrimaryNav).toContain('overflow-x:auto')
  })

  it('keeps handout print-only fallback hidden on screen after card-stack layout rules', () => {
    const handoutSfc = style('components/StudyPortfolioHandoutPanel.vue')
    const cardStackRuleIdx = handoutSfc.indexOf('.handout-card-stack {')
    const hideMatch = handoutSfc.match(/\.handout-print-only\s*\{\s*display\s*:\s*none;?\s*\}/)
    const mediaPrintIdx = handoutSfc.indexOf('@media print {')

    expect(cardStackRuleIdx).toBeGreaterThan(-1)
    expect(hideMatch?.index).toBeGreaterThan(cardStackRuleIdx)
    expect(hideMatch?.index).toBeLessThan(mediaPrintIdx)
  })

  it('prevents wheel dead-lock inside handout note reader pane by locking grid row height and allowing vertical overscroll chaining', () => {
    const handoutSfc = style('components/StudyPortfolioHandoutPanel.vue')
    const notesReaderBlock = extractCssBlock(handoutSfc, /\.handout-notes-reader\s*\{/).replace(/\s+/g, '')
    const notePaneBlock = extractCssBlock(handoutSfc, /\.handout-note-pane\s*\{/).replace(/\s+/g, '')
    const noteBodyBlock = extractCssBlock(handoutSfc, /\.handout-note-pane-body\s*\{/).replace(/\s+/g, '')

    expect(notesReaderBlock).toContain('grid-template-rows:minmax(0,1fr)')
    expect(notePaneBlock).toContain('height:100%')
    expect(notePaneBlock).toContain('overflow:hidden')
    expect(noteBodyBlock).toContain('overscroll-behavior-y:auto')
  })

  it('enforces handout spine-tab WCAG hit area with GPU scaleY, variable thead fade offset, and carousel layout containment', () => {
    const handoutSfc = style('components/StudyPortfolioHandoutPanel.vue')
    const fadeAfterThead = extractCssBlock(handoutSfc, /\.handout-fade-edge\.is-top\.is-after-thead\s*\{/).replace(/\s+/g, '')
    const tableTh = extractCssBlock(handoutSfc, /\.handout-table\s+th\s*\{/).replace(/\s+/g, '')
    const carouselBlock = extractCssBlock(handoutSfc, /\.handout-wrong-carousel\s*\{/).replace(/\s+/g, '')
    const spineTab = extractCssBlock(handoutSfc, /\.handout-spine-tab\s*\{/).replace(/\s+/g, '')
    const spineTabBefore = extractCssBlock(handoutSfc, /\.handout-spine-tab::before\s*\{/).replace(/\s+/g, '')

    expect(fadeAfterThead).toContain('top:var(--handout-thead-height,38px)')
    expect(tableTh).toContain('white-space:nowrap')
    expect(carouselBlock).toContain('contain:layoutstyle')
    expect(spineTab).toContain('min-width:24px')
    expect(spineTab).toContain('min-height:28px')
    expect(spineTabBefore).toContain('transform-origin:bottomcenter')
    expect(spineTabBefore).toContain('scaleY(0.5)')
    expect(spineTabBefore).not.toMatch(/transition:[^;]*(?:width|height)/)
  })

  it('removes default blue underline styling on dashboard mastery path-row and text-button links', () => {
    const styles = style('styles.css')
    const textButtonBlock = extractCssBlock(styles, /\.text-button\s*\{/).replace(/\s+/g, '')
    const pathRowBlock = extractCssBlock(styles, /\.path-row\s*\{/).replace(/\s+/g, '')
    const pathMainStrongBlock = extractCssBlock(styles, /(?:^|[\r\n])\.path-main\s+strong\s*\{/).replace(/\s+/g, '')

    expect(textButtonBlock).toContain('text-decoration:none')
    expect(pathRowBlock).toContain('text-decoration:none')
    expect(pathRowBlock).toContain('color:var(--text)')
    expect(pathMainStrongBlock).toContain('color:var(--text)')
  })

  it('uses unified deep-green accent tokens on dashboard daily activity bars', () => {
    const styles = style('styles.css')
    const barFillBlock = extractCssBlock(styles, /\.bar-track\s+i\s*\{/).replace(/\s+/g, '')
    const barTodayBlock = extractCssBlock(styles, /\.bar-track\s+i\.today\s*\{/).replace(/\s+/g, '')

    expect(barFillBlock).toContain('background:var(--accent)')
    expect(barTodayBlock).toContain('background:var(--accent-strong)')
  })

  it('unifies native single-select trigger styling across themes and keeps async refresh bars out of layout flow', () => {
    const ds = style('styles-design-system.css')
    const rootBlock = extractCssBlock(ds, /:root\s*\{/)
    const darkBlock = extractCssBlock(ds, /html\[data-theme="dark"\]\s*\{/)
    const refreshBarBlock = extractCssBlock(ds, /\.async-boundary-bar\s*\{/).replace(/\s+/g, '')

    expect(rootBlock).toContain('--z-select:')
    expect(rootBlock).toContain('--select-chevron:')
    expect(rootBlock).toContain('--select-chevron-open:')
    expect(darkBlock).toContain('--select-chevron:')
    expect(darkBlock).toContain('--select-chevron-open:')
    expect(ds).toContain(':root select:not([multiple]):not([size]):not([data-native-select])')
    expect(ds).toContain('[data-select-open="true"]')
    expect(ds).not.toMatch(/:where\([^)]*\bselect\b[^)]*\):focus-visible\{outline:2px/)
    expect(refreshBarBlock).toContain('position:absolute')
    expect(refreshBarBlock).not.toContain('margin-bottom:')
  })

  it('prevents wheel scroll lock on CourseView floating actions dock and animates course switches upward safely', () => {
    const courseSfc = style('views/CourseView.vue')
    const desktopDockMatch = courseSfc.match(/@media\(min-width:1181px\)\{[\s\S]*?\.study-floating-actions\{([^}]*)\}/)
    expect(desktopDockMatch).not.toBeNull()
    const dockRule = desktopDockMatch![1].replace(/\s+/g, '')
    expect(dockRule).toContain('overscroll-behavior-y:auto')
    expect(dockRule).not.toContain('overscroll-behavior:contain')
    expect(courseSfc).toContain('.study-floating-clip{overflow:clip;')
    expect(courseSfc).toContain('.is-course-rise-a .study-outline,.is-course-rise-b .study-outline{overflow:clip}')
    expect(courseSfc).toContain('course-rise-in-a')
    expect(courseSfc).toContain('translate3d(0,16px,0)')

    const handoutSfc = style('components/StudyPortfolioHandoutPanel.vue')
    const noteBodyClip = extractCssBlock(handoutSfc, /\.handout-note-body-clip\s*\{/).replace(/\s+/g, '')
    expect(noteBodyClip).toContain('overflow:clip')

    const navSublist = extractCssBlock(style('styles.css'), /\.nav-sublist\s*\{/).replace(/\s+/g, '')
    expect(navSublist).toContain('overflow-y:clip')

    const notesSfc = style('views/NotesAndBookmarksView.vue')
    const notesStageClip = extractCssBlock(notesSfc, /\.notes-stage-clip\s*\{/).replace(/\s+/g, '')
    expect(notesStageClip).toContain('overflow:clip')
    expect(notesSfc).toContain('notes-stage-swap-a')
    expect(notesSfc).toContain('notes-stage-swap-b')
    expect(notesSfc).toContain('@media (prefers-reduced-motion: no-preference)')

    const cycleDeckSfc = style('components/CycleExpandCards.vue')
    expect(cycleDeckSfc).toContain('transition: height 280ms var(--ease-out-expo)')
  })

  it('guards ContentSwapStage contract and ensures every tablist and deck view switch uses animated transitions', () => {
    const swapSfc = style('components/ContentSwapStage.vue')
    expect(swapSfc).toContain('overflow: clip')
    expect(swapSfc).toContain('@media (prefers-reduced-motion: no-preference)')
    expect(swapSfc).not.toMatch(/!important/i)
    expect(swapSfc).not.toMatch(/transition\s*:\s*all\b/i)

    const srcDir = resolve(process.cwd(), 'src')
    const offenders: string[] = []
    for (const file of collectFiles(srcDir, ['.vue'])) {
      const content = readFileSync(file, 'utf8')
      const hasSwitch = content.includes('role="tablist"') || content.includes('useDeckViewMode')
      if (!hasSwitch) continue
      const hasTransition = /ContentSwapStage|notes-stage-swap|deck-slide-|checkin-tab-panel|cycle-deck-stage/.test(content)
      if (!hasTransition) {
        offenders.push(relative(srcDir, file))
      }
    }
    expect(offenders).toEqual([])
  })

  it('keeps sidebar entrance on nav-group-items container, animates StudyPlan forecast bars via scaleY, and supports fast-rise fallback in SkeletonCrossfade', () => {
    const appSfc = style('App.vue')
    expect(appSfc).toContain('class="nav-group-items sidebar-nav-enter"')
    expect(appSfc).not.toContain('class="nav-group-wrap sidebar-nav-enter"')

    const squashDirective = style('directives/vSquashTrack.ts')
    expect(squashDirective).toContain("addEventListener('animationend', runtime.onMotionEnd, true)")
    expect(squashDirective).toContain('document.fonts?.ready')

    const planSfc = style('views/StudyPlanView.vue')
    expect(planSfc).toContain('transform:scaleY(0)')
    expect(planSfc).toContain('.is-chart-in-view .plan-forecast-fill{transform:scaleY(1)}')

    const crossfadeSfc = style('components/SkeletonCrossfade.vue')
    expect(crossfadeSfc).toContain('is-fast-rise')
    expect(style('styles-design-system.css')).toContain('@keyframes skeleton-fast-rise')
  })

  it('keeps TutorView topbar containers unclipped so episodic memory popover and more HoverMenu remain visible', () => {
    const tutorSfc = style('views/TutorView.vue')
    const headerBlock = extractCssBlock(tutorSfc, /\.tutor-canvas-header\s*\{/).replace(/\s+/g, '')
    const topbarRightBlock = extractCssBlock(tutorSfc, /\.tutor-topbar-right\s*\{/).replace(/\s+/g, '')

    expect(headerBlock).toContain('position:relative')
    expect(headerBlock).toContain('z-index:var(--z-popover)')
    expect(topbarRightBlock).toContain('overflow:visible')
    expect(topbarRightBlock).not.toMatch(/overflow(?:-[xy])?\s*:\s*(?:hidden|clip|auto|scroll)/)
  })

  it('prevents double focus rings on native text inputs and textareas across all pages', () => {
    const ds = style('styles-design-system.css')
    expect(ds).not.toMatch(/:where\([^)]*\b(?:input|textarea)\b(?!:is\([^)]*checkbox)[^)]*\):focus-visible\{outline:2px/)
    expect(ds).toContain(':where(:is(.app-shell,.login-page) :is(input:not([type=checkbox],[type=radio],[type=range],[type=hidden],[type=file]),select,textarea)):is(:focus,:focus-visible){border-color:var(--accent);box-shadow:var(--focus-ring-soft);outline:none;outline-offset:0}')
  })
})
