package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 基于 Simulated Interactive Debugging（ASE-NIER 2025, arXiv:2501.09694）的白盒交互式断点调试评估引擎。
 * <p>
 * 纯 JDK 21 确定性执行轨迹模拟器（零危险代码沙箱）：
 * 引导学生按「阅读缺陷现象 -> 设置断点观测变量快照 -> 定位故障行 -> 验证最小修复方案」四步完成科学调试。
 */
public final class InteractiveDebugLabEvaluator {
    private static final List<DebugCaseSpec> CASES = List.of(
            new DebugCaseSpec(
                    "DBG-01",
                    "二分查找差一越界（Off-by-One）",
                    "边界条件与循环不变量",
                    "当目标值位于数组末尾（target=9）时，查找函数错误返回 -1。",
                    List.of(
                            "int binarySearch(int[] arr, int target) {",
                            "  int low = 0, high = arr.length - 1;",
                            "  while (low < high) {",
                            "    int mid = low + (high - low) / 2;",
                            "    if (arr[mid] == target) return mid;",
                            "    if (arr[mid] < target) low = mid + 1;",
                            "    else high = mid - 1;",
                            "  }",
                            "  return -1;",
                            "}"
                    ),
                    "arr = [1, 3, 5, 7, 9], target = 9",
                    3,
                    List.of(
                            new BreakpointSnapshot(2, "low=0, high=4", "初始搜索区间完整覆盖 [0, 4]，包含 target=9。"),
                            new BreakpointSnapshot(3, "末轮: low=4, high=4 -> low < high 为 false", "区间仍剩最后一个元素 arr[4]=9，但循环条件提前终止！"),
                            new BreakpointSnapshot(4, "轮1 mid=2 (arr[2]=5); 轮2 mid=3 (arr[3]=7)", "前两轮二分方向正确，未进入第 3 轮检测 index=4。"),
                            new BreakpointSnapshot(9, "返回 -1", "因为第 3 行跳出循环，直接落入未找到分支。")
                    ),
                    List.of(
                            new FixOption("OPT-A", "将第 3 行改为 while (low <= high)", true, "闭区间 [low, high] 在 low == high 时仍包含 1 个待查元素。"),
                            new FixOption("OPT-B", "将第 6 行改为 low = mid", false, "可能导致 low=high-1 时死循环，且无法解决 low==high 漏查。"),
                            new FixOption("OPT-C", "将第 2 行改为 high = arr.length", false, "在访问 arr[mid] 时引入越界风险，未修正终止条件。")
                    ),
                    "软件测试", "边界值分析", "检查循环终止条件"
            ),
            new DebugCaseSpec(
                    "DBG-02",
                    "空指针防护顺序倒置（Null Dereference）",
                    "防御式编程与短路求值",
                    "用户未填写昵称（nickname == null）时接口抛出 NullPointerException。",
                    List.of(
                            "String normalizeName(String nickname) {",
                            "  String trimmed = nickname.trim();",
                            "  if (nickname == null || trimmed.isEmpty()) {",
                            "    return \"匿名用户\";",
                            "  }",
                            "  return trimmed;",
                            "}"
                    ),
                    "nickname = null",
                    2,
                    List.of(
                            new BreakpointSnapshot(2, "nickname=null -> 调用 nickname.trim() 抛出 NPE", "空值校验还未执行就先解引用了对象方法。"),
                            new BreakpointSnapshot(3, "未到达此行（已在第 2 行异常中断）", "由于上一行崩溃，这里的 null 判空成了死代码。"),
                            new BreakpointSnapshot(4, "未到达此行", "默认返回值没有机会触发。")
                    ),
                    List.of(
                            new FixOption("OPT-A", "先判空（if (nickname == null) return \"匿名用户\";），再调用 trim()", true, "前置卫语句确保解引用前对象非空。"),
                            new FixOption("OPT-B", "把第 3 行的 || 换成 &&", false, "仍会在第 2 行先触发 NPE，且语义错误。"),
                            new FixOption("OPT-C", "用 catch (Exception e) 吞掉异常返回空串", false, "掩盖真实缺陷并违反最小惊奇原则。")
                    ),
                    "代码评审", "空指针校验", "先判空再解引用"
            ),
            new DebugCaseSpec(
                    "DBG-03",
                    "缓存失效先删后更并发脏读（Stale Cache）",
                    "缓存一致性与事务提交",
                    "商品价格从 100 改为 120 后，偶发有请求永久读到旧价格 100。",
                    List.of(
                            "void updatePrice(long id, int newPrice) {",
                            "  redis.delete(\"price:\" + id);",
                            "  // 此处并发读请求 miss 并回填旧值 100",
                            "  db.updatePrice(id, newPrice);",
                            "  log.info(\"updated {}\", id);",
                            "}"
                    ),
                    "T1: updatePrice(1, 120); T2: concurrent getPrice(1)",
                    2,
                    List.of(
                            new BreakpointSnapshot(2, "Redis 已删除 price:1，但 DB 仍为 100", "窗口期内任何并发读都会查到 DB 旧值 100 并长期写回缓存。"),
                            new BreakpointSnapshot(4, "DB 更新为 120，但 Redis 已被 T2 写入旧值 100", "缓存与主存出现持久化不一致。"),
                            new BreakpointSnapshot(5, "日志显示更新成功，掩盖了脏缓存", "仅靠日志难以发现时序竞态。")
                    ),
                    List.of(
                            new FixOption("OPT-A", "先更新 DB 并等待事务提交（afterCommit），再删除缓存", true, "先提交真源再失效缓存（配合延迟双删或 TTL 兜底），消除长窗口脏值。"),
                            new FixOption("OPT-B", "把 redis.delete 改为无限 TTL", false, "会永久锁定旧价格，问题更严重。"),
                            new FixOption("OPT-C", "仅去掉第 5 行日志", false, "日志不影响并发读写竞态。")
                    ),
                    "缓存一致性", "事务提交后", "再失效缓存"
            ),
            new DebugCaseSpec(
                    "DBG-04",
                    "事务丢失更新（Lost Update）",
                    "数据库并发控制",
                    "两笔并发扣减 30 的订单同时执行后，余额从 100 错变为 70 而非 40。",
                    List.of(
                            "boolean deduct(long userId, int amount) {",
                            "  int balance = db.queryBalance(userId);",
                            "  if (balance < amount) return false;",
                            "  int next = balance - amount;",
                            "  db.setBalance(userId, next);",
                            "  return true;",
                            "}"
                    ),
                    "T1(amount=30) 与 T2(amount=30) 并发读取 balance=100",
                    5,
                    List.of(
                            new BreakpointSnapshot(2, "T1 读到 100；T2 同时读到 100", "普通 SELECT 无锁，双方拿到相同旧快照。"),
                            new BreakpointSnapshot(4, "T1 next=70；T2 next=70", "两边各自在内存中计算后准备覆盖写入。"),
                            new BreakpointSnapshot(5, "db.setBalance 无条件覆盖（缺少 WHERE balance >= amount）", "T2 直接覆盖 T1 的扣减结果，引发丢失更新。")
                    ),
                    List.of(
                            new FixOption("OPT-A", "使用原子条件更新 UPDATE ... SET balance=balance-? WHERE id=? AND balance>=?", true, "在数据库行锁内原子完成校验与扣减，彻底消除丢失更新。"),
                            new FixOption("OPT-B", "在 JVM 里把 amount 改成 double", false, "数据类型不能解决并发覆盖写。"),
                            new FixOption("OPT-C", "在第 3 行之后 Thread.sleep(100)", false, "会进一步拉大并发竞态窗口。")
                    ),
                    "数据库事务", "丢失更新", "使用原子条件更新"
            ),
            new DebugCaseSpec(
                    "DBG-05",
                    "权限判断逻辑反演（Inverted Condition）",
                    "访问控制与布尔代数",
                    "普通学生账号竟然能够访问管理员删除接口。",
                    List.of(
                            "boolean canDelete(String role, long userId, long ownerId) {",
                            "  if (!\"ADMIN\".equals(role) || userId != ownerId) {",
                            "    return true;",
                            "  }",
                            "  return false;",
                            "}"
                    ),
                    "role=\"STUDENT\", userId=2, ownerId=1",
                    2,
                    List.of(
                            new BreakpointSnapshot(2, "!\"ADMIN\".equals(\"STUDENT\") == true -> 整式短路为 true", "德摩根定律误用：非管理员反而满足放行条件，属严重越权漏洞。"),
                            new BreakpointSnapshot(3, "return true（越权放行）", "第 2 行判定反演直接放行了未授权请求。"),
                            new BreakpointSnapshot(5, "仅当 ADMIN 且是 owner 才被拒绝", "正好把合法管理员也拦截掉了。")
                    ),
                    List.of(
                            new FixOption("OPT-A", "改为 if (\"ADMIN\".equals(role) || userId == ownerId) return true;", true, "白名单放行：仅管理员或资源归属人允许删除，默认拒绝。"),
                            new FixOption("OPT-B", "把 || 改为 &&（保留取反）", false, "依然会导致普通非归属用户被错误放行。"),
                            new FixOption("OPT-C", "删掉 ownerId 校验直接 return true", false, "完全取消鉴权，造成更严重越权。")
                    ),
                    "权限控制", "默认拒绝", "白名单校验角色与归属"
            ),
            new DebugCaseSpec(
                    "DBG-06",
                    "递归缺少收敛基准（Missing Base Case）",
                    "递归设计与栈溢出防护",
                    "计算先修依赖深度时，遇到环路 A->B->A 引发 StackOverflowError。",
                    List.of(
                            "int depth(Node node) {",
                            "  if (node == null) return 0;",
                            "  int max = 0;",
                            "  for (Node next : node.prerequisites) {",
                            "    max = Math.max(max, 1 + depth(next));",
                            "  }",
                            "  return max;",
                            "}"
                    ),
                    "A -> B, B -> A (先修关系存在环路)",
                    5,
                    List.of(
                            new BreakpointSnapshot(2, "node=A（非空），继续向下递归", "仅防了 null，未检测已访问集合 visited。"),
                            new BreakpointSnapshot(4, "调用栈: depth(A) -> depth(B) -> depth(A) ...", "环路节点重复入栈无法收敛。"),
                            new BreakpointSnapshot(5, "无 visited/深度上限保护，最终触发 StackOverflowError", "递归调用缺少环路剪枝。")
                    ),
                    List.of(
                            new FixOption("OPT-A", "维护当前路径 visited 集合，检测到回边立即返回/报错", true, "显式环路检测保证 DFS 递归在任意有向图中必然终止。"),
                            new FixOption("OPT-B", "把 max 初值从 0 改为 -1", false, "不影响递归调用次数，依然栈溢出。"),
                            new FixOption("OPT-C", "删除 node == null 检查", false, "会提前触发 NullPointerException。")
                    ),
                    "知识图谱先修", "环路检测", "需要维护visited集合"
            )
    );

    private static final Map<String, DebugCaseSpec> CASE_MAP = new LinkedHashMap<>();

    static {
        for (DebugCaseSpec c : CASES) {
            CASE_MAP.put(c.caseId(), c);
        }
    }

    private InteractiveDebugLabEvaluator() {
    }

    public static List<DebugCaseSummary> listCases() {
        List<DebugCaseSummary> list = new ArrayList<>(CASES.size());
        for (DebugCaseSpec c : CASES) {
            list.add(new DebugCaseSummary(
                    c.caseId(),
                    c.title(),
                    c.category(),
                    c.symptom(),
                    c.sampleInput(),
                    c.codeLines(),
                    c.fixOptions().stream().map(o -> new FixOptionView(o.optionId(), o.label())).toList()
            ));
        }
        return List.copyOf(list);
    }

    public static BreakpointInspectResult inspectBreakpoints(String caseId, List<Integer> lines) {
        DebugCaseSpec spec = requireCase(caseId);
        Set<Integer> requested = new LinkedHashSet<>();
        if (lines != null) {
            for (Integer line : lines) {
                if (line != null && line >= 1 && line <= spec.codeLines().size()) {
                    requested.add(line);
                }
                if (requested.size() >= 4) break;
            }
        }
        List<BreakpointObservation> observations = new ArrayList<>();
        boolean hitFaultLine = false;
        for (Integer line : requested) {
            if (line == spec.faultLine()) {
                hitFaultLine = true;
            }
            BreakpointSnapshot matched = spec.snapshots().stream()
                    .filter(s -> s.line() == line)
                    .findFirst()
                    .orElse(null);
            if (matched != null) {
                observations.add(new BreakpointObservation(line, matched.variables(), matched.hint(), line == spec.faultLine()));
            } else {
                observations.add(new BreakpointObservation(line, "该行变量未触发关键状态偏离", "尝试在条件判断、方法调用或写入边界处下断点。", false));
            }
        }
        String guidance = hitFaultLine
                ? "已命中关键故障窗口！请结合变量快照选择最小修复方案。"
                : "尚未命中核心故障行，可优先检查空值/边界/并发读写所在行。";
        return new BreakpointInspectResult(spec.caseId(), observations, hitFaultLine, guidance);
    }

    public static DebugVerifyResult verify(String caseId, int suspectedLine, String fixOptionId, List<Integer> inspectedLines) {
        DebugCaseSpec spec = requireCase(caseId);
        boolean lineExact = suspectedLine == spec.faultLine();
        boolean lineClose = Math.abs(suspectedLine - spec.faultLine()) == 1;
        FixOption chosen = spec.fixOptions().stream()
                .filter(o -> o.optionId().equalsIgnoreCase(fixOptionId == null ? "" : fixOptionId.trim()))
                .findFirst()
                .orElse(null);
        boolean fixCorrect = chosen != null && chosen.correct();
        boolean inspectedFault = inspectedLines != null && inspectedLines.contains(spec.faultLine());

        int score = 0;
        if (lineExact) score += 45;
        else if (lineClose) score += 25;
        if (fixCorrect) score += 45;
        if (inspectedFault) score += 10;

        boolean passed = lineExact && fixCorrect;
        String feedback = passed
                ? "定位精准且修复方案正确！" + chosen.explanation()
                : (!lineExact ? "故障行定位偏差（建议关注第 " + spec.faultLine() + " 行附近）。" : "故障行正确。")
                + (chosen == null ? " 请选择一个修复方案。" : " " + chosen.explanation());

        return new DebugVerifyResult(
                spec.caseId(),
                passed,
                score,
                lineExact,
                fixCorrect,
                spec.faultLine(),
                feedback,
                spec.kgSubject(),
                spec.kgPredicate(),
                spec.kgObject()
        );
    }

    private static DebugCaseSpec requireCase(String caseId) {
        String key = caseId == null ? "" : caseId.trim().toUpperCase(java.util.Locale.ROOT);
        DebugCaseSpec spec = CASE_MAP.get(key);
        if (spec == null) {
            throw new IllegalArgumentException("未知的调试病例编号: " + caseId);
        }
        return spec;
    }

    private record BreakpointSnapshot(int line, String variables, String hint) { }
    private record FixOption(String optionId, String label, boolean correct, String explanation) { }
    private record DebugCaseSpec(
            String caseId, String title, String category, String symptom,
            List<String> codeLines, String sampleInput, int faultLine,
            List<BreakpointSnapshot> snapshots, List<FixOption> fixOptions,
            String kgSubject, String kgPredicate, String kgObject
    ) { }

    public record FixOptionView(String optionId, String label) { }
    public record DebugCaseSummary(
            String caseId, String title, String category, String symptom,
            String sampleInput, List<String> codeLines, List<FixOptionView> fixOptions
    ) { }
    public record BreakpointObservation(int line, String variables, String hint, boolean keyWindow) { }
    public record BreakpointInspectResult(String caseId, List<BreakpointObservation> observations, boolean hitFaultWindow, String guidance) { }
    public record DebugVerifyResult(
            String caseId, boolean passed, int score, boolean lineExact, boolean fixCorrect,
            int faultLine, String feedback, String kgSubject, String kgPredicate, String kgObject
    ) { }
}
