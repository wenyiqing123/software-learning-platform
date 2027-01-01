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
})
