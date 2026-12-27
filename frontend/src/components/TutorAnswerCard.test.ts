import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TutorAnswerCard from './TutorAnswerCard.vue'

afterEach(() => vi.useRealTimers())

describe('TutorAnswerCard', () => {
  it('never renders backend system prompt or mode badges while keeping evidence collapsible', () => {
    const wrapper = mount(TutorAnswerCard, {
      props: {
        canRegenerate: true,
        item: {
          mode: 'RANKED',
          answer: '[RANKED] 加工命名使用动宾短语。',
          prompt: ['server', 'only', 'constraint'].join('-'),
          entities: [{ canonicalName: '数据流图' }],
          triples: [{ subject: '加工', predicate: '命名', object: '动宾短语', score: 0.9 }],
        },
      },
    })

    // 不渲染后台 prompt 与实验模式标签
    expect(wrapper.text()).not.toContain('server-only-constraint')
    expect(wrapper.text()).not.toContain('RANKED')
    expect(wrapper.text()).not.toContain('TRIPLES')
    expect(wrapper.text()).not.toContain('DIRECT')
    expect(wrapper.text()).toContain('加工命名使用动宾短语。')
    expect(wrapper.text()).not.toContain('正确率')
    expect(wrapper.text()).not.toContain('置信度')

    // 证据默认折叠为引用来源胶囊并附客观实体覆盖概览
    const details = wrapper.get('details.evidence-block')
    expect((details.element as HTMLDetailsElement).open).toBe(false)
    expect(details.text()).toContain('已参考 1 条课程图谱证据')
    expect(wrapper.get('[data-testid="evidence-coverage-pill"]').text()).toBe('回复提及了 1/1 条已检索图谱证据中的实体')
    expect(details.text()).toContain('加工')
    expect(details.text()).toContain('动宾短语')

    // 轻量操作条包含复制、重新生成、分步提示与前往图谱
    expect(wrapper.find('[data-testid="tutor-regenerate"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('复制')
    expect(wrapper.text()).toContain('分步提示')
    expect(wrapper.text()).toContain('前往图谱')
  })

  it('expands evidence drawer and highlights matching triple when inline citation [k] is clicked', async () => {
    vi.useFakeTimers()
    const scrollIntoView = vi.fn()
    Element.prototype.scrollIntoView = scrollIntoView

    const wrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          answer: '需求分析阶段输出软件需求规格说明书。之后根据用例建模。',
          triples: [
            { subject: '需求分析', predicate: '输出', object: '软件需求规格说明书' },
            { subject: '设计模式', predicate: '包含', object: '工厂模式' },
          ],
        },
      },
    })

    const details = wrapper.get('details.evidence-block')
    expect((details.element as HTMLDetailsElement).open).toBe(false)
    expect(wrapper.get('[data-testid="evidence-coverage-pill"]').text()).toBe('回复提及了 1/2 条已检索图谱证据中的实体')

    const citeBtn = wrapper.get('[data-testid="inline-citation-1"]')
    expect(wrapper.find('[data-testid="inline-citation-2"]').exists()).toBe(false)

    await citeBtn.trigger('click')
    await flushPromises()

    expect((details.element as HTMLDetailsElement).open).toBe(true)
    const highlightedRow = wrapper.get('[data-testid="evidence-triple-1"]')
    expect(highlightedRow.classes()).toContain('is-highlighted')
    expect(scrollIntoView).toHaveBeenCalledTimes(1)

    vi.advanceTimersByTime(2500)
    await flushPromises()
    expect(highlightedRow.classes()).not.toContain('is-highlighted')
  })

  it('never renders fake citations or coverage badge when triples are empty', () => {
    const wrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          answer: '需求分析阶段输出软件需求规格说明书。',
          triples: [],
        },
      },
    })

    expect(wrapper.findAll('.inline-citation-btn')).toHaveLength(0)
    expect(wrapper.find('[data-testid="evidence-coverage-pill"]').exists()).toBe(false)
    expect(wrapper.find('details.evidence-block').exists()).toBe(false)
  })

  it('shows honest error text and hides action bar when failed', async () => {
    const wrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          error: '知识服务不可用',
        },
      },
    })

    expect(wrapper.text()).toContain('知识服务不可用')
    expect(wrapper.find('.tutor-answer-actions').exists()).toBe(false)
  })

  it('emits copy, regenerate, hint, and open-graph events', async () => {
    const wrapper = mount(TutorAnswerCard, {
      props: {
        canRegenerate: true,
        item: {
          answer: '需求分析产生软件需求规格说明书。',
          entities: [{ canonicalName: '需求分析' }],
          triples: [{ subject: '需求分析', predicate: '交付文档', object: '软件需求规格说明书' }],
        },
      },
    })

    const actionButtons = wrapper.findAll('.tutor-action-btn')
    await actionButtons[0].trigger('click')
    await actionButtons[1].trigger('click')
    await actionButtons[2].trigger('click')
    await actionButtons[3].trigger('click')

    expect(wrapper.emitted('copy')?.[0]).toEqual(['需求分析产生软件需求规格说明书。'])
    expect(wrapper.emitted('regenerate')).toHaveLength(1)
    expect(wrapper.emitted('hint')).toHaveLength(1)
    expect(wrapper.emitted('open-graph')?.[0]).toEqual(['需求分析'])
  })

  it('opens graph navigation from citation hover popover link without leaking backend prompts', async () => {
    const wrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          prompt: 'RANKED_SYSTEM_SECRET_CONSTRAINT',
          answer: '需求分析输出软件需求规格说明书。',
          triples: [
            { subject: '需求分析', predicate: '输出', object: '软件需求规格说明书' },
          ],
        },
      },
    })

    const citeBtn = wrapper.get('[data-testid="inline-citation-1"]')
    await citeBtn.trigger('mouseenter')
    const popover = wrapper.get('[data-testid="citation-popover-1"]')
    expect(popover.classes()).toContain('is-open')
    expect(popover.text()).toContain('需求分析')
    expect(popover.text()).toContain('软件需求规格说明书')
    expect(popover.text()).not.toContain('RANKED_SYSTEM_SECRET_CONSTRAINT')

    await wrapper.get('[data-testid="citation-popover-graph-1"]').trigger('click')
    expect(wrapper.emitted('open-graph')?.[0]).toEqual(['需求分析'])
  })

  it('renders optional EKG courseware provenance in both inline citation popover and evidence list', async () => {
    const wrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          answer: '问题定义阶段最终输出问题定义报告。',
          triples: [
            {
              subject: '问题定义',
              predicate: '输出',
              object: '问题定义报告',
              score: 0.94,
              provenance: {
                sourceDocument: 'CH3项目可行性研究.pptx',
                section: '可行性研究任务',
                slideNumbers: [6],
                evidenceQuote: '最后输出（完成结果）是“问题定义报告”',
                qualifiers: [{ kind: 'scope', text: '拟研发的新软件' }],
              },
            },
          ],
        },
      },
    })

    const citeBtn = wrapper.get('[data-testid="inline-citation-1"]')
    await citeBtn.trigger('mouseenter')
    const popoverProv = wrapper.get('[data-testid="citation-popover-provenance"]')
    expect(popoverProv.text()).toContain('课件溯源 · 可行性研究任务 · 第 6 页')
    expect(popoverProv.text()).toContain('[范围] 拟研发的新软件')
    expect(popoverProv.text()).toContain('问题定义报告')

    const listProv = wrapper.get('[data-testid="evidence-triple-provenance"]')
    expect(listProv.text()).toContain('课件溯源 · 可行性研究任务 · 第 6 页')
    expect(listProv.text()).toContain('[范围] 拟研发的新软件')
    expect(wrapper.find('[data-testid="citation-popover-subject"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="evidence-triple-subject"]').exists()).toBe(false)
  })

  it('renders Chinese subjectName badge in popover and evidence list for space-3 provenance', async () => {
    const wrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          answer: '黑盒测试关注系统外部行为。',
          triples: [
            {
              subject: '黑盒测试',
              predicate: '作用',
              object: '检查外部功能与界面',
              score: 0.91,
              provenance: {
                subjectId: '01_software_testing',
                subjectName: '软件测试',
                sourceDocument: '01_软件测试.pptx',
                section: '测试体验',
                slideNumbers: [40],
                evidenceQuote: '黑盒测试着眼于程序外部结构。',
              },
            },
          ],
        },
      },
    })

    await wrapper.get('[data-testid="inline-citation-1"]').trigger('mouseenter')
    expect(wrapper.get('[data-testid="citation-popover-subject"]').text()).toBe('软件测试')
    expect(wrapper.get('[data-testid="evidence-triple-subject"]').text()).toBe('软件测试')
  })

  it('renders collapsible AgentScope trace panel above evidence and Socratic pill fallback cleanly', async () => {
    const withTrace = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          engine: 'agentscope-v3',
          socraticMode: true,
          answer: '可以先回顾数据流图四类要素再做推导。',
          triples: [{ subject: '数据流图', predicate: '包含', object: '加工', score: 0.9 }],
          agentTrace: [
            {
              id: 's1',
              kind: 'agent',
              agentName: 'TutorCoordinator',
              phase: 'completed',
              status: 'success',
              summary: '智能体协作与查证已完成',
              durationMs: 420,
            },
          ],
        },
      },
    })
    const trace = withTrace.get('[data-testid="tutor-agent-trace"]')
    expect((trace.element as HTMLDetailsElement).open).toBe(false)
    expect(trace.text()).toContain('智能体协作轨迹 · 1 步')
    expect(trace.text()).toContain('苏格拉底引导')

    const socraticOnly = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          socraticMode: true,
          answer: '你认为第一步应该确认哪个外部实体？',
          triples: [],
        },
      },
    })
    expect(socraticOnly.get('[data-testid="tutor-answer-socratic-pill"]').text()).toContain('苏格拉底引导')
  })

  it('renders HITL proposals with overrides and forwards approve-hitl / reject-hitl / open-hitl-target', async () => {
    const baseProposal = {
      proposalId: 'prop-card-1',
      sessionId: '12',
      actionType: 'CREATE_LEARNING_NOTE' as const,
      actionLabel: '保存学习笔记',
      toolName: 'propose_create_learning_note',
      status: 'PENDING' as const,
      title: '沉淀「用例图」学习笔记',
      summary: '区分包含关系与扩展关系',
      payload: {
        knowledgePointName: '用例图',
        title: '用例图笔记',
        content: 'include 表示必经公共步骤，extend 表示可选扩展分支。',
      },
      editableFields: ['title', 'content'],
      targetPath: '/notes',
      remainingSeconds: 600,
      createdAt: '2026-12-15T00:00:00Z',
      expiresAt: '2026-12-15T00:15:00Z',
    }
    const wrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          answer: '这是关于用例图关系的辨析说明。',
          triples: [],
          hitlProposals: [baseProposal],
        },
        hitlProposalOverrides: {
          'prop-card-1': {
            ...baseProposal,
            status: 'APPROVED' as const,
            resultSummary: '已保存到学习笔记（ID #9）',
          },
        },
      },
    })

    expect(wrapper.get('[data-testid="tutor-hitl-stack"]').text()).toContain('已确认执行')
    expect(wrapper.get('[data-testid="hitl-approved-outcome"]').text()).toContain('已保存到学习笔记（ID #9）')
    await wrapper.get('[data-testid="hitl-open-target"]').trigger('click')
    expect(wrapper.emitted('open-hitl-target')?.[0]).toEqual(['/notes'])

    const pendingWrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          answer: '是否将该概念加入记忆闪卡？',
          triples: [],
          hitlProposals: [
            {
              ...baseProposal,
              proposalId: 'prop-card-2',
              actionType: 'CREATE_FLASHCARD' as const,
              actionLabel: '加入记忆闪卡',
              toolName: 'propose_create_flashcard',
              editableFields: [],
              targetPath: '/flashcards',
            },
          ],
        },
      },
    })
    await pendingWrapper.get('[data-testid="hitl-approve-btn"]').trigger('click')
    await pendingWrapper.get('[data-testid="hitl-reject-btn"]').trigger('click')
    expect(pendingWrapper.emitted('approve-hitl')?.[0]?.[0]).toEqual({ proposalId: 'prop-card-2', overrides: undefined })
    expect(pendingWrapper.emitted('reject-hitl')?.[0]?.[0]).toEqual({ proposalId: 'prop-card-2' })
  })

  it('renders resumable checkpoint bar only when resumable with runId and enforces double-submit lock', async () => {
    const resumableWrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          answer: '已暂停，阶段结论如下。',
          triples: [],
          runId: 'run_res_99',
          finalLoopState: 'STOPPED_BY_BUDGET',
          stopReason: 'MAX_STEPS_EXCEEDED',
          checkpointCount: 3,
          resumable: true,
        },
        checkpoints: [
          {
            stepIndex: 3,
            loopState: 'STOPPED_BY_BUDGET',
            stopReason: 'MAX_STEPS_EXCEEDED',
            summary: '第 3 步快照',
            tokenEstimate: 800,
            durationMs: 400,
            hasAgentStateSnapshot: true,
            timestamp: '2026-12-18T10:00:00Z',
          },
        ],
      },
    })

    const bar = resumableWrapper.get('[data-testid="tutor-resume-bar"]')
    expect(bar.text()).toContain('达到最大推理步数')
    expect(bar.text()).toContain('从第 3 步继续执行')

    await resumableWrapper.get('[data-testid="tutor-resume-input"]').setValue('补充黑盒对比例题')
    await resumableWrapper.get('[data-testid="tutor-resume-btn"]').trigger('click')
    expect(resumableWrapper.emitted('resume-run')?.[0]?.[0]).toEqual({
      runId: 'run_res_99',
      fromStepIndex: 3,
      extraInstruction: '补充黑盒对比例题',
    })

    await resumableWrapper.setProps({ resumeBusy: true, resumeError: '服务限流保护（建议 2 秒后重试）' })
    expect(resumableWrapper.get('[data-testid="tutor-resume-btn"]').attributes('disabled')).toBeDefined()
    expect(resumableWrapper.get('[data-testid="tutor-resume-error"]').text()).toContain('建议 2 秒后重试')

    const nonResumableWrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          answer: '已完成回答。',
          triples: [],
          runId: 'run_done_01',
          finalLoopState: 'CONVERGED',
          stopReason: 'FINAL_ANSWER',
          resumable: false,
        },
      },
    })
    expect(nonResumableWrapper.find('[data-testid="tutor-resume-bar"]').exists()).toBe(false)
  })

  it('renders KG-FVA faithfulness audit card, expands claim verdicts, jumps to citation, triggers revise, and hides on zero triples', async () => {
    const scrollIntoView = vi.fn()
    Element.prototype.scrollIntoView = scrollIntoView

    const wrapper = mount(TutorAnswerCard, {
      props: {
        canRegenerate: true,
        item: {
          mode: 'RANKED',
          answer: '快速排序先修于冒泡排序。',
          triples: [
            { subject: '冒泡排序', predicate: '先修于', object: '快速排序' },
          ],
          metacognitiveScaffold: {
            stage: 'ADJUSTING',
            stageLabel: '元认知调整',
            automationBiasGuarded: false,
            stallCount: 1,
            completedCycles: 0,
            summary: '结合近期主观负荷与错因开启针对性降载。',
            adaptationMode: 'LOAD_REDUCED_CHUNKED',
            learnerSignalBasis: '基于个人规则掌握度(42%)与近期较高主观负荷自评',
          },
          faithfulnessAudit: {
            riskLevel: 'CONTRADICTION_ALERT',
            symbolicEntailment: 0.5,
            contradictionRate: 0.5,
            netFidelity: 0.0,
            tripleCoverage: 1.0,
            qualifierPreservation: 0.5,
            totalClaims: 2,
            supportedClaims: 1,
            partialClaims: 0,
            unsupportedClaims: 0,
            contradictedClaims: 1,
            warningSummaries: ['存在有向关系方向反转'],
            claimVerdicts: [
              {
                claimIndex: 0,
                claimText: '快速排序先修于冒泡排序。',
                status: 'CONTRADICTED',
                citedIndices: [1],
                matchedTripleIndex: 1,
                issueFlags: ['DIRECTION_INVERSION'],
                reason: '方向与图谱三元组相反',
              },
            ],
          },
        },
      },
    })

    expect(wrapper.get('[data-testid="tutor-scaffold-adaptation-pill"]').text()).toBe('分段降载')
    expect(wrapper.get('[data-testid="tutor-scaffold-signal-basis"]').text()).toContain('42%')

    const card = wrapper.get('[data-testid="tutor-faithfulness-card"]')
    expect(card.text()).toContain('符号证据忠实度（规则代理）')
    expect(card.text()).toContain('存在证据冲突')
    expect(card.text()).toContain('支持度 50.0%')
    expect(card.text()).toContain('净忠实度 0.0%')
    expect(card.text()).toContain('三元组覆盖 100.0%')
    expect(card.text()).toContain('限定词保留 50.0%')

    await card.find('summary').trigger('click')
    expect(wrapper.get('[data-testid="tutor-faithfulness-warnings"]').text()).toContain('存在有向关系方向反转')
    expect(wrapper.get('[data-testid="tutor-faithfulness-claims"]').text()).toContain('方向反转')

    await wrapper.get('.tutor-claim-cite-btn').trigger('click')
    expect(wrapper.emitted('inspect-citation')).toHaveLength(1)

    await wrapper.get('[data-testid="tutor-faithfulness-revise-btn"]').trigger('click')
    expect(wrapper.emitted('revise-by-evidence')).toHaveLength(1)

    // V19 零三元组时必须隐藏忠实度核验卡片
    const zeroWrapper = mount(TutorAnswerCard, {
      props: {
        canRegenerate: true,
        item: {
          answer: '图谱暂未命中。',
          triples: [],
          faithfulnessAudit: {
            riskLevel: 'CAUTION',
            symbolicEntailment: 0,
            contradictionRate: 0,
            netFidelity: 0,
            tripleCoverage: 0,
            totalClaims: 1,
            supportedClaims: 0,
            partialClaims: 0,
            unsupportedClaims: 1,
            contradictedClaims: 0,
            warningSummaries: [],
            claimVerdicts: [],
          },
        },
      },
    })
    expect(zeroWrapper.find('[data-testid="tutor-faithfulness-card"]').exists()).toBe(false)

    // 存在 faithfulnessPatch 时在忠实度面板内展示自动核校建议卡片并支持点击证据定位
    const patchWrapper = mount(TutorAnswerCard, {
      props: {
        canRegenerate: true,
        item: {
          answer: '黑盒测试需要检查内部代码。',
          triples: [{ subject: '黑盒测试', predicate: '依据', object: '软件需求规格说明书' }],
          faithfulnessAudit: {
            riskLevel: 'CONTRADICTION_ALERT',
            symbolicEntailment: 0.2,
            contradictionRate: 0.5,
            netFidelity: -0.3,
            tripleCoverage: 0.5,
            totalClaims: 1,
            supportedClaims: 0,
            partialClaims: 0,
            unsupportedClaims: 0,
            contradictedClaims: 1,
            warningSummaries: ['黑盒测试与内部代码陈述冲突'],
            claimVerdicts: [],
          },
          faithfulnessPatch: {
            status: 'READY',
            triggerReason: 'CONTRADICTED_CLAIM',
            summary: '黑盒测试关注外部规格而非内部源码',
            suggestedRevision: '黑盒测试依据软件需求规格说明书设计用例[1]。',
            correctedClaims: ['已修正测试依据描述'],
            citedIndices: [1],
            generatedMs: 420,
            modelAssisted: true,
          },
        },
      },
    })
    const patchCard = patchWrapper.get('[data-testid="tutor-faithfulness-patch-card"]')
    expect(patchCard.text()).toContain('图谱证据自动核校建议')
    expect(patchCard.text()).toContain('模型核校建议')
    expect(patchCard.get('[data-testid="tutor-faithfulness-patch-revision"]').text()).toContain('[1]')
    await patchCard.get('.tutor-claim-cite-btn').trigger('click')
    expect(patchWrapper.emitted('inspect-citation')).toHaveLength(1)
  })

  it('renders EAPD mixed-initiative bar during probing, emits prefill-reply and bailout-explain, respects interactionBusy, and shows self-bridged / probe-link states', async () => {
    const wrapper = mount(TutorAnswerCard, {
      props: {
        canRegenerate: true,
        interactionBusy: false,
        item: {
          mode: 'RANKED',
          answer: '你已经抓住了两阶段锁，试想如果事务解锁后又重新加锁，会对冲突可串行化产生什么影响？',
          triples: [
            { subject: '两阶段锁', predicate: '保证', object: '冲突可串行化' },
            { subject: '两阶段锁', predicate: '划分', object: '扩展阶段与收缩阶段' },
          ],
          metacognitiveScaffold: {
            stage: 'MONITORING',
            stageLabel: '元认知监控',
            automationBiasGuarded: false,
            stallCount: 0,
            completedCycles: 0,
            summary: '已识别部分理解证据，聚焦缺失的知识联系发起单点追问（1/2）。',
            pedagogicalMove: 'TARGETED_LINK_PROBE',
            pedagogicalMoveLabel: '单关系靶向追问',
            understandingScore: 0.56,
            interactionLoadScore: 0.22,
            probeTurnCount: 1,
            maxProbeTurns: 2,
            targetLinkHint: '「两阶段锁」与关联概念之间的「保证机制」联系',
            quickReplyChips: ['我认为是围绕加锁与解锁阶段的先后限制…', '这部分联系我还不确定，请给个对比例子'],
            canBailoutToExplain: true,
            selfBridgedThisTurn: false,
          },
        },
      },
    })

    const bar = wrapper.get('[data-testid="tutor-mixed-initiative-bar"]')
    expect(bar.text()).toContain('单关系靶向追问')
    expect(bar.text()).toContain('1/2')
    expect(bar.text()).toContain('「两阶段锁」与关联概念之间的「保证机制」联系')

    const chips = wrapper.findAll('[data-testid="tutor-quick-reply-chip"]')
    expect(chips).toHaveLength(2)
    await chips[0].trigger('click')
    expect(wrapper.emitted('prefill-reply')?.[0]).toEqual(['我认为是围绕加锁与解锁阶段的先后限制…'])

    const bailoutBtn = wrapper.get('[data-testid="tutor-bailout-explain-btn"]')
    await bailoutBtn.trigger('click')
    expect(wrapper.emitted('bailout-explain')).toHaveLength(1)

    await wrapper.setProps({ interactionBusy: true })
    expect(wrapper.get('[data-testid="tutor-quick-reply-chip"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="tutor-bailout-explain-btn"]').attributes('disabled')).toBeDefined()

    const convergedWrapper = mount(TutorAnswerCard, {
      props: {
        canRegenerate: true,
        item: {
          mode: 'RANKED',
          answer: '总结很到位！两阶段锁通过扩展阶段与收缩阶段分离保证冲突可串行化。',
          triples: [
            { subject: '两阶段锁', predicate: '保证', object: '冲突可串行化' },
            { subject: '两阶段锁', predicate: '划分', object: '扩展阶段与收缩阶段' },
          ],
          metacognitiveScaffold: {
            stage: 'FADED',
            stageLabel: '支架渐隐',
            automationBiasGuarded: false,
            stallCount: 0,
            completedCycles: 1,
            summary: '已自主补齐核心联系。',
            pedagogicalMove: 'DIRECT_EXPLAIN',
            pedagogicalMoveLabel: '直接结构化解释',
            canBailoutToExplain: false,
            selfBridgedThisTurn: true,
          },
        },
      },
    })

    expect(convergedWrapper.get('[data-testid="tutor-self-bridged-badge"]').text()).toContain('已自主补齐核心联系')
    const probeBtn = convergedWrapper.get('[data-testid="tutor-probe-link-btn"]')
    await probeBtn.trigger('click')
    expect(convergedWrapper.emitted('probe-missing-link')).toHaveLength(1)
  })

  it('toggles .is-jol-masked blur on answer prose during JOL micro-check and hides card during active probe', async () => {
    const wrapper = mount(TutorAnswerCard, {
      props: {
        item: {
          mode: 'RANKED',
          answer: '等价类划分用于设计测试用例，边界值分析作为等价类划分的重要补充。',
          entities: [{ canonicalName: '等价类划分' }],
          triples: [
            { subject: '等价类划分', predicate: '设计', object: '测试用例', score: 0.94 },
            { subject: '边界值分析', predicate: '补充', object: '等价类划分', score: 0.91 },
          ],
        },
      },
    })

    expect(wrapper.find('[data-testid="tutor-jol-calibration-card"]').exists()).toBe(true)
    const prose = wrapper.get('.tutor-answer-prose')
    expect(prose.classes()).not.toContain('is-jol-masked')

    await wrapper.get('[data-testid="tutor-jol-level-75"]').trigger('click')
    expect(prose.classes()).toContain('is-jol-masked')

    await wrapper.get('[data-testid="tutor-jol-cancel-btn"]').trigger('click')
    expect(prose.classes()).not.toContain('is-jol-masked')

    // 当处于 EAPD 单关系追问阻断阶段（canBailoutToExplain=true）时不叠出 JOL 校准卡
    await wrapper.setProps({
      item: {
        mode: 'RANKED',
        answer: '先想想等价类划分与测试用例之间是什么关系？',
        triples: [
          { subject: '等价类划分', predicate: '设计', object: '测试用例', score: 0.94 },
          { subject: '边界值分析', predicate: '补充', object: '等价类划分', score: 0.91 },
        ],
        metacognitiveScaffold: {
          stage: 'MONITORING',
          stageLabel: '监控阶段',
          automationBiasGuarded: true,
          stallCount: 0,
          completedCycles: 0,
          summary: '追问中',
          canBailoutToExplain: true,
        },
      },
    })
    expect(wrapper.find('[data-testid="tutor-jol-calibration-card"]').exists()).toBe(false)
    expect(wrapper.get('.tutor-answer-prose').classes()).not.toContain('is-jol-masked')
  })
})
