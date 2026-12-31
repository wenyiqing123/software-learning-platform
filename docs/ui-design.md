# 前端视觉与可视化设计说明

更新日期：2026-11-23

## 视觉升级第 1 批：全局底座与入口（2026-11-23）

- `authenticated-ui-smoke.mjs` 从生产构建启动隔离的 Vite preview；两种视口分别截图 Guest 登录、学生与管理员路由，以及教学看板空态。共 116 次访问，控制台、未捕获异常、角色重定向、页面溢出、顶部遮挡、按钮挤压、默认控件与原生表格检查零失败。浏览器使用拦截响应，仅验证前端排版，不替代真实后端联调。
- `styles-design-system.css` 的重复主题根合并为一个唯一 token 源；最终 token 为冷灰白画布 `#f7f8fa`、白色内容层、浅灰绿次级层与克制墨绿色品牌色。圆角收敛到控件 8px、主要卡片 12px、标签胶囊 999px；Element Plus 颜色、边框、表格头/hover、焦点环与阴影映射同一 token。
- 删除壳层、提示框与按钮的重复主题覆盖，侧栏由 264px 调整为 240px，内容区限宽 1400px；标题从 26px 调至 24px，描述与 KPI 辅助字号提升到 12–13px，按钮和控件采用 `150ms cubic-bezier(0.2, 0, 0, 1)`。
- 学生总览把关键指标前移，移除大块装饰，保留继续学习、复习和推荐入口；教学总览将指标对齐为同一行，图表刻度加深，空态不占满绘图区。登录页移除背景光晕，固定 40px 标语并平衡换行，主按钮实测对比度 6.81:1。
- 四份全局 CSS 合计从 `80,610 B` 减至 `69,612 B`，设计系统从 `28,189 B` 减至 `24,361 B`；仅全局 CSS 的 `!important` 命中为零。前端 49 个测试文件 / 95 项通过，生产构建成功、0 chunk warnings；共享 CSS `68.03 kB`，gzip `13.62 kB`。

## 视觉升级第 2 批：课程、图谱与助教（2026-11-23）

- 课程阅读采用章节目录加正文两列；进度条、当前章节和 72ch 阅读宽度使用同一套 token。笔记与收藏移到目录侧，默认收起，学习上下文链接继续传递既有参数。
- 知识图谱只保留一层画布外框，搜索、2D/3D 和视图操作合并为工具栏；证据以浅底分隔行呈现。依赖离线显示短故障区和检查连接按钮，不绘制任何替代节点。掌握图谱恢复缺失的证据组件导入，并明确显示个人记录的数据边界。
- 助教采用会话/策略和对话两列，问答模式用分段控件，回答、流式状态和折叠三元组统一排版。Markdown 继续将原始 HTML 当文本，代码块可单独复制，剪贴板拒绝时有状态提示。
- Playwright 132/132：两种桌面视口包含课程空态和笔记展开、图谱 2D/3D/离线、先修路径、掌握图谱证据、助教历史。3D 场景验证了非空像素及拖动前后的画布变化。浏览器使用拦截响应，不等同真实后端联调。
- Vitest 50 文件 / 97 项通过；生产构建成功、0 chunk warnings。四份全局 CSS 合计 `59,519 B`，构建共享 CSS `58.11 kB`（gzip `11.70 kB`）。

## 视觉升级第 3 批：练习与学习记录（2026-11-23）

- 课程练习和到期复习共用选项、进度和判题状态；判题后保留正常文字对比度，正确、错误与补救依据分区展示，继续只在作答后展示答案。
- 错题本使用单层搜索控件和可换行题干；专项练习、每日计划使用浅底筛选栏、可扫描的任务列表和统一状态标签。推荐移除重复介绍卡，长理由完整换行，排序分仍只用于说明推荐优先级。
- 证据微课收拢为单篇阅读文档，沿用 Markdown 安全渲染；学习报告的活动数据改为有语义表头的数值表，刷新和导出同组对齐。
- 双视口 Playwright 全路由 `144/144`，包含有数据的练习、错题搜索、判题诊断、到期复习、推荐空态与长理由、计划、微课和报告。Vitest 50 文件 / 97 项，生产构建 `0` chunk warnings。四份全局 CSS 合计 `55,383 B`，构建共享 CSS `54.10 kB`（gzip `10.46 kB`）。

## 组件策略

- 使用项目已有的 Element Plus 2.14.8，不新增 UI 框架依赖。
- Element Plus 负责按钮、标签、提示和全局中文配置；Lucide 负责业务图标；现有页面业务组件继续保持 Vue 3 原生实现，避免大规模重写造成行为回归。
- 主题 token 集中在 `frontend/src/styles-design-system.css`，包括颜色、边框、阴影、间距和响应式布局。

## 可视化预留

`frontend/src/components/VisualizationViewport.vue` 是知识图谱的统一画布容器，当前承载 G6 2D 图谱，已经预留：

- 2D/3D 模式切换入口，3D 按钮当前为 disabled 占位，不伪装为已实现功能。
- 稳定的画布高度、背景网格、工具栏、图例、加载、错误、空数据和重试状态。
- 重置视图、全屏视图和底部说明插槽。
- `default` 插槽用于放置 G6 或未来 Three.js canvas，不改变后端图谱 API。

后续接入 Three.js 时，只需在该容器中增加 3D renderer 和相同的数据适配层，不需要重做页面布局或学习业务逻辑。

## 当前改造页面

- App shell：侧边栏、顶部栏、用户状态、可折叠角色导航和移动端底部导航。
- `/knowledge`：课程知识图谱。
- `/mastery-map`：个性化掌握图谱。
- 其他课程、练习、报告和管理页面共享同一套视觉 token，并保留原有接口与交互契约。

侧边栏的主导航按“学习闭环、练习与巩固、研究与评估、管理工作台”分组，可折叠并自动展开当前路由所在组；帮助区和版本信息固定在独立底部区域，不再把科研和管理入口堆在左下角。移动端只保留核心学习入口为底部导航，顶部依赖状态压缩为图标按钮，390px 视口经过 Playwright 检查无横向溢出。

顶部依赖状态入口由 `/api/system/status` 和 `/api/ai/dependencies` 驱动，展示真实状态和受影响功能。它不把 AI、图谱异常伪装成成功，也不会阻断已加载的课程、题库和错题页面。

## Wave 2 学习闭环改造

- 新增 `learningContext.ts`，统一保存/读取最近学习小节，并生成课程阅读、图谱、练习、助教之间的上下文查询参数；路由增加 hash 平滑滚动，课程目录、知识点和练习入口不会丢失 `courseId/sectionId/knowledgePointId/entity`。
- `/` 总览增加“继续上次学习、今日待复习、推荐下一步”三个直达入口；`/courses` 增加章节锚点、阅读完成度、课程级快捷入口和本节三项上下文操作。
- `VisualizationViewport` 统一提供 2D/3D、重置、居中、全屏和节点搜索工具；`GraphEvidenceDrawer` 只展示当前真实接口返回的三元组证据，图谱离线时保留诚实的不可用状态，不生成静态替代数据。
- `MasteryMapView` 复用 2D/3D 视口和上下文操作，节点选择后可直接进入课程阅读、专项练习、图谱或助教；个人掌握数据仍只来自当前账号的 MySQL 学习记录。
- `MarkdownContent` 和安全的 `renderSimpleMarkdown` 支持助教回答/流式回答的分段、列表和代码块展示；RANKED 模式不在前端展示服务端附加系统提示词，证据列表可折叠。
- `FeedbackState` 统一加载、错误、空数据和重试/行动入口；自适应专项练习、每日计划和推荐页已接入，其他页面保留已有业务专用反馈但复用同一 token。
- `styles.css`、`styles-graph.css`、`styles-learning.css` 增加统一 token bridge，页面容器、按钮、图谱、题卡、错题和推荐卡片复用 `styles-design-system.css` 的颜色、边框、圆角、阴影和响应式约束；390px 课程阅读和 1440px 图谱页已完成浏览器视觉核验。

## Wave 3/4 收口

- Wave 3 已完成问答对照状态、服务端 CSV/JSON 导出、RANKED 提示词隐藏、认知负荷知情流程、Paas 语义锚点、延后测验和匿名统计页面。
- Wave 4 已将管理员课程/题目启停、题库发布、微课发布接入二次确认；题库 JSON 导入限制为 2MB；管理台、错因配置、微课、教学看板和学习报告统一使用 FeedbackState 与设计 token。
- 管理台表格/列表在窄屏下允许内容换行而不撑破页面；所有空数据、依赖失败和发布状态均显示真实反馈。Three.js 图谱 chunk 仍记录为后续性能优化项。
- 问答指标、人工评分、Paas 和任务用时保持分栏展示；界面不把文本相似度或单次主观评分解释为事实正确性或已经降低认知负荷。

## 全站视觉升级第 4 批（2026-11-23）

- 认知负荷评价工作区将 Paas 九点量表恢复为桌面单行九格、窄屏三列；统一选中态与可点面积，前测/任务/后测三栏和延后测验区域维持清楚的步骤层级。
- 实验对照结果卡使用共享网格轨道对齐标题、回答、指标和评分区域；失败条件保留错误状态，不出现答案评分控件。评价统计改用语义表头与行标题，1440/1280 桌面宽度完整展示各统计列。
- 两个管理员中心的嵌入页面标题降为次级标题，避免 Tab 工作台内重复一级标题；实验中心在管理员导航中的激活态与侧栏滚动定位一并修正。
- 题库文件选择器排除通用表单 label 规则，移除原有强制样式覆盖；同一组件的标签、控件和文本保持各自语义样式。
- Playwright 分开验证微课管理正常数据布局与学生专属课程阅读接口的真实 403 拒绝态；拒绝时草稿动作禁用，不将权限错误当成业务成功。
- 四份全局 CSS 当前为 47,560 B（design system 19,882 B、styles 12,040 B、graph 3,549 B、learning 12,089 B），相较第 3 批 55,383 B 减少 7,823 B；CSS/Vue 源码强制覆盖规则为 0。
- 最新生产构建下双角色/访客截图巡检共 158/158；控制台错误、未捕获异常、非预期 HTTP 错误、横向溢出、按钮文字挤压、默认控件和未样式化表格均为 0。截图保存在临时目录并于提交前清理。

## 任务 2 深度精修（2026-11-21）

- 四份全局 CSS 经过 AST 压缩、重复根变量清理和 token 收敛，保留单规则换行格式便于维护；旧总字节数 75,586，新总字节数 67,131。
- LoginView 改为学术/智能学习平台双栏门面，明确展示“理解课程—连接知识—验证掌握”学习路线，不包含账号、密码、API key 或演示凭据。
- ThreeGraphCanvas 增强选中节点发光、关联边高亮和操作提示；PrerequisitePathPanel 增加目标节点边框、层级连接线和状态颜色；LearningNotesPanel 支持折叠、编辑、删除确认；ExperimentTaskAdminView 增加加载态和开放/关闭确认。
- TutorView 抽取 TutorModeSelector、TutorAnswerCard，保留停止生成、流式状态、证据折叠和 RANKED 后台提示词隔离；PracticeView 抽取 PracticeQuestionCard，保留进度、判题、错因证据和补救跳转；AdminView 抽取 AdminCoursePanel/AdminQuestionPanel；ExperimentsView 抽取 ExperimentResultGrid。
- EvaluationView 继续使用 V15 taskOrder/assignmentId、PRE/POST/DELAYED 测量和 Paas 1–9 语义锚点；页面不采集生理信号，不使用已降低认知负荷等结论性措辞。

## 任务 4/5 最终收口（2026-11-21）

- 新增前端合规守卫测试，扫描 RANKED 后台提示词标识、实验失败渲染、图谱离线状态及总览/推荐/评价/登录文案；守卫不依赖登录数据，也不把后端提示词正文复制到浏览器。
- Vite 通过 `build.rolldownOptions.output.manualChunks` 将 `graph-three`、`graph-g6`、图形布局/渲染器、`element-plus`、`vue-core` 和 `ui-vendor` 分离。图形块按路由懒加载，应用壳不再承担 Three.js/G6 首屏体积；最终构建不再输出原 Three.js 单块超限告警。
- 预览巡检在 1440×900 与 1280×800 覆盖登录、总览、课程、图谱、助教、练习、错题、复习、推荐、实验、评价和管理台入口；未登录时所有受保护路径按设计回到登录页，28 次访问均无控制台错误、页面异常或横向溢出。
- `FeedbackState`、`VisualizationViewport` 和实验结果卡继续遵循“加载、空数据、错误、重试”四态；图谱和实验失败永远不以假数据或成功答案填充。
- 最终静态审计记录四份全局 CSS 共 67,071 B，`!important` 为 0；任务 2 历史表保留当时的提交快照，最终构建以当前文件字节数为准。

## 封版前已登录态排版巡检（2026-11-21）

- `frontend/scripts/authenticated-ui-smoke.mjs` 使用隔离的 `vite preview` 和 Playwright，在 1440×900、1280×800 各访问 14 个学生/管理入口。
- 注入的登录令牌和 API 响应只存在于测试浏览器上下文，不写入生产代码、不修改后端、不伪造实验结论。
- 28 次访问均无控制台错误、未捕获异常、空挂载、横向溢出、顶部导航遮挡或按钮文本溢出；该检查仅验证已登录态前端渲染与排版，不替代真实后端/图谱联调。

## 双角色工作台精修（2026-11-22）

- 学生导航只保留课程阅读、知识图谱、掌握图谱、助教、练习/复习、计划、推荐、微课、个人报告、实验任务和学习评估；管理员不再显示个人错题、个人计划、个人推荐、个人报告或学生量表入口。
- 管理员导航收敛为“教学总览、内容与题库中心、实验与评价中心”三个一级入口；课程/题库/错因/微课和问答实验/任务/评价分别使用 Tab 工作台，旧管理 URL 保留重定向兼容。
- 双角色全路由巡检覆盖 28 条 canonical/兼容路径、两种角色和两种分辨率，共 112 次访问；角色重定向、控制台、溢出、默认控件和原生表格指标均为 0。

## 教学总览可视化（2026-11-22）

- `TeachingDashboardView` 在匿名聚合 KPI 下新增两块真实数据图表：学习活动趋势图（答题次数、答对次数、完成阅读）和薄弱知识点掌握度排行图（按平均掌握度升序展示）。
- 图表数据只来自既有 `/api/admin/teaching-dashboard` 响应中的 `dailyActivity` 与 `weakPoints`，没有新增接口、改变统计口径或生成静态替代数据；无数据时显示诚实空态。
- 图表适配器独立放在 `frontend/src/domain/teachingDashboardCharts.ts`，ECharts 仅在可视化组件中初始化并在卸载/窗口尺寸变化时清理或调整，避免影响其他管理员页面。
- `TeachingDashboardView.test.ts` 增加图表挂载回归断言，适配器测试覆盖日期排序、系列映射和薄弱知识点升序排序；前端全路由双角色巡检仍为 112/112，通过后删除临时 `.ui-audit/` 目录。

## 学习助手多会话工作台（2026-11-22）

- `/tutor` 改为三段式学习对话工作台：左侧会话列表、中间消息/输入区、右侧回答策略说明；支持新建、切换、重命名和删除个人会话。
- `TutorMessageList` 区分用户消息、助教 Markdown 回复、流式生成过程、真实三元组证据和失败重试；RANKED 后台固定证据约束提示词不会出现在历史消息、渲染文本或前端组件中。
- `TutorComposer` 提供 DIRECT/TRIPLES/RANKED 模式、对比开关、快捷提问、停止生成和课程上下文标签；从课程、知识图谱或掌握图谱进入时保留课程/小节/知识点/实体参数，但不自动发起模型请求。
- 继续使用现有 SSE 链路和 `ai_session`/`ai_message` 数据表；依赖异常、连接中断和保存失败均显示真实反馈，不用静态回答或假证据替代。
- 窄屏下三栏收敛为单列，消息区限制阅读宽度，输入区和会话操作保持可点击且不产生横向滚动。

## 视觉质感精修（2026-11-21）

- 设计系统改为冷灰白画布 `#f6f8fb`、白色内容层和 `surface-tint` 次级分组；主品牌色收敛为 `#0f766e`，成功/警告/错误继续使用低饱和浅底语义色。
- 完整映射 Element Plus `--el-*` 变量，包括主色、页面/空白背景、边框层级、文本层级、输入 focus 光环、表格表头和阴影，减少自定义卡片与 Element 控件的风格割裂。
- App shell 保持原业务布局，收紧侧栏/顶栏对比和页面留白；按钮、链接、输入、表格行统一 `150ms ease` hover/focus-visible 反馈，数字区使用 `tabular-nums`。
- Dashboard、图谱、助教、推荐和实验保留原信息架构，仅调整表面层级和强调色；CourseView 阅读正文限制为约 `76ch`、行高约 `1.75`，Markdown 代码块使用轻量深色代码面板。
- AdminView 表单、EvaluationView 评估表单和 Paas 量表统一输入边框、圆角、focus 光环和选中态；没有新增后端接口、业务状态或实验结论。
- 本轮临时截图位于 `frontend/.ui-audit/`，验收完成后删除，不进入仓库。

## 全仓样式体检与全路由验货（2026-11-21）

- 静态幽灵类名扫描覆盖 `App.vue`、全部 views 和 components，并对照四份全局 CSS 与各组件 `<style>`；最终静态缺失类名 `0`。初始问题主要集中在 Evaluation、教师/管理台、实验任务、微课页面，以及拆分后的 Admin 子组件：父组件 `scoped` 样式无法覆盖子组件内部模板。
- `main.ts` 的 CSS 顺序为 Element Plus → `styles.css` → `styles-graph.css` → `styles-learning.css` → `styles-design-system.css`；没有发现四份全局 CSS 的同名选择器交叉覆盖。新增基础兜底集中在设计系统中，避免次级页面出现浏览器原生控件。
- `authenticated-ui-smoke.mjs` 现覆盖 router 的 24 条页面路由，在 1440×900 与 1280×800 共执行 48 次已登录态访问；控制台错误、未捕获异常、空挂载、横向溢出、顶部遮挡、按钮文本溢出、默认未美化控件和未样式化表格均为 0。
- 视觉指标同时记录最大卡片嵌套深度、页头存在性、页头说明存在性、主按钮/控件数量和标题字号；截图只写入临时 `.ui-audit/`，验收后清理。

## 里程碑 M4 终版视觉验收与设计规范锁定（2026-11-24）

- **设计系统核心 Token 与四份 CSS 归属权锁定**：
  - 前端样式严格遵循单向覆盖流：Element Plus 2.14.8 vendor CSS → `styles.css` → `styles-graph.css` → `styles-learning.css` → `styles-design-system.css`。
  - 四份全局 CSS 最终大小与职责边界：
    - `styles-design-system.css`（28,734 B）：全站唯一 token 源；统一冷灰白画布 `#f7f8fa`、白色内容层、浅灰绿次级层与克制墨绿品牌色 `#0f766e`；映射 Element Plus `--el-*` 变量（主色、边框、表头/hover、对话框圆角 12px、输入框圆角 8px、无障碍 focus-ring）；管理通用按钮（`.button-dark`, `.button-outline` 等）、通用输入框、反馈状态与无障碍减弱动效适配；
    - `styles.css`（15,535 B）：掌控 App shell 响应式框架布局、侧边栏折叠/展开、顶部栏、面包屑导航、页面标题排版与全站媒体查询（900px 折叠侧栏、620px 移动端底部导航）；
    - `styles-learning.css`（11,389 B）：纯粹内聚于学习与评测业务领域，覆盖选择/判断题卡（`.quiz-layout`, `.answer-option`）、错题行、固定间隔复习队列、动态学习计划卡、微课阅读流、Paas 桌面单行 9 格量表与实验结果网格；
    - `styles-graph.css`（3,297 B）：内聚于知识图谱画布容器、图例、工具栏、先修路径层级面板与全屏沉浸视口；
    - 四文件合计 **58,955 B**；全仓全局 CSS 与全部 49 个 Vue SFC 模板中 `!important` 严格为 0。
- **双角色空间与工作台架构锁定**：
  - **学生空间（5 大核心学习分组，16 个 Canonical 路由）**：基础学习（`/courses`、`/knowledge`、`/mastery-map`、`/tutor`）、题库练习（`/practice`、`/adaptive-practice`）、复习规划（`/wrong-book`、`/review`、`/study-plan`）、微课微测（`/micro-lessons`、`/evaluation`、`/learning-report`）、受限任务（`/experiment-tasks`、`/experiment-run`）；
  - **管理员空间（3 大聚合工作台中心）**：教学总览（`/teaching-dashboard`）、内容与题库中心（`/admin/content`：含课程、题库版本导入、错因诊断、已发布微课 4 个 Tab 面板）、实验与评价中心（`/admin/experiments`：含对照实验、任务与分组、评价统计 3 个 Tab 面板）；同时兼容保留独立 `/experiments` 路由与 7 条 Legacy 管理端重定向；
  - **表单防丢离开确认守卫（`useUnsavedChanges`）**：支持浏览器原生同步 `beforeunload` 与 Vue Router 异步路由守卫；管理端课程编辑、错因诊断、题库版本导入、实验任务草稿有变动时，切换 Tab 或路由触发异步确认，用户取消则安全恢复原选项并保留所有已输入内容；成功保存重置基线；
  - **修改密码安全对话框（`ChangePasswordDialog`）**：在顶部栏用户菜单统一唤起，表单客户端校验当前密码、新密码格式（8~72 字符）与二次确认一致性，修改成功后撤销所有活跃 Token 并安全重定向至 `/login`。
- **固定案例目录、纯浏览器内存批次队列与向导状态机**：
  - **固定案例目录**：管理员实验中心提供 8 条预置案例（`fixed-suite`），不含答案 key，也不构成参考答案语料；
  - **纯浏览器内存批次队列（Browser-only batch queue）**：批次实验完全在浏览器端内存中串行调度，逐项请求真实接口并独立保存，失败继续推进；队列与进度不声称服务端持久队列或刷新恢复；支持实时进度、暂停、继续、跳过与错误重试；支持包含套件元数据的 UTF-8 BOM CSV 与 JSON 导出；
  - **评估向导与平衡顺序**：评估向导严格按 PRE -> INTERVENTION -> POST -> EFFORT 四阶段流转，以服务端返回的 `taskOrder`（`A→B` 或 `B→A`，V16 Schema 支持）与 `completedPhases` 为唯一权威；提交后测并完成 Paas 九点量表后闭环结单；严格遵循自愿参与、顺序平衡原则，严禁采集生理信号，严禁出现“已降低认知负荷”等预设结论。
- **真实运行态视觉巡检（Playwright UI Smoke）与基线数据**：
  - 覆盖双视口（1440×900 与 1280×800）、三角色（STUDENT, ADMIN, GUEST），覆盖 29 条路由与 4 个新增进阶场景（草稿防丢拦截、修改密码表单校验、学生端实验运行参考答案隔离、A/B 评估顺序展示），实测 **170/170 场景全部通过**，0 控制台异常、0 未捕获 JS 错误、0 布局横向溢出；
  - **排版与视觉边界已知特征说明**：
    - 课程笔记 rail：采用 sticky 边栏抽屉，大屏固定右侧、小屏折叠收纳为顶部抽屉；
    - 题后诊断内容高度：根据干扰项匹配结果动态自适应展开，无多余空高；
    - Tutor 助教 empty-state：无消息时居中展示智能助教引导标题与 2×2 轻量推荐提问卡片，侧栏空时展示简短引导；
    - Admin 实验与内容中心全长滚动：在 1440/1280 视口下横向无溢出，纵向随批次卡片和版本记录自然延伸；
    - Question bank 表单留白：左右双列分别承载版本创建与 JSON 批次导入，保持两列顶部对齐；
    - Dashboard empty chart：在无学情数据时呈现居中空态图形与文字提示，不占满整个画布区域；
    - 临时截图目录 `.ui-visual-review` 在巡检完成后彻底自动清理。

## AI 学习助教产品化对话工作台重构（2026-11-25）

- **剥离实验术语、锁定图谱增强模式**：
  - 彻底移除助教页的 `TutorModeSelector.vue`（`DIRECT`/`TRIPLES`/`RANKED` 三档切换）及“回答策略说明”折叠卡与“对比三种方式”开关（三档对照、消融及批量运行严格收敛保留在 `ExperimentsView` 与 `/experiment-run`）；
  - `/tutor` 后台静默锁定 `RANKED` 图谱增强模式请求 SSE 流式接口（`/api/ai/ask/stream`），界面不暴露任何模式词及后台固定证据约束系统提示词；对历史保存的旧模式消息平滑兼容性展示正文与三元组证据，自动剥离残留文本前缀。
- **全视口双栏工作台（零双滚动条）与沉浸式呼吸排版**：
  - 通过 `styles.css` 中的 `.app-shell:has(.tutor-page)` 锁定 `100dvh` 视口高度并去除 `.page-content` 外框灰边与多余留白，消除双滚动条及画中画套框；
  - 将页头与对话顶栏二合一为单一 `50px` 紧凑顶栏（包含侧栏切换、标题/说明及上下文快捷入口），释放约 `90px` 垂直呼吸空间；
  - 左侧为 `228px` 可收起会话侧栏，采用智能默认折叠策略（视口 `< 1360px` 或携带课程/知识图谱上下文进入时默认折叠，宽屏无参进入保持展开，桌面 `> 900px` 顺滑并排收展、`<= 900px` 抽屉收纳），会话条目支持单行省略与 hover/聚焦浮现的重命名/删除图标按钮；
  - 右侧对话流限宽 `760px` 居中阅读：用户提问为右对齐浅底紧凑气泡，助教回复采用去外框的纯净编辑排版；2×2 欢迎卡片精简为“标签 + 问句”双层轻结构，底部输入胶囊上方配备柔光渐隐遮罩；知识图谱三元组默认折叠收纳为“已参考 N 条课程图谱证据”引用来源胶囊并支持一键跳转图谱；
  - 支持智能吸底滚动、用户上滑暂停抢滚与圆形“回到底部”按钮、以及复制全文、重新生成、分步学习引导、前往图谱等轻量操作；原底部独立的分层提示大面板平滑融入消息流与输入胶囊；
  - 底部为圆角悬浮胶囊输入框，支持多行自动增高、`Enter` 发送 / `Shift+Enter` 换行、严格 IME 中文组合态防误发送保护、可关闭的学习上下文胶囊标签及停止生成按钮；
  - 四份全局 CSS 当前字节数：`styles-design-system.css`（30,169 B）、`styles.css`（20,374 B）、`styles-learning.css`（11,389 B）、`styles-graph.css`（4,227 B），合计 **66,159 B**，全仓 `!important` 严格为 0。

### 导航精简与 `/tutor` 沉浸态自动收起补充（2026-11-25）

- **单行顶栏与二级子导航整合**：移除学生端顶部横向二级导航条（`.student-sections-strip`），将 `STUDENT_SECTIONS` 分组子项整合至左侧主导航栏；展开态在当前激活分组下方呈现 `.nav-sublist` 竖线缩进子项，同时保持主菜单顶层 `.nav-item` 仍为 5 项。
- **进入 `/tutor` 自动收缩为主图标轨 + 悬浮弹层（方案 2）**：进入 AI 学习助教页自动切换为 `.app-shell.is-sidebar-collapsed`（`72px` 图标轨）并隐藏重复的左侧 `.help-box` 引导卡片，离开 `/tutor` 自动恢复原状；缩展控制按钮（`[data-testid="sidebar-collapse-toggle"]`）左移紧靠侧边栏边缘（`.topbar` 左侧内边距 `12px`），搭配与左侧菜单同源实时同步的可点击三级面包屑（空间根 / 主菜单分组 / 当前页快捷切页下拉 `[data-testid="breadcrumb-page-switcher"]`）。收缩态悬停或聚焦主导航图标时，通过 `<Teleport to="body">` 弹出全局无作用域样式弹层（`[data-testid="sidebar-flyout-menu"]`），支持查看并切换分组下的全部子页面。
- **对话画布无边框一体页头与会话级“分步提示”开关**：移除原先带底部分割线的 `.tutor-topbar`，改为与白色对话区无缝融合的 `.tutor-canvas-header`；空状态（Welcome View）仅在左上按需保留会话展开/新建与右上紧凑的 `<LearningContextActions>` 上下文按钮组，居中展示唯一 `<h1>`（`AI 学习助教`）与引导卡片，消除双页头与视觉分割感。输入区“分步提示”升级为当前对话级开关按钮（`[data-testid="tutor-hint-toggle"]`，`role="switch"`），开启后在当前会话连续提问均持续走分步引导提示流，切换或新建对话自动隔离记忆状态。
- **分步提示分层证据展示与防剧透/去重设计（方案一）**：
  - **第 1 级（思考方向）**：只呈现方向提示与“展开第 2 级提示”入口，不再提前附带完整三元组折叠面板，避免剧透答案；
  - **第 2 级（课程图谱证据）**：抽出独立组件 `HintEvidenceTable.vue` 将三元组渲染为三列表格（`核心实体` 可点按钮 `.hint-entity-link`、`图谱关系` 标签 `.hint-relation-pill`、`关联结论 / 对象`），配合 `.hint-evidence-direct` 直接展示与“在图谱中查看”跳转，取代原本“纯文本清单 + 外挂重复折叠面板”的双重冗余结构；
  - **第 3 级（完整解析）及助教正文 Markdown 排版升级**：后端 `TutorHintService` 提示第 3 级按 `### 核心结论`、加粗术语、`### 要点解析`、列表与引用块结构化生成 Markdown；前端 `domain/markdown.ts` 与 `MarkdownContent.vue` 通过安全 AST 解析统一支持三四级标题、`strong`/`em`/`code`、有序与无序列表、引用块（`.markdown-quote`）、分割线（`.markdown-hr`）与管道表格（`.markdown-table-wrap` / `.markdown-table`），并由 `styles-design-system.css` 提供 `.markdown-content` 令牌化排版样式；同一轮上方已展示第 2 级时第 3 级自动隐藏重复折叠面板，无前序第 2 级的独立历史记录折叠面板同步复用 `<HintEvidenceTable>`。

### 全屏知识与掌握图谱沉浸画布升级（2026-11-25）

- **真正 100% 铺满全屏点阵背景（消灭白边/裁切边界）**：为 `VisualizationViewport` 补充原生 Fullscreen API 监听与页内固定全屏兜底（`.visualization-viewport:fullscreen` / `.visualization-viewport.is-fullscreen`，支持按钮双向切换与 `Escape` 退出）；全屏时 `.visualization-stage` 通过 `position: absolute; inset: 0; width: 100%; height: 100%` 将点阵网格和内部 G6 2D / Three.js 3D `<canvas>` 铺满整张 `100vw × 100dvh` 视口，修复原三行 Grid 未显式划分高度导致的上下白带裁切与透明边界问题。
- **背景内悬浮 HUD 与图例布局**：全屏态下将左上标题说明卡（“.visualization-heading”：如“个人掌握关系 G6 2D / 颜色表示当前掌握状态；可切换 2D/3D 视图并从节点继续学习。”）、可选搜索框、右上工具胶囊（工具栏提示全屏态自动设为 `:teleported="false"` + `placement="bottom"` 保证停留在浏览器 Top Layer 内且不溢屏外）以及左下“掌握程度”图例卡片（`.visualization-footer`）均采用半透明磨砂玻璃样式直接悬浮布局在点阵背景内部。
- **全屏自适应缩放与节点学习直达**：抽离 `frontend/src/domain/graphViewport.ts`（`bindGraphViewportSync`、`graphViewportPadding`），在 `MasteryMapView` 与 `GraphView` 中统一监听 `ResizeObserver`、G6 `afterlayout` 与全屏切换，动态设置兼顾悬浮控件安全区的内边距（全屏 `[92, 56, 76, 56]`、常态 `[56, 48, 60, 48]`）并适时执行 `resize()` + `fitView()`，配合适度增加的力导向中心引力（`gravity: 14`），彻底防止多连通图谱边缘节点裁切；新增全屏 `#overlay` 悬浮节点卡片（共享 `.fullscreen-node-card` 样式），支持直接在全屏态从选中节点跳转“课程阅读 / 专项练习 / 围绕此知识提问”。

### 管理端用户管理与独立学情画像中心（2026-11-25）

- **独立第 4 个管理员一级工作台（`/admin/users`）**：在 `App.vue` `adminItems` 与路由新增“用户管理”入口（对应 `AdminUserManagementView.vue` 与抽屉组件 `AdminUserProfileDrawer.vue`），支持关键词、角色、启停状态筛选，新建用户、编辑资料/角色、重置密码、启停及“强制下线”安全会话治理，并严格锁定操作防呆（管理员不能停用或降权当前登录账号自身，停用/改角色/重置密码均自动吊销目标账户有效刷新令牌）。
- **白名单脱敏的单用户独立画像抽屉**：点击列表项右侧滑出 4 维独立学情抽屉（账号与实验、课程与掌握、错题与复习、助教活跃），明确屏蔽学生私人笔记（`learning_note`）、收藏与去标识化科研评估原始分数/反馈文本；在 `ExperimentTaskAdminView` 任务派发区联动增加按需勾选学生账号选择器，取代盲目手填数据库 ID。

### 句子级图谱引用联动与 Mermaid 交互式图表渲染（2026-11-25）

- **纯前端句子级图谱引用联动**：新增确定性对齐引擎 `frontend/src/domain/citationAlignment.ts`，按 `[1..N]` 真实三元组跳过 Markdown 代码块/行内代码/URL 匹配正文句子实体，在 `MarkdownContent.vue` 句末渲染学术风上标引用按钮 `[k]` 与悬浮三元组预览 tooltip（`主体 — 关系 — 客体`）；在 `TutorAnswerCard.vue` 呈现客观实体覆盖概览（`回复提及了 X/Y 条已检索图谱证据中的实体`，不出现“正确率/置信度”等不当措辞），点击 `[k]` 自动展开折叠的图谱证据面板、平滑滚动定位并短暂高亮第 `k` 条三元组（保留前往 `/knowledge?entity=...` 跳转入口）；无三元组时零虚构标注，严格零后台系统提示词与模式标签泄露。
- **跨模块懒加载 Mermaid 交互图表**：扩展 `domain/markdown.ts` 识别 `mermaid` 代码块及其流式闭合状态（`closed?: boolean`）；新建 `MermaidDiagram.vue` 统一服务 AI 助教、课程正文（`CourseView.vue` 已接入 `MarkdownContent`）与证据微课（`MicroLessonView.vue`），未闭合时展示稳定代码占位、闭合后按需 `await import('mermaid')` 渲染，强制 `securityLevel: 'strict'` + SVG DOM 清理与浅色设计系统配色，提供**图表/源码切换**、**复制源码**、**弹窗放大与缩放重置**及**下载 SVG**，语法错误自动诚实降级并提示`图表语法暂无法渲染，已切换为源码视图`；欢迎页 2×2 卡片第 3 项更新为软件工程流程图示例提问；`vite.config.ts` 按需拆分为 `mermaid-elk`（1,463.38 kB）、`mermaid-core`（1,307.51 kB）、`mermaid-layout`（766.80 kB）、`mermaid-math`（258.97 kB）及按需加载图种子包，构建 0 error、0 chunk warning，全仓保持 `0 !important`（四份全局 CSS 合计 66,159 B）。

### 双值掌握度（历史峰值解锁 + 可解释时间衰减保持度）与遗忘预警（2026-11-25）

- **统一双值呈现与共享渲染辅助（`domain/masteryRetention.ts`）**：提取共享前端辅助模块（兼容缺省旧字段安全回退），在 `MasteryMapView.vue`（节点双进度条：底影历史峰值 + 前景当前保持度、全屏节点卡片、清单条目）、`PrerequisitePathPanel.vue`（`历史峰值 X%（峰值达标已解锁）` 说明与当前保持度）、`DashboardView.vue`（概览指标副标题与知识点记忆风险提醒条）及 `RecommendationsView.vue`（推荐头部预警徽章与保持/峰值提示）统一落地，保持全仓 `0 !important` 与 `0 missing classes`。
- **非纯颜色语义预警与一键复习直达**：针对 `FADING` / `DUE` 知识点显示带图标与天数的文字徽章（`待巩固 · 已隔 N 天` / `遗忘预警 · 已隔 N 天`），并在掌握图谱、先修路径、首页与推荐视图提供直达 `/practice?knowledgePointId=...`（定向复习）与 `/review`（间隔复习）的便捷入口；各界面显式附带可解释规则说明（“基于距上次有效学习天数的可解释遗忘衰减规则：间隔 ≤ 1 天不衰减，超过 1 天按常数半衰期 14 天估算当前保持度；先修解锁门槛 60% 严格以历史峰值为准，不因久未复习而回退锁死”），严禁机器学习/BKT/DKT 等越界措辞。

### 费曼“以教促学”图谱对照自检工作流（2026-11-25）

- **`/tutor` 双活动分段切换（严禁实验术语回流）**：顶部无边框画布栏放置纯净的 `自由答疑` / `费曼自检` 双标签切换，不引入任何 `DIRECT` / `TRIPLES` / `RANKED` 选项；外层 `<KeepAlive>` 在切换活动时保留未提交的费曼讲解草稿；支持 `/tutor?activity=feynman&entity=...` 深链接跳转自动预填目标概念，但不自动发起评估请求。`LearningContextActions.vue` 为学生端补充“费曼自检”快捷跳转入口（`/tutor` 页内保持自动去重隐藏）。
- **`FeynmanTeachBackPanel.vue` 单屏内滚动诊断区**：复用 `var(--surface-soft)` 单层卡片与轻量排版，严格满足 `1440×900` 与 `1280×800` 单屏内部滚动（无双滚动条、无白卡套白卡、`0 !important`、`0 missing classes`），涵盖知识点快选芯片与输入（兼容 IME 中文输入与 `Ctrl/Cmd + Enter` 快捷键）、字数实时校准（10–2000 字）、四格诊断反馈（① 已覆盖要点；② 可点击跳转 `/knowledge?entity=...` 的遗漏真实图谱关联；③ 接入 `MarkdownContent.vue` 渲染的易混纠偏；④ 启发式追问 + “基于追问继续完善讲解”追写模板）、默认折叠的真实图谱证据胶囊及底部辅助自检免责小字（“基于当前课程知识图谱三元组对照生成的辅助自检建议，仅供学习参考，不作为正式成绩评定”）。接口或图谱故障时完整保留学生已输入讲解文本并展示诚实错误重试态。

### 开源标杆前端交互与循证体验第 1 批精修（2026-11-26）

- **`UI-1` 内容形状骨架屏占位体系（`ContentSkeleton.vue`）**：基于 `styles-design-system.css` 令牌封装 `reading` / `flashcard` / `cards` / `list` 四种几何形状骨架占位，遵守 `@media (prefers-reduced-motion: reduce)` 降级并接入 `FeedbackState.vue`、`DashboardView.vue`、`CourseView.vue`、`WrongBookView.vue` 与 `FlashcardsView.vue`，消除异步首屏 CLS 布局跳动。
- **`UI-2` 全局 `?` 快捷键帮助浮层与 `<KbdBadge>` 键帽组件**：新建 `domain/shortcuts.ts`、`KbdBadge.vue` 与 `KeyboardShortcutsModal.vue`，并在 `App.vue` 顶栏提供助记入口与严格输入框/IME 隔离防护（焦点位于 `input`/`textarea`/`select`/`contenteditable` 或中文输入法组合态时按 `?` 绝不误弹），同时统一 `FlashcardsView.vue` 快捷键提示键帽；支持 `Escape` 关闭与焦点还原。
- **`FN-1` 助教 `[k]` 引用悬停/聚焦证据气泡（`CitationInlinePopover.vue`）**：在 `MarkdownContent.vue` 与 `TutorAnswerCard.vue` 中将内联 `[k]` 引用升级为可交互且按可视边界自适应锚点的证据气泡（悬停或键盘聚焦显示 `[k]` 三元组 `主体 — 关系 — 客体` 与直达 `/knowledge?entity=...` 的“在图谱中查看”链接，`Escape` 可关闭），同时完整保留点击 `[k]` 展开底部证据抽屉并高亮第 `k` 条及打开右侧焦点抽屉的既有联动，零 `RANKED` 后台提示词泄露。
- **`FN-2` 错题本知识点分布统计条与“带题干问助教”（`WrongBookView.vue`）**：在错题复习页增加确定性计数统计的知识点分布微统计条（展示题数、占比、累计答错次数，支持点击按知识点筛选/重置），并在每条错题操作列新增不与练习主轮廓冲突的“带题干问助教”快捷按钮（`.wrong-ask-tutor-btn`），携带知识点上下文与题干跳转 `/tutor` 预填输入框，严禁自动触发大模型请求或附带/泄露标准答案；全局四份 CSS（`styles-design-system.css` 33,507 B、`styles.css` 21,392 B、`styles-learning.css` 11,389 B、`styles-graph.css` 4,227 B）合计 **70,515 B**，全仓保持 `0 !important`、`0 missing classes`。

### 开源标杆高价值新功能第 2 批落地（2026-11-26）

- **`NF-1` 双概念知识图谱结构化对比面板（`conceptComparison.ts` / `ConceptComparisonPanel.vue` / `GraphView.vue`）**：在 `GraphView.vue` 顶部视图分段切换新增第三标签 **“概念对比”**（不干扰既有 2D G6、3D Three.js、多跳扩展、最短桥接路径与先修学习路径），复用现有只读 `/knowledge/graph` 响应执行纯确定性集合运算，输出 **直接关联 / 共同关联节点 / 各自独有邻接关系** 三栏对比矩阵；提供 `结构化分析SA vs 面向对象分析OOA`、`需求分析 vs 系统设计`、`数据流图DFD vs 用例图` 预设与左右对调、同概念拦截提示、任一实体点击一键聚焦主图谱及携带对比上下文预填 `/tutor`（严禁自动发送）；任一侧图谱 503 或离线时诚实降级展示未连通提醒，绝不虚构伪造节点或关系。
- **`NF-2` 管理端知识资产覆盖度体检面板（`AdminCoverageAuditView.vue` / `AdminContentCenterView.vue`）**：保持管理员 3 大顶层工作台与二级菜单结构不变，在“内容与题库中心”新增第 5 个标签页 **“覆盖体检”**（同步纳入 `navigation.ts` 左侧二级子菜单与面包屑切换）；顶部展示 `tabular-nums` 四维汇总卡片、支持按课程与缺口类型（全部 / 缺练习题 / 缺错因诊断 / 缺微课 / 缺闪卡支撑）过滤，展示透明规则说明与单层表格（无嵌套白卡），点击每行确定性缺口标签旁的补录按钮（如“补录题库”“配置错因”“管理微课”“补全知识点”）直接携 `courseId` 切换至对应管理 Tab，全程兼容暗黑模式、`1440×900` & `1280×800` 零横向溢出。

### 师生答疑实时闭环与学生使用文档工作区（2026-11-28）

- **AI 未覆盖问题转交与 `/tutor` 教师答疑全闭环（`TutorAnswerCard.vue` / `TutorTeacherQaPanel.vue` / `useTeacherReplyNotifications.ts`）**：
  - 在 `/tutor` 顶部无边框活动分段切换增设第 3 标签 **“教师答疑”**（含未读回复徽章，支持 `/tutor?activity=teacher&questionId=...` 深链接定位），并在消息卡片底部针对图谱在线 `0` 三元组响应展示“已自动转交任课教师解答”提示或失败一键重试按钮；对图谱/模型 `503` 异常绝不误触发转交且严禁泄露任何后台提示词。
  - `App.vue` 集成角色敏感的全局 SSE 通知监听器（仅在 `STUDENT` 登录态建连、支持 4s 退避重连与零阻塞 `networkidle`），老师解答后于窗口右下角弹出可直达 `/tutor?activity=teacher&questionId=...` 的实时通知浮窗；`TutorTeacherQaPanel.vue` 具备符合语义层级的 `<h1>` + `.section-description`、状态筛选与 Markdown 教师解答渲染，打开即自动同步已读并扣减未读角标。
- **管理端“学生答疑”工作台（`AdminUnresolvedQuestionsView.vue` / `AdminContentCenterView.vue`）**：在“内容与题库中心”接入第 6 标签页与左侧二级子菜单 **“学生答疑”**，支持三项待办/已办/累计 KPI 统计、状态筛选与关键词检索、左侧提问队列 + 右侧详情/Markdown 教师解答编辑（附 `useUnsavedChanges` 未提交离开防丢确认），提交后即时更新待处理计数。
- **学生端专属使用文档（`StudentGuideView.vue` / `/guide`）**：在 `App.vue` 顶栏 `快速检索 Ctrl K` **紧邻左侧**放置角色隔离的 **“使用文档”** 快捷入口（`ADMIN` 严格不可见，保持学生端左侧 5 组导航结构不变），提供吸顶目录 + 移动端下拉章节切换 + 7 个无学术越界措辞的核心功能使用指南章节与 `<KbdBadge>` 快捷键速查；全局四份 CSS（`styles-design-system.css` 34,750 B、`styles.css` 23,243 B、`styles-learning.css` 11,389 B、`styles-graph.css` 4,227 B）合计 **73,609 B**，全仓严格 **0 `!important`**、**0 missing classes**。

### V23 第 3 批：教师端教研反哺联动与学生端考前复习讲义设计规范（2026-12-09）

- **`R3-NF-1` 教师端“高频盲区 → 一键教研反哺”路由上下文设计（`domain/teachingFeedback.ts`）**：
  - 统一串联管理端 **V19 未解问题（`AdminUnresolvedQuestionsView.vue`）**、**教学总览薄弱知识点与共性错因（`TeachingDashboardView.vue`）** 及 **资产覆盖体检（`AdminCoverageAuditView.vue`）** 至目标内容工作台（`MicroLessonAdminView.vue`、`AdminView.vue`、`QuestionBankView.vue`、`AdminDiagnosisView.vue`）；
  - **防误触发与脏草稿保护**：仅做 URL Query 上下文展示（如来源卡片 `micro-lesson-mistake-hint` / `diagnosis-feedback-banner` / `question-bank-feedback-banner`）与手动点击显式预填按钮操作，严禁自动提交落库或自动触发 LLM 请求；若离开前教师回复框存在未提交输入，由 `ConfirmDialog` 先行确认放弃后再清空脏状态跳转，避免与 `useUnsavedChanges` 路由守卫二次弹窗冲突；保持管理员 3 大顶层工作台不变。
- **`R3-NF-3` 学生个人考前复习讲义与打印规范（`StudyPortfolioHandoutPanel.vue` / `LearningReportView.vue` / `domain/reviewHandout.ts`）**：
  - 在 `LearningReportView.vue` 顶部融入紧凑双模式分段切换（`阶段性报告` / `考前复习讲义`，支持 `?mode=handout` 直达），由独立请求序号保护并发切换；
  - `StudyPortfolioHandoutPanel.vue` 顶部工具栏（`.handout-controls.no-print`）提供 5 大真实数据板块复选框（概况与诊断摘要、遗忘预警与薄弱点、错题归因要点、费曼自检遗漏点、个人笔记与收藏）、一键下载 UTF-8 Markdown（`.md`，由纯函数 `buildReviewHandoutMarkdown` 对特殊标题 `#`/`|`/`` ` ``/HTML 进行安全转义）以及 `window.print()` 打印 / 另存 PDF 按钮；
  - 样式与排版严格遵循单层 `.handout-sheet` + `.handout-subcard` 层次（`var(--surface)` / `var(--surface-soft)` / `var(--surface-tint)` 避免嵌套白卡）、零 `#hex`、字号均落于设计系统离散阶梯（最小 `12px`）、`@media print`（定义于 `styles-design-system.css`）自动隐藏导航栏、顶部栏与操作按钮且全仓严格维持 **`0 !important`**；
  - **V23 终版静态与双视口基线**：四份全局 CSS 精确共 **104,014 B**（`styles-design-system.css` 58,044 B、`styles.css` 29,094 B、`styles-learning.css` 12,246 B、`styles-graph.css` 4,630 B）；`scan-vue-classes.mjs --check` 扫描 **90 个 Vue 文件 / 3,999 处模板类名用法 / 0 missing classes**；Playwright 双视口（`1440×900` & `1280×800`）覆盖 `student-review-handout` 与 `admin-teaching-feedback-flow` 共 **216/216 场景 passed**（0 横向溢出、0 按钮挤压）。

### `EDC × BEKO` 课件原文溯源卡片与 `EF-IDF` 桥梁路径优选精修（2026-12-14）

- **EKG 课件原文双层溯源视觉层次（零侵入 `spaceId=1`）**：
  - 在 `GraphEvidenceDrawer.vue`（图谱证据抽屉）、`CitationInlinePopover.vue`（正文 `[k]` 悬停证据气泡，引文采用 2 行 `line-clamp` 防撑破浮层）、`TutorAnswerCard.vue`（底部折叠证据清单跨列溯源条）及 `TutorView.vue`（右侧引文详情抽屉）统一新增按需渲染的课件溯源块：仅当三元组携带真实 `provenance`（`spaceId=2` 课件旁路索引命中）时展示 **课件小节与页码出处 + `[条件/范围/否定/时间]` 限定词胶囊 + 逐字原文证据句**，缺省时保持原样零占位噪声；
  - 所有新增样式均收敛在组件 `<style scoped>` 中，严格使用 `var(--surface-soft)`、`var(--surface-tint)`、`var(--accent)`、`var(--accent-soft)`、`var(--accent-strong)`、`var(--text-muted)` 与 `12px` 离散字号，全仓维持 **`0 #hex`（`.vue <style>`）、`0 !important`、`0 missing classes`**。
- **BEKO `EF-IDF` 桥梁路径优选反馈（`GraphView.vue` / `domain/graphAlgorithms.ts`）**：
  - `findEntityBridgePath` 升级为等长最短路径有界枚举（上限 32 条）+ 逆度数信息量（`EF-IDF`）确定性优选；当存在多条等长候选路径时，在桥梁步骤下方以克制小字标注 `已从 K 条等长路径中按实体信息度（EF-IDF）优选桥梁路径`，同时 `searchEntity` 2 跳扩展改用 `selectSpecificNeighborsForExpansion` 过滤泛化大节点。
- **增量验收静态与双视口基线**：`scan-vue-classes.mjs --check` 扫描 **90 个 Vue 文件 / 4,019 处模板类名用法 / 0 missing classes**；4 份全局 CSS 保持 **104,014 B**；Playwright 双视口（含带 `provenance` 夹具的图谱/对比场景）**216/216 场景 passed**（0 横向溢出）。

### V24 图空间 3 九门中文学科切换与多学科溯源界面精修（2026-12-15）

- **中文学科标签徽章（`GraphEvidenceDrawer.vue` / `CitationInlinePopover.vue` / `TutorAnswerCard.vue`）**：
  - 扩展 `TripleProvenance` 类型与 `citationAlignment.ts`（新增 `formatTripleProvenanceSubject`），当 `spaceId=3` 命中返回 `subjectName` 时，在图谱证据抽屉、正文 `[k]` 悬停证据气泡及助教折叠证据列表按需展示精简圆角中文学科胶囊（采用 `var(--accent-soft)` / `var(--accent-strong)` 与 `12px` 离散字号，缺省时完全不渲染）；
  - 修复 `.evidence-provenance-box` 在三栏网格卡片 `.evidence-triple-card` 中的跨列约束（补齐 `grid-column: 1 / -1` 与 `white-space: nowrap`），经 `1440×900` 实图目视核验横向排布完整无折行挤压。
- **九大学科图谱浏览与通用枢纽降权（`GraphView.vue` / `conceptComparison.ts` / `graphAlgorithms.ts`）**：
  - `GraphView.vue` 默认入口切换至真实图空间 3 核心实体 `黑盒测试`（严格同步 `route.query.entity` 以支持 SPA 路由切换），并提供覆盖 9 门新课程的快捷实体芯片栏（`黑盒测试`、`MySQL`、`SpringBoot`、`Vue`、`PyCharm`、`Shell`、`TCP/IP 体系结构`、`RAG`、`动态规划`）；
  - `graphAlgorithms.ts` 同步纳入 9 门学科 44 个 BEKO `EF-IDF` 实测通用枢纽实体的中间节点与扩搜降权规则；`conceptComparison.ts` 保留 `sa-ooa` 预设兼容同时增设 `黑盒测试 vs 白盒测试`、`TCP协议 vs UDP协议`、`Spring Boot vs SSM`、`栈 vs 队列` 等多学科对比预设；
  - 同步通配 `DashboardView.vue`、`LoginView.vue`、`TutorView.vue`、`TutorMessageList.vue`、`TutorComposer.vue`、`TutorAvatarStage.vue`、`WrongQuestionWorkbenchModal.vue`、`FeynmanTeachBackPanel.vue`、`StudentGuideView.vue`、`AdminView.vue`（默认绑定图空间 `3`）、`AdminCoursePanel.vue` 与 `ExperimentTaskAdminView.vue` 的多学科文案。
- **V24 终版静态与双视口基线**：`scan-vue-classes.mjs --check` 扫描 **90 个 Vue 文件 / 4,023 处模板类名用法 / 0 missing classes**；4 份全局 CSS 合计 **104,014 B**（`0 !important`、`0 #hex`、最小 `12px` 离散字号）；`npm run build` **3.38s**（**0 error / 0 chunk warning**）；Playwright 双视口（新增 `graph-evidence` 与 `tutor-history` 中文学科胶囊渲染断言）**216/216 场景 passed**（0 横向溢出）。

## AgentScope Java 2.0.5 智能体助教与管理端观测台界面规范（M1–M4）

1. **AI 学习助教流式轨迹与苏格拉底开关（`TutorAgentTracePanel.vue` + `TutorComposer.vue`）**：
   - 在 `/tutor` 自由答疑输入区旁增设语义明确的 **「苏格拉底引导」** 切换开关，仅控制启发式渐进提问策略，严禁将 `DIRECT`/`TRIPLES`/`RANKED` 实验模式选择器引回日常助教界面；
   - 新增默认折叠的 `TutorAgentTracePanel.vue`（展示总控助教、学情诊断专员、图谱核查专员委派与只读工具耗时状态徽章），与 `[k]` 证据气泡、Mermaid 图表、数字人语音口型同步及 0-三元组教师转交提示和谐共存，严格屏蔽任何后台约束词。
2. **多轮费曼“以教促学”收敛时间线（`FeynmanTeachBackPanel.vue`）**：
   - 展示当前对照轮次徽章（`第 N 轮对照`）、累计已覆盖要点 vs 剩余遗漏图谱关联进度条、可折叠“历史轮次演进记录”时间线及“重新开始本概念自检”重置操作；
   - 接入 `session:changed` 跨账号清理链路与知识点切换重置钩子，防止同浏览器切换账号残留上一用户的会话标识或历史轮次。
3. **内联 HITL 写提案审批卡片（`TutorHitlProposalCard.vue`）**：
   - 遵循单层学术卡片契约（复用全局 CSS 变量、`tabular-nums`、浅色/暗黑双主题一致、0 紫蓝渐变、0 白卡套白卡、0 `!important`）；
   - 清晰展示行动类型徽章、目标知识点/计划详情、折叠式白名单安全字段微调表单、剩余有效期提示及防双击提交锁定的 **「确认执行」** / **「拒绝」** 按钮；执行成功展示直达对应页面（`/notes`、`/flashcards`、`/study-plan`、`/review`）的快捷跳转，登出/切号即时清空本地提案状态。
4. **管理端原生「智能体观测台」（`AdminAgentObservabilityView.vue`）**：
   - 作为第 4 标签页（`?tab=agent-observability`）融入既有管理端 **3 大顶层工作台** 之一「实验与评价中心」（`AdminExperimentCenterView.vue` + `navigation.ts`），不破坏既有管理员导航结构；
   - 展示运行引擎/Redis 会话/Studio 接入态胶囊、汇总核心指标卡片（总调用量、工具成功率、P95 耗时、HITL 审批通过率）、SubAgent 委派与工具统计表、HITL 终态分布条及支持 `traceId` 一键复制的脱敏最近追踪列表。
5. **M4 终版前端静态与双视口基线**：`scan-vue-classes.mjs --check` 扫描 **93 个 Vue 文件 / 4,165 处模板类名用法 / 429 个全局类 / 0 missing classes**；4 份全局 CSS 合计 **104,014 B**（`0 !important`、`0 #hex`）；`npm run build` **0 error / 0 chunk warning**；Playwright 双视口（`1440×900` & `1280×800`）**224/224 场景 passed**（0 横向溢出）。

## 会话工作区抽屉、并行轨迹与 PPT 智能建课审校台界面规范（2026-12-15）

1. **会话级学习产物工作区抽屉（`TutorWorkspaceDrawer.vue`）**：
   - 无侵入接入 `TutorView.vue` 右侧互斥抽屉槽位（与引文证据详情抽屉互斥共用右侧栏位，维持 `.app-shell:has(.tutor-page)` `100dvh` 内部滚动，无双滚动条、无白卡套白卡、无紫蓝渐变）；
   - 顶部支持按文件列表切换产物，主预览区复用 `MarkdownContent.vue` 与懒加载 `MermaidDiagram.vue` 安全渲染 `.md`/`.mmd`/`.csv`/`.txt`（严禁裸用 `v-html`），并支持切换“修订对比（Diff）”标签查看按版本记录的增删行级 Unified Diff；
   - 操作区提供一键 UTF-8 安全下载、轻量选择课程与知识点后「一键转存到我的笔记」（防双击禁用态与失败保留错误反馈），同时接入 `session:changed` 登出/切换账号清理链路，杜绝跨账号本地工作区状态残留。
2. **并行 Fanout 执行轨迹呈现（`TutorAgentTracePanel.vue`）**：
   - 保持默认折叠状态，当复合学情+图谱请求触发 `AgentFanoutExecutor` 并行调度 `LearnerContextAnalyst` 与 `GraphEvidenceCoach` 时，在轨迹步骤列表中清晰呈现并行分支标签与毫秒级墙钟耗时，严格遵循零后台系统提示词泄露约束。
3. **管理端「PPT 智能建课」可视化审校台（`AdminPptPipelineView.vue`）**：
   - 作为第 7 标签页（`?tab=ppt-pipeline`）挂载进「内容与题库中心」（`AdminContentCenterView.vue` + `navigation.ts`），**保持管理员 3 大顶层工作台导航结构不变**，兼容浅色/暗黑双主题与 `1440×900` / `1280×800` 零横向溢出；
   - **四段式闭环体验**：① 上传配置区（`.pptx` / `<=15MB` 拖拽前置校验、`CREATE_NEW` vs `ATTACH_EXISTING` 模式、显式 `Space 3` 目标锁提示）；② 异步分步进度与任务队列（复用 `RealProgressBar.vue` 与受 `AbortController` 控制的 Bearer `fetch` SSE 流式订阅，断流自动退避轮询）；③ HITL 审校编辑器（分栏在线编辑课程/章节/知识点大纲、行内增删改与全选/勾选 `iter2` 抽取三元组、筛选与删减标注为 `DRAFT` 的自测题库草案，并接入 `useUnsavedChanges` + `ConfirmDialog` 未保存防丢离开确认及提交防重入锁）；④ 结果与诚实降级卡片（`COMPLETED` 展示入库明细与快捷入口；图谱离线触发 `DEGRADED_EXPORT_PENDING` 时清晰提示课程结构已创建并提供一键 JSON / UTF-8 BOM CSV 待补录三元组导出）。
4. **终版前端静态与双视口基线**：`scan-vue-classes.mjs --check` 扫描 **95 个 Vue 文件 / 4,400 处模板类名用法 / 429 个全局类 / 0 missing classes**；4 份全局 CSS（`styles-design-system.css` 58,044 B、`styles.css` 29,094 B、`styles-learning.css` 12,246 B、`styles-graph.css` 4,630 B）合计 **104,014 B**，全仓 **0 `!important`**；`npm run build` **0 error / 0 chunk warning**；Playwright 双视口（`1440×900` & `1280×800`）**228/228 场景 passed**（新增 `tutor-workspace` 与 `admin-ppt-pipeline` 场景，0 横向溢出，抽检双视口截图后彻底清空 `.ui-visual-review`）。

## 意图识别、多步规划与本机学习目录直连协作界面规范（2026-12-17）

1. **`/` 斜杠技能指令菜单与本地引用胶囊（`TutorComposer.vue`）**：
   - 输入首字符为 `/` 时于胶囊顶部弹出标准 `role="listbox"` 技能选择列表（`/doc` `/diff` `/diag` `/plan` `/action` `/socratic`），支持 `↑`/`↓` 高亮、`Enter` 应用与 `Esc` 关闭（严谨兼容 IME 中文输入法），选中后转化为可点击移除的 `已选指令` 圆角胶囊并交由用户补充上下文发送；同时在输入区上方按单行胶囊呈现已引用本机文件及 `节选` 标记，支持空正文直接提交，严禁引入任何 `DIRECT`/`TRIPLES`/`RANKED` 选项。
2. **意图路由徽标、切换意图重跑与多步规划进度条（`TutorAgentTracePanel.vue` + `TutorExecutionPlanCard.vue`）**：
   - 折叠轨迹栏新增意图分类徽标、路由来源标记（`'/' 指令`/`规则路由`/`轻量模型`/`兜底`）及 `已裁剪 N/M 工具` 提示，展开详情支持点击「切换意图重跑」按指定意图复用问题重跑；
   - 新增共享进度组件 `TutorExecutionPlanCard.vue`，实时流式阶段自动展开展示 `PENDING`/`RUNNING`/`COMPLETED`/`SKIPPED`/`FAILED` 各步目标与毫秒耗时，历史加载自动保持默认折叠，严格遵守设计系统离散字号与无紫蓝渐变规范。
3. **本机学习目录挂载与 HITL Unified Diff 确认直写（`TutorWorkspaceDrawer.vue` + `TutorView.vue`）**：
   - 直接融入既有唯一右侧抽屉 `TutorWorkspaceDrawer.vue` 顶部操作带（不新增第二个右侧抽屉；桌面端展开抽屉时 `.tutor-main-pane` 同步动态预留右侧宽距且上移 `TutorAvatarStage` 避让输入框，彻底防止遮挡发送按钮）；
   - 通过纯前端 `useLocalDirectoryWorkspace`（基于 `markRaw`/`shallowRef` 规避代理宿主句柄调用异常）支持绑定顶层目录（过滤 `.env`、`..`、越权后缀与 `>256 KB` 文件）、`引用到提问`（`14,500` 字保护）、以及「对比并写入本机」后内联展示 `本机原版 -> AI 工作区建议版` LCS Unified Diff（`localDiff.ts`）与防重入锁「确认写入本机」闭环；不支持 `showDirectoryPicker` 的浏览器静默提示并回退标准工作区下载，`session:changed` 事件即时清零内存目录句柄。
4. **管理端原生观测台意图与规划扩展（`AdminAgentObservabilityView.vue`）**：
   - 在 KPI 与工具明细之间增设「混合意图路由与多步规划分布」面板，展示路由调用数、累计/平均裁剪无关工具数、多步规划触发占比与 6 类意图横向分布柱条，并在近期脱敏追踪行增补意图来源/裁剪数量/规划终态标签（完全向后兼容空数组或旧版汇总结构）。
5. **最新全仓静态与双视口基线**：`scan-vue-classes.mjs --check` 扫描 **96 个 Vue 文件 / 4,562 处类名用法 / 429 个全局类 / 0 missing classes**；4 份全局 CSS 共 **104,014 B**，全仓 **0 `!important`**、**0 `.vue <style>` `#hex`**；`npm run build` **0 error / 0 chunk warning**；Playwright 双视口（`1440×900` & `1280×800`）**230/230 场景 passed**（0 横向溢出，抽检截图确认后彻底删除 `.ui-visual-review`）。

## AgentScope 运行时状态机、中途干预与四域舱壁观测界面规范（2026-12-18）

1. **运行中 Steer 中途控制条（`TutorComposer.vue` + `TutorView.vue`）**：
   - 当存在活跃 `runId` 且处于流式执行态时，在输入胶囊顶部渲染轻量单行 `.tutor-steer-bar`，展示当前状态点（`推理决策` / `工具执行` 等）与步数，提供补充指令输入框及 **「补充约束（`APPEND`）」**、**「改道重规划（`REDIRECT`）」**、**「暂停并存快照（`ABORT`）」** 三项按钮（禁用重入，收到 `run_steered` 回执后即时回显）；同步将 `TutorAvatarStage` `bottomObstructionPx` 提升至 `156`，严防在 `1440×900` / `1280×800` 下遮挡控制条。
   - 明确展示 `429 Retry-After` 舱壁/单用户并发限流倒计时提示与 `409 Conflict` 并发续跑锁冲突提示；`session:changed` 切换账号或新建/切换会话时即时中止控制器并清空 `activeRunId` 与快照缓存。
2. **状态机流转条、三类停止徽章与步级快照时间线（`TutorAgentTracePanel.vue` + `TutorAnswerCard.vue`）**：
   - 轨迹面板摘要胶囊新增 **停止条件状态徽章**（`正常收敛` / `安全预算停机` / `人工干预暂停` / `异常中断`）与 **快照计数徽章**（`快照 N`）；面板展开区新增紧凑 `状态机流转` 条（含已存快照圆点标记）、`read_offloaded_context` 外存回读步标签及 **按需懒加载的步级执行快照时间线**（支持按单步点击「从此步续跑」）。
   - `TutorAnswerCard.vue` 在 `!error && resumable && runId` 时于回答末尾展示 **单层学术胶囊 `.tutor-resume-bar`**（严守 0 紫蓝渐变、0 白卡套白卡、0 `!important`），支持可选追加说明与防双击「从第 K 步继续执行」按钮；且 `!data.resumable` 守卫防止人工暂停或预算停机轮次误触发 V19 0-三元组教师转交。
3. **管理端原生「运行时调度、容错与续跑监控」面板（`AdminAgentObservabilityView.vue`）**：
   - 在混合意图分布面板与工具明细之间向后兼容增设 `agent-obs-resilience-panel`，以四列响应网格展示 `TUTOR_QA`、`FANOUT_SUBAGENT`、`PPT_PIPELINE`、`COMPARE_EXPERIMENT` 四域虚拟线程舱壁活跃数/上限/排队/通过/限流与 P95 排队耗时，下方展示三类停止条件聚合标签、工具预校验/三分法重试/防循环熔断/冷外存卸载与 Steer/续跑统计芯片，并在近期脱敏追踪行展示 `runId` 与停止原因。
4. **终版全仓静态与双视口基线**：`scan-vue-classes.mjs --check` 扫描 **96 个 Vue 文件 / 4,636 处类名用法 / 429 个全局类 / 0 missing classes**；4 份全局 CSS（`styles-design-system.css` 58,044 B、`styles.css` 29,094 B、`styles-learning.css` 12,246 B、`styles-graph.css` 4,630 B）合计 **104,014 B**，全仓 **0 `!important`**、**0 `.vue <style>` `#hex`**；`npm run build` **0 error / 0 chunk warning**；Playwright 双视口（`1440×900` & `1280×800`）**232/232 场景 passed**（新增 `tutor-runtime-steer-resume` 及管理端四域舱壁面板检验，0 横向溢出，抽检双视口截图后彻底清空 `.ui-visual-review`）。

## 四篇顶刊文献融合界面规范与视觉基线（2026-12-19）

1. **自主权分层、章节掌握度对比与 SRL 计划闭环（`RecommendationsView.vue`、`CognitivePathwayPanel.vue`、`StudyPlanView.vue`）**：
   - 推荐卡片与列表行采用语义令牌渲染红/黄/绿三色 `rec-autonomy-badge`，主 CTA 保持唯一 `.button-dark`，新增「加入今日计划」统一使用 `.button-outline` 并提供 `去执行 → /study-plan` 直达链接；
   - `CognitivePathwayPanel.vue` 新增 `各章节掌握度横向对比` 条形图与中性底色 `pathway-pruned-savings` 裁剪减负提示；`StudyPlanView.vue` 展示 `助教建议 · ` / `推荐采纳` 徽章及高完成率阶段反思横幅。
2. **自适应元认知脚手架、L3 自检门禁与课后微反思（`TutorStepHintCard.vue`、`TutorAnswerCard.vue`、`TutorMessageList.vue`、`TutorView.vue`）**：
   - 流式与终态回答展示 `.tutor-scaffold-badge` 与防直接给答案引导提示胶囊 `.tutor-scaffold-guard-pill`；
   - `TutorStepHintCard.vue` 新增 `requireSelfCheckGate`（默认 `false` 保历史兼容），仅在苏格拉底或活跃 AMS 阶段启用 L3 最小帮助确认门禁；
   - 回答末尾按条件展示默认折叠的 `pms-micro-reflection-card`（调用费曼评估并尽力沉淀主观诊断记录）。
3. **文献四臂消融可视化、三维主观认知负荷与观测台脚手架面板（`ExperimentsView.vue`、`ExperimentComparisonCharts.vue`、`ExperimentResultGrid.vue`、`ExperimentTaskAdminView.vue`、`EvaluationView.vue`、`EvaluationAdminView.vue`、`AdminAgentObservabilityView.vue`）**：
   - 实验页支持切换 `KG_LITERATURE`（自动重载 `2026.2` 套件并呈现 `factCountTier` 标签），柱状图在文献模式下扩展至 5 系列（追加 `eKM`、`实体保序`），结果网格保留全部 4 条 `compliance-guard` 安全判断；`ExperimentTaskAdminView.vue` 针对非 `METHODS` 自动取消并禁用附加消融；
   - `EvaluationView.vue` 使用 `<button type="button" role="radio">` 实现 `ICL`/`ECL`/`GCL`（1–7，可选），避免干扰既有 Paas `<input type="radio">` 交互；`EvaluationAdminView.vue` 将表格 `min-width` 保持 `680px`、单元格 `padding: 10px 8px`、表头允许换行，确保 12 列（新增 `ICL/ECL/GCL` 均值）在 `1280×800` 下零横向溢出；
   - `AdminAgentObservabilityView.vue` 新增 `agent-obs-scaffolding-panel`（兼容无 `scaffolding` 字段的旧快照），沿用单层 `.obs-panel` 与芯片网格视觉节奏。
4. **终版全仓静态与双视口基线**：`scan-vue-classes.mjs --check` 扫描 **96 个 Vue 文件 / 4,774 处类名用法 / 429 个全局类 / 0 missing classes**；4 份全局 CSS 共 **104,014 B**，全仓 **0 `!important`**、**0 `.vue <style>` `#hex`**；`npm run build` **0 error / 0 chunk warning**；Playwright 双视口（`1440×900` & `1280×800`）**238/238 场景 passed**（0 横向溢出，抽检 `tutor-ams-pms`、`recommendations-autonomy-srl`、`admin-literature-ablation`、`admin-agent-observability`、`evaluation-table` 与 `tutor-intent-plan-localfs` 后彻底清空 `.ui-visual-review`）。

## 文献创新逻辑闭合界面规范与视觉基线（`KG-FVA` + `LAS-SRL` + `IE-STAT`，2026-12-24）

1. **符号证据忠实度卡片与一键修订（`TutorAnswerCard.vue`、`TutorView.vue`、`TutorMessageList.vue`）**：
   - 接入 `faithfulness_audited` SSE 事件与终态 `faithfulnessAudit` 字段，在流式完成后零闪烁渲染单层折叠式 **「符号证据忠实度（规则代理）」** 卡片（展示支持度、净忠实度、三元组覆盖率及风险徽章，零白卡套白卡、零紫蓝渐变）；
   - 展开后按声明列出 `SUPPORTED` / `PARTIAL` / `UNSUPPORTED` / `CONTRADICTED` 状态及问题标签（方向反转、否定冲突、限定词遗漏、数字无据、引用错位），仅在存在 `UNSUPPORTED` 或 `CONTRADICTED` 声明且非 V19 零证据/豁免轮次时显示克制的 **「按图谱证据修订」** 一键重跑入口。
2. **学情感知策略徽章与依据（`TutorAgentTracePanel.vue`）**：
   - 在轨迹面板内展示已生效的双通道自适应模式（`分段降载` / `错因辨析` / `熟练快退`）及脱敏学情依据徽章（无隐私字段泄露、不向日常 `/tutor` 引入 `DIRECT`/`TRIPLES`/`RANKED` 选择器）。
3. **无参考忠实度实验呈现（`ExperimentResultGrid.vue`、`ExperimentComparisonCharts.vue`）**：
   - 实验结果卡片新增 `符号证据忠实度（规则代理）`、`净忠实度`、`三元组覆盖` 与 `矛盾率` 指标行，柱状对比图同步纳入无参考指标序列；`DIRECT` 等零三元组对照模式指标为 `null` 时严格显示 **`—`** 并留空对应柱条（绝不误渲染为 `0%`）。
4. **忠实度汇总与 `P → M → A → F` 热力矩阵（`AdminAgentObservabilityView.vue`）**：
   - 向后兼容旧版 Redis 快照，新增 **「符号忠实度（规则代理）核验与元认知跃迁分析」** 面板：展示核验轮次、风险分布、卡壳恢复率（`stallRecoveryRate`）、学情信号自适应轮次计数，以及基于语义 CSS 变量透明度阶梯着色的 **`P → M → A → F` 4×4 元认知行为跃迁热力矩阵**（兼容浅色/暗黑双主题，0 `.vue <style>` `#hex` 违规，独立标注 `aria-label="元认知阶段跃迁热力矩阵"` 滚动容器）。
5. **Paas 相对教学效率 `E` 与双条件非参数检验面板（`EvaluationAdminView.vue`）**：
   - **严禁加宽既有 12 列主评估表格**；在主表下方独立新增单层卡片区，展示池化 Paas 相对教学效率 `E`、关联负荷占比 `R_GCL`、`A→B` vs `B→A` 顺序平衡审计表，以及调用 `GET /api/admin/evaluations/compare` 的双条件非参数统计检验面板（Mann-Whitney `U`/并列秩修正、Cliff's `δ`、Hedges' `g`、配对 Wilcoxon）；小样本诚实展示 **`INSUFFICIENT_SAMPLE`** 徽章与中性非因果声明（“不构成普遍因果结论”）。
6. **终版全仓静态与双视口基线**：`scan-vue-classes.mjs --check` 扫描 **96 个 Vue 文件 / 4,850 处类名用法 / 429 个全局类 / 0 missing classes**；4 份全局 CSS（`styles-design-system.css` 58,044 B、`styles.css` 29,094 B、`styles-learning.css` 12,246 B、`styles-graph.css` 4,630 B）合计 **104,014 B**，全仓 **0 `!important`**、**0 `.vue <style>` `#hex`**；`npm run build` **0 error / 0 chunk warning**（`3.28s`）；Playwright 双视口（`1440×900` & `1280×800`）**238/238 场景 passed**（0 failures / 0 横向溢出，抽检 `tutor-ams-pms`、`admin-literature-ablation`、`admin-evaluation-iestat` 与 `admin-agent-observability` 截图后彻底清空 `.ui-visual-review`）。

## 证据自适应追问—解释对话策略与三臂对照界面规范（`EAPD`，2026-12-24）

1. **混合主动导学控制条（`TutorAnswerCard.vue` / `TutorMessageList.vue` / `TutorView.vue`）**：
   - 在回答卡片内单层挂载 `.tutor-mixed-initiative-bar`（严格复用全局语义令牌 `var(--surface-soft)`、`var(--surface-tint)`、`var(--accent-soft)` 与 `12px`/`13px` 离散字号，零白卡套白卡、零紫蓝渐变、零 `#hex`、零 `!important`）；
   - 当处于活跃追问或二选一辨析态（`TARGETED_LINK_PROBE` / `CONTRASTIVE_CHOICE_HINT` 且 `canBailoutToExplain === true`）时，左侧展示教学动作标签、`targetLinkHint` 非剧透线索提示与 **`追问预算 1/2` 胶囊**（`probeTurnCount / maxProbeTurns`，向学生透明承诺最多追问 2 轮即讲透），中部提供可一键预填的语义快捷回应芯片（`quickReplyChips`），右侧提供 **「跳过追问，直接看完整解释」** 按钮（携带 `pedagogicalOverride: 'DIRECT_EXPLAIN'` 重发）；
   - 当学生自主补齐缺口边（`selfBridgedThisTurn === true`）时，渲染正反馈徽章 **「已自主补齐核心联系」**；当处于直接精讲或垫脚石分段讲解态（`DIRECT_EXPLAIN` / `FOUNDATION_EXPLAIN_THEN_CHECK`）时，提供可选轻量按钮 **「考考关键联系」**（`pedagogicalOverride: 'TARGETED_PROBE'`）；登出或 `session:changed` 切号时即时清空混合主动状态，保持右侧唯一抽屉与 `TutorAvatarStage` 避让零遮挡。
2. **轨迹面板教学动作与双指标芯片（`TutorAgentTracePanel.vue`）**：
   - 在折叠轨迹面板内紧凑展示当前轮次 `pedagogicalMoveLabel` 教学动作徽标及 `tabular-nums` 格式的 **`理解 U xx% · 负荷 L xx%`** 评估胶囊，不向日常 `/tutor` 引入任何实验模式选择器，不泄露任何后台系统约束。
3. **三臂教学对话策略对照实验视图（`ExperimentsView.vue` / `ExperimentTaskAdminView.vue` / `ExperimentResultGrid.vue` / `ExperimentComparisonCharts.vue`）**：
   - `ExperimentsView.vue` 新增第四实验类型 **「追问—解释自适应策略三臂对照（EAPD）」**（`PEDAGOGICAL_STRATEGY`），切换后自动加载 `2026.3` 六案例多状态套件并在案例列表中渲染学习者情境胶囊（`半懂漏边` / `连续卡壳` / `掌握确认`）；
   - `ExperimentResultGrid.vue` 在三臂（`全程直接解释` / `固定连续追问` / `理解证据自适应`）结果卡中按需渲染 `响应教学动作`、`策略适配度`、`联系聚焦度` 与 `预估交互轮次` 4 项 `data-testid` 指标行（保留既有全部合规守卫分支）；`ExperimentComparisonCharts.vue` 以 `STRATEGY_ALWAYS_DIRECT` 为基线对比呈现 `策略适配度 (%)` 与 `联系聚焦度 (%)` 双柱状序列及交互轮次胶囊；`ExperimentTaskAdminView.vue` 支持创建 `PEDAGOGICAL_STRATEGY` 受试任务并提供三臂 `conditionKey` 快捷预设芯片（自动禁用 `includeAblations`）。
4. **观测台五动作分布与收敛统计（`AdminAgentObservabilityView.vue`）**：
   - 在脚手架与跃迁面板底部向后兼容增设 `[data-testid="agent-obs-eapd-section"]`，基于 `scaffolding.pedagogicalMoves` 展示五类追问—解释动作横向分布条以及 `平均追问收敛轮次`（`avgTurnsToConvergence`）、`追问后自主补齐`（`selfBridgedLoops`）、`2 轮保护直解`（`budgetBailoutLoops`）、`主动跳过追问`（`userDirectSkipLoops`）4 项核心指标。
5. **终版全仓静态与双视口基线**：`scan-vue-classes.mjs --check` 扫描 **96 个 Vue 文件 / 4,880 处类名用法 / 429 个全局类 / 0 missing classes**；4 份全局 CSS（`styles-design-system.css` 58,044 B、`styles.css` 29,094 B、`styles-learning.css` 12,246 B、`styles-graph.css` 4,630 B）合计 **104,014 B**，全仓 **0 `!important`**、**0 `.vue <style>` `#hex`**；`npm run build` **0 error / 0 chunk warning**（`3.10s`）；Playwright 双视口（`1440×900` & `1280×800`）**242/242 场景 passed**（0 failures / 0 横向溢出，新增 `tutor-eapd-mixed-initiative` 与 `admin-pedagogical-strategy` 并核验 `agent-obs-eapd-section`，执行完毕后立即清理 `.ui-visual-review`）。


## 2026-12-27 响应式修复、轻量 PWA 与交互闭环更新

- **平板与手机响应式修复（`styles.css`）**：在 `@media (max-width: 900px)` 隐藏窄侧栏 `.nav-sublist` 并提前将顶栏 `使用文档`/`快速检索` 压缩为 `34px` 图标按钮（消除此前 `768px` 宽度左侧文字截断与顶栏 `771/768` 溢出）；在 `@media (max-width: 620px)` 收起冗余面包屑前缀并启用省略号防挤出。经 `light-1280`、`dark-768`、`light-390` × 24 条路由实测 **`72/72 ISSUES=0`**。
- **全站静态设计系统审计**：102 个 `.vue` 文件 **`5391` 处模板类名 / `0 missing classes`**，`<style>` 中 **`0 !important`**、**`0 #hex`**、**`0 transition: all`**、**`0 v-html`**。
- **新增交互面**：`/practice?mode=exam` 限时模拟考场与错题专测、`/flashcards` 正面三元组骨架提示、`/learning-report` 连学节奏条与自定义目标/考试倒计时、`/study-plan` 专注分钟数统计、`/tutor` 会话搜索与对话导出 Markdown、`/teaching-dashboard` 匿名周报导出、`/admin/experiments?tab=evaluation` 论文实证数据包（MD/JSON），以及无 Service Worker 的 `manifest.webmanifest` + `icon.svg` 安装入口。

## 2026-12-27 Swarm P0/P1 无障碍、对比度与减包基线（`feat/swarm-p0-p1-hardening`）

- **对比度与语义令牌修正（`P0-10`、`P1-12`）**：`AdminAgentObservabilityView.vue` 热力矩阵 `heatmapCellStyle` 混合上限由 `72%` 收敛至 `48%`，恢复浅/深双主题 WCAG AA 可读性（`6.49:1` / `6.17:1` 估算基线）；浅色 `--chart-4` 由 `#c98772` 加深至 `#b26752`（白底 `4.24:1`、`surface-soft` `3.94:1`，满足 WCAG 1.4.11 `>= 3.0:1`）；观测台工具指标拆分为「工具纯成功率」与「含待确认完成率」，剪贴板失败显式展示 `inline-notice` 错误提示。
- **无障碍、焦点管理与 `1280×800` 单行顶栏（`P1-11`、`P1-12`）**：`TutorWorkspaceDrawer.vue` 列表由嵌套删除按钮的 `tablist` 重构为合规 `role="list"` + `aria-current` + 方向键导航，补齐抽屉 `Tab`/`Shift+Tab` 焦点陷阱与关闭回焦、CSV 超 60 行截断提示与切文件清理转存状态；`TutorView.vue` 增加 `901–1360px` 紧凑单行顶栏规则（实测 `1280×800` 高度 `<= 52px`）；`ExperimentComparisonCharts.vue` 动态预留 `grid.top` 并动态生成 `aria-label`；`obs-hitl-bar` 动态拼入各状态占比。
- **打包减重与双视口基线**：`domain/chartExport.ts` 迁移至 `echarts/core` 按需注册（仅 `Bar`/`Line`/`Heatmap`/`Radar` + `CanvasRenderer`），**`charts` chunk 由 `1,117.02 kB` 降至 `638.49 kB`（gzip `214.04 kB`，`-42.8%`）**；全站 **102 Vue 文件 / 5,401 用法 / 0 missing classes**、**0 `!important`**、**0 error / 0 chunk warning**；Playwright 双视口 **`242/242` passed**（0 横向溢出，抽检 `tutor-header-1280x800`、`tutor-workspace-drawer-1280x800` 及观测台双主题截图后彻底删除 `.ui-visual-review`）。

## 2026-12-27 流式核校建议、Paas 象限散点图与观测台交叉筛选（`feat/swarm-p2-crag-and-paas-visual`）

- **`TutorAnswerCard.vue` 流式 `faithfulness_patch` 核校建议卡**：在既有「符号证据忠实度（规则代理）」折叠面板内增量渲染 `[data-testid="tutor-faithfulness-patch-card"]`（区分「模型核校建议」与「规则兜底建议」徽章、修订摘要、建议改写正文、已校正声明列表与 `[k]` 证据定位按钮），不改动已流式输出的正文，不产生闪烁。
- **`EvaluationAdminView.vue` Paas 二维象限散点图**：复用 `echarts/core`（按需追加 `ScatterChart`/`MarkLineComponent`/`MarkAreaComponent`）在 12 列主表下方渲染 `eval-paas-scatter-panel`（`Z_M` 横轴、`Z_P` 纵轴、`E=0` 斜率 1 虚线基准、`E>0` 高效率区、浅/深双主题响应式重绘与一键 2x DPI PNG 导出；有效坐标 `<2` 或 `SD==0` 时诚实渲染 `eval-paas-scatter-empty`）。
- **`AdminAgentObservabilityView.vue` 客户端多维交叉筛选与 CRAG 指标芯片**：6 类意图分布条、三类停止条件分类/细项及 `P→M→A→F` 4×4 跃迁热力矩阵单元格均支持点击/键盘交叉过滤「最近轨迹时间线」（附 `agent-obs-trace-filter-bar`、`agent-obs-clear-filter` 与自动切换视图页签），并新增 `agent-obs-crag-stats` 与 `agent-obs-patch-stats` 芯片；保持 3 大顶层工作台与 `1280×800` 零横向溢出。
- **包体积与静态/冒烟基线**：**`charts` chunk = `667.60 kB`（gzip `222.80 kB`）**，较瘦身前 `1,117.02 kB` 仍净降 **`-449.42 kB`（`-40.2%`）**，较仅 4 图表基线 `638.49 kB` 仅增 `+29.11 kB`；全站 **102 Vue 文件 / 5,433 用法 / 429 全局类 / 0 missing classes**、**0 `!important`**、**0 error / 0 chunk warning**；Playwright 双视口 **`242/242` passed**（0 横向溢出，真点击 `theme-toggle-btn` 核验深色散点图与交叉筛选后清理 `.ui-visual-review`）。

## 2026-12-27 JOL 脱辅微校准遮罩卡、费曼学伴挑错双模式与 PPT 跨图谱审计 UI（`feat/six-papers-four-innovations`）

- **`TutorJolCalibrationCard.vue` & `TutorAnswerCard.vue`（F1 学习判断脱辅微测）**：当本轮已完成实质解释且携带 `>= 2` 条可区分三元组时，单层展示 `25% / 50% / 75% / 100%` 把握度自评条；点选把握度后通过 `.tutor-answer-prose.is-jol-masked`（`@media (prefers-reduced-motion: no-preference)` 下 `blur(6px)`，减弱动态下透明度遮蔽）临时隐藏回答正文防止瞄答案，作答、点击「取消自测」、重跑或卸载时立即自动解除遮罩并渲染四象限校准徽章与补链标记。
- **`FeynmanTeachBackPanel.vue`（F2 自由主讲 vs 给学伴挑错双模式）**：顶部新增 `role="tablist"` 双胶囊切换（默认「自由主讲（考官挑漏）」100% 保留原有交互；切换「给学伴挑错（迷思纠偏）」后展示单层浅底学伴笔记卡、非剧透线索折叠条、`useDelayedLoading` 防快响应频闪进度条，核验后呈现「破绽已识破 / 关系已修复」双徽章、揭晓真实图谱三元组跳转按钮并自动同步 V20 认知诊断画像）。
- **`AdminPptPipelineView.vue` & `AdminAgentObservabilityView.vue`（F4 建课跨图谱环路/归并 & F1 校准监控）**：PPT 三元组审校表支持展示 `跨图谱先修环路` 等 4 类新规则徽章、语义警告色环路详情 `[data-testid="ppt-triple-conflict-detail"]` 以及一键替换主/宾语的规范实体归并胶囊 `[data-testid="ppt-canonical-apply-btn"]`；观测台「教学策略与忠实度」页签新增 `[data-testid="agent-obs-calibration-stats"]` 展示 JOL 校准次数、假懂预警率、ACE 与 Brier 指标。
- **最新静态与双视口基线**：全站 **103 Vue 文件 / 5,515 用法 / 429 全局类 / 0 missing classes**、`<style>` 中 **0 `#hex`** / **0 `!important`** / **0 `transition: all`** / **0 `v-html`**、`npm run build` **0 error / 0 chunk warning**（`charts` chunk 保持 `667.60 kB`）；Playwright 双视口 **`244/244` passed**（0 横向溢出，目视核验新增双视口截图后彻底清理 `.ui-visual-review`）。

## 2026-12-28 跨会话易混记忆浮层、54 例黄金回归导表、错题微检与微课拓扑 UI（`feat/four-closure-enhancements`）

- **`TutorEpisodicMemoryPopover.vue` & `TutorView.vue`（F1 学生隐私透明易混记忆浮层）**：在 `/tutor` 顶栏右侧集成轻量「易混记忆」计数胶囊（不增加新右侧抽屉、不打破 `1280×800` 单行 `<= 52px` 顶栏），展开单层浮层卡片展示待巩固 `N / 6` 项与累计自动毕业计数，支持一键填入「针对性辨析」问句（不自动发送）、单条移除、`一键全部遗忘`、`Escape` 关闭以及 `session:changed` 切号即时清空。
- **`AdminAgentObservabilityView.vue` & `domain/goldenEvalExport.ts`（F2 54 例离线黄金基准与论文三线表导出）**：在管理端观测台底部新增 `[data-testid="agent-obs-golden-eval-section"]` 单层学术卡片（保持管理端 3 大顶层工作台不变），支持一键运行 `54` 例确定性内核回归、复制可直接粘贴进毕业论文第 5 章的 LaTeX `booktabs` 三线表（自动转义 `_`/`%`/`&`）及下载 UTF-8 Markdown 报告。
- **`WrongQuestionWorkbenchModal.vue`（F3 错题 `KG-FVA` 核验徽章与无字母三元组微检）**：顶部按 `analysis.source` 渲染「`KG-FVA` 事实核验通过」或「已拦截矛盾陈述并回退图谱规则（`RULE_FAITHFULNESS_GUARD`）」语义徽章；当存在 `>= 2` 条关联三元组且处于验证步骤时，内嵌不含任何 `A./B./C./D.` 题库字母的概念关系微检条并自动同步跨会话易混记忆毕业进度。
- **`MicroLessonEvidenceTopology.vue` & `MicroLessonView.vue`（F4 证据微课内嵌局部 SVG 拓扑与课后 `JOL` 遮蔽校准）**：采用纯 Vue 原生 SVG + CSS 设计令牌绘制中心焦点实体与最多 6 条有向三元组边（零新增第三方图库体积、零 `#hex`），点击边或下方胶囊即双向高亮匹配的微课正文原句；微课底部复用 `TutorJolCalibrationCard.vue`，点选把握度后通过 `.micro-lesson-body.is-jol-masked` 模糊遮蔽上方正文完成脱辅检验，并在切换 `courseId`/`sectionId` 或组件卸载时自动解除遮罩。
- **终版静态与双视口基线**：全站 **105 Vue 文件 / 5,604 用法 / 0 missing classes**、`<style>` 中 **0 `#hex`** / **0 `!important`** / **0 `transition: all`** / **0 `v-html`**、`npm run build` **0 error / 0 chunk warning**（`2.98s`，`charts` chunk 保持 `667.60 kB`）；Playwright 双视口 **`246/246` passed**（`1440×900` & `1280×800` 0 横向溢出，目视抽检双视口截图后已彻底删除 `.ui-visual-review`）。

## 2026-12-29 五项文献创新交互界面规范（`feat/literature-five-innovations`）

- **`AdminUnresolvedQuestionsView.vue`（教师答疑三元组反哺 Space 3 审校面板）**：工单底部新增 `unresolved-extract-triples-btn` 与单层审校卡 `unresolved-kg-feedback-panel`，以语义令牌区分 `智能抽取` / `规则兜底`、`拓扑校验通过` / `拓扑阻断冲突`（自动禁用勾选并呈现成环路径）与「一键采纳规范实体」（`kg-adopt-subject-*`），确认写入后展示 `教师答疑#ID` 回执。
- **`FeynmanTeachBackPanel.vue`（AlgoBo 心智信念子图、Teaching Helper 与随堂小测）**：在 `tutee` 模式下新增 `tutee-belief-graph`（点亮进度条与 `已点亮` / `待纠偏迷思` / `待讲解盲区` 徽章，未讲边脱敏 `？`）、`tutee-teaching-helper`（教学法督导反馈、可一键填入启发芯片与苏格拉底延伸追问）与 `tutee-quiz-panel`（3 道辨析题、信念状态标记、第一人称心声与未全对闭环引导），切号/重置同步清理。
- **`LearningReportView.vue` & `TeachingDashboardView.vue`（SRL 一阶马尔可夫行为流转画像）**：阶段性报告页新增 `report-srl-process-panel`（模式徽章、6 阶段 `MC.P/LC.FR/AI.S/MC.M/MC.E/HC.EO` 占比条、高频转移流向及 `卸载往返边` 高亮与行动跳转按钮 `/tutor?activity=feynman`）；教学总览页新增匿名班级分布卡片 `teaching-srl-summary`（`analyzedLearners > 0` 时展示）。
- **`EvaluationAdminView.vue`（无侵入行为效率 × 三维主观负荷交叉校准面板）**：在 Paas 散点图下方新增 `eval-load-calibration-panel`（4 象限卡片、3 项 Spearman 秩相关芯片 `null → 样本不足` 及中性非因果边界说明，接口异常独立容错不阻塞主表）。
- **最新静态与双视口基线**：全站 **105 Vue 文件 / 5,796 处类名用法 / 0 missing classes**、**0 `!important`**、**0 `#hex`** / **0 `v-html`** / **0 `transition: all`**、`npm run build` **0 error / 0 chunk warning**（`2.67s`，`charts` chunk `667.60 kB`）；Playwright 双视口 **`246/246` passed**（`1440×900` & `1280×800` 0 横向溢出，目视验图确认后彻底清空 `.ui-visual-review`）。

## 2026-12-29 八项前沿论文创新独立组件界面规范（`feat/eight-literature-innovations`）

- 全部采用 **独立单层 `.vue` 组件 + 全局 CSS 语义令牌（`0 #hex`、`0 !important`、`0 v-html`、离散字号阶梯）** 轻量挂载，避免膨胀既有超大视图：`TeacherQaCopilotBar.vue`（`AdminUnresolvedQuestionsView`）、`QuestionBankVariantFactoryPanel.vue`（`QuestionBankView`）、`ObservabilitySimulacraPanel.vue`（`AdminAgentObservabilityView`）、`DialogueTrajectoryPanel.vue`（`LearningReportView`）、`ConceptMapBuilderPanel.vue`（`MasteryMapView` 第三视图 `builder`）、`GoalSkillGapPanel.vue`（`RecommendationsView`）、`CaseRubricPracticePanel.vue`（`PracticeView` 第三标签 `case-rubric`）、`TutorDebateSandboxPanel.vue`（`TutorView` 第四活动 `debate`，语义化 `<h1>` + `<p>` 页头，`1280×800` 顶栏单行清爽对齐）。
- **最新静态与双视口基线**：全站 **113 Vue 文件 / 6,008 处类名用法 / 0 missing classes**、**0 `!important`**、**0 `#hex`** / **0 `v-html`** / **0 `transition: all`**、`npm run build` **0 error / 0 chunk warning**（`charts` chunk `667.60 kB`）；Playwright 双视口全量冒烟 **`252/252` passed**（`0` 横向溢出 / `0 pageerror`），目视抽检 `concept-map-builder`、`case-rubric-panel` 与 `tutor-debate-sandbox` 后彻底清空 `.ui-visual-review`。

## 2026-12-29 第十一阶段：软件工程专业特色组件与性能优化 UI 规范（`feat/se-clinic-modeling-faded-opt`）

- 新增 5 个独立单层令牌化组件（`0 #hex`、`0 !important`、`0 v-html`、离散字号阶梯 ≥ `12px`，均已纳入 `compliance-guard.test.ts`）：`MermaidModelingDiagnosticPanel.vue`（挂 `TutorWorkspaceDrawer.vue` `.mmd` 工具栏）、`CodeReviewClinicPanel.vue`（挂 `PracticeView.vue` 第 4 标签 `code-clinic`）、`FadedWorkedExampleModal.vue`（复用 `SpringModal`，挂 `MasteryMapView.vue` 薄弱节点与 `WrongBookView.vue` 顶部）、`TeachingMisconceptionOverlayPanel.vue`（原生 SVG 匿名热力拓扑，挂 `TeachingDashboardView.vue` 并通过 `variantTopic` 预填联动 `QuestionBankView.vue`）、`TutorCounterfactualChip.vue`（挂 `TutorAnswerCard.vue` 底部折叠芯片）。
- **性能优化**：`GraphView.vue` 与 `MasteryMapView.vue` 将 `ThreeGraphCanvas.vue` 改为 `defineAsyncComponent` 异步按需懒加载（2D 首屏免下载 `graph-three` `565.99 kB`）；`MarkdownContent.vue` 增加按引用列表失效的有界引用对齐缓存；`ExperimentComparisonCharts.vue`、`LearningAnalyticsCharts.vue` 与 `TeachingDashboardCharts.vue` 统一接入 `useChartResizeObserver.ts` 响应侧栏折叠。
- **最新静态与双视口基线**：全站 **118 Vue 文件 / 6,149 处类名用法 / 0 missing classes**、**0 `!important`**、**0 `#hex`** / **0 `v-html`** / **0 `transition: all`**、`npm run build` **0 error / 0 chunk warning**（`charts` chunk `667.60 kB`、`graph-three` `565.99 kB` 异步拆离）；Playwright 双视口全量冒烟 **`256/256` passed**（`0` 横向溢出 / `0 pageerror`），目视抽检 `code-clinic-panel` 与 `teaching-misconception-overlay` 后彻底清空 `.ui-visual-review`。


## 2026-12-30 第十二阶段：V 模型综合实训工坊、交互修复与前端瘦身 UI 规范（`feat/stage12-hardening-closure-vmodel`）

- **新增 4 个独立单层令牌化组件**（均纳入 `compliance-guard.test.ts`，`0 #hex`、`0 !important`、`0 v-html`、离散字号阶梯 ≥ `12px`）：`BlackBoxTestLabPanel.vue`、`SrsAmbiguityClinicPanel.vue`、`KgParsonsPuzzlePanel.vue`（键盘友好上移/下移/排除池）、`SeLifecycleStudioPanel.vue`（以 `defineAsyncComponent` 挂载 `PracticeView.vue` 第 5 标签，支持 `?mode=se-studio|blackbox-test|srs-clinic|parsons`）。
- **体验修复与闭环整合**：修复 `FadedWorkedExampleModal.vue` 弹窗卡片壳/关闭/`role="dialog"`/序号守卫/`ContentSkeleton`、`TeacherQaCopilotBar.vue` 切单防串稿、`TeachingMisconceptionOverlayPanel.vue` 真实先修箭头与 `knowledgePointId` 绑定、`ConceptMapBuilderPanel.vue` SVG 节点两步直连、`TutorWorkspaceDrawer.vue` 空态 UML 模板直测、`TutorDebateSandboxPanel.vue` 恢复语义化 `<h1>` 并用 `<KeepAlive>` 缓存；升级 `DashboardView.vue` 四步学习闭环导览条并补全 `CommandPalette.vue` 师生快捷命令；`AdminAgentObservabilityView.vue` 新增「工程实训专题统计卡（`obs-pedagogy-labs-card`）」与 13 套 96 例回归文案。
- **前端减包与最新基线**：彻底移除 `element-plus` 运行时组件与 14 行 CSS 导入（`element-plus` chunk 归零，`styles-design-system.css` 令牌契约完好保留）；`GraphView`/`MasteryMapView` 改为 2D 按需动态 `import('@antv/g6')`；`MermaidDiagram` 异步加载并提升模块级单例；`AdminContentCenterView`/`AdminExperimentCenterView`/`TutorView` 重子面板异步拆包。全站 **122 Vue 文件 / 6,344 处类名用法 / 0 missing classes**、**0 `!important`**、`npm run build` **0 error / 0 chunk warning**（`2.97s`，`SeLifecycleStudioPanel` `24.78 kB`、`charts` `667.60 kB`）；Playwright 双视口全量冒烟 **`258/258 passed`**（0 横向溢出 / 0 `pageerror`，目视抽检后已清空 `.ui-visual-review`）。

## 2026-12-31 第十三阶段：每日双轨签到与学习徽章 UI 规范（`feat/v25-daily-checkin`，V25）

- **新增组件与全局状态**：`useCheckinState.ts` 单例管理当前月度汇总（响应 `session:changed` 清空重拉、`learning:changed` 防抖 1.5s 刷新金星态；`CourseView.vue` `persistCompleted` 补发 `learning:changed`）；`CheckinCalendarModal.vue`（月度翻页、一键基础签到、金星/已签/未签三态格、`role="dialog"`、`aria-modal="true"`、ARIA grid 行结构、`Escape` 关闭与焦点恢复、零补签入口）与 `CheckinBadgeGrid.vue`（6 枚里程碑徽章与进度条，弹窗与报告页复用）。
- **页面挂载与实验零干扰**：`App.vue` 顶栏右侧仅在 `isStudent && activePath !== '/experiment-run'` 时显示「签到」胶囊（未签带提示圆点，`<=900px` 折叠纯图标按钮；管理员与实验计时页严格隐藏，全站零自动弹窗/Toast）；`DashboardView.vue` 新增简洁的「每日签到 · 近 7 天打卡格」卡片（明确标「连续签到」，保留底部既有 `dash-streak-pill` 双指标并存）；`LearningReportView.vue` 在既有 `report-streak-strip` 下方挂载「月度签到日历与徽章墙」。
- **最新静态与构建基线**：全站 **`125` Vue 文件 / `6,585` 处类名用法 / `434` 全局类 / `0 missing classes`**、`!important` **`0` 命中**、新增 `.vue <style>` **`0 #hex` / `0 transition: all`**、`npm run build` **`0 error / 0 chunk warning`**（`3.50s`，`charts` `667.60 kB`、`graph-three` `565.99 kB`）。
