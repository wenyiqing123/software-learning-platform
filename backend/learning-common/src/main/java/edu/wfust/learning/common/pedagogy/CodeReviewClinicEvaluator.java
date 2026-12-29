package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 纯 JDK 21 静态代码坏味道与设计原则走查诊所（Counterfactual Code Clinic，支撑 F-New-2）：
 * 全程纯文本静态核验，绝不执行任何用户代码；列表接口绝不提前泄露缺陷行与反事实重构 Diff。
 */
public final class CodeReviewClinicEvaluator {

    public record CodeLine(int lineNo, String text) { }

    public record ClinicCasePublicView(
            String caseId,
            String title,
            String language,
            String difficulty,
            String scenario,
            List<CodeLine> lines,
            List<String> principleOptions
    ) { }

    public record ClinicEvaluationResult(
            String caseId,
            int score,
            boolean principleMatched,
            String expectedPrinciple,
            List<Integer> matchedLines,
            List<Integer> missedLines,
            double lineF1,
            List<String> matchedKeywords,
            List<String> missedKeywords,
            String diagnosisSummary,
            String beforeSnippet,
            String afterSnippet,
            String counterfactualExplanation,
            List<String> relatedConcepts
    ) { }

    private record InternalClinicCase(
            String caseId,
            String title,
            String language,
            String difficulty,
            String scenario,
            List<CodeLine> lines,
            String expectedPrinciple,
            Set<Integer> defectLines,
            List<String> refactorKeywords,
            String beforeSnippet,
            String afterSnippet,
            String counterfactualExplanation,
            List<String> relatedConcepts
    ) { }

    private static final List<String> ALL_PRINCIPLES = List.of(
            "单一职责原则 (SRP)",
            "开闭原则 (OCP)",
            "依赖倒置原则 (DIP)",
            "安全编码 / 防 SQL 注入",
            "事务代理边界规范",
            "防御性编程与边界检查"
    );

    private static final Map<String, InternalClinicCase> CASES = initCases();

    private CodeReviewClinicEvaluator() { }

    public static List<ClinicCasePublicView> listPublicCases() {
        List<ClinicCasePublicView> list = new ArrayList<>();
        for (InternalClinicCase c : CASES.values()) {
            list.add(new ClinicCasePublicView(
                    c.caseId(), c.title(), c.language(), c.difficulty(), c.scenario(), c.lines(), ALL_PRINCIPLES
            ));
        }
        return list;
    }

    public static List<String> relatedConceptsFor(String caseId) {
        InternalClinicCase c = CASES.get(caseId);
        return c == null ? List.of() : c.relatedConcepts();
    }

    public static boolean exists(String caseId) {
        return caseId != null && CASES.containsKey(caseId);
    }

    public static ClinicEvaluationResult evaluate(
            String caseId,
            List<Integer> identifiedLines,
            String selectedPrinciple,
            String refactorIdea
    ) {
        InternalClinicCase c = CASES.get(caseId);
        if (c == null) {
            throw new IllegalArgumentException("未找到对应的代码走查案例: " + caseId);
        }
        Set<Integer> picked = new LinkedHashSet<>();
        if (identifiedLines != null) {
            for (Integer n : identifiedLines) {
                if (n != null && n > 0) picked.add(n);
            }
        }
        List<Integer> matched = new ArrayList<>();
        List<Integer> missed = new ArrayList<>();
        for (Integer d : c.defectLines()) {
            if (picked.contains(d)) matched.add(d);
            else missed.add(d);
        }
        double precision = picked.isEmpty() ? 0.0 : (double) matched.size() / picked.size();
        double recall = c.defectLines().isEmpty() ? 1.0 : (double) matched.size() / c.defectLines().size();
        double lineF1 = (precision + recall) == 0.0 ? 0.0 : (2.0 * precision * recall) / (precision + recall);

        boolean principleMatched = normalize(selectedPrinciple).equals(normalize(c.expectedPrinciple()));

        String ideaNorm = normalize(refactorIdea);
        List<String> kwHit = new ArrayList<>();
        List<String> kwMiss = new ArrayList<>();
        for (String kw : c.refactorKeywords()) {
            if (ideaNorm.contains(normalize(kw))) kwHit.add(kw);
            else kwMiss.add(kw);
        }
        double kwRatio = c.refactorKeywords().isEmpty() ? 1.0 : (double) kwHit.size() / c.refactorKeywords().size();

        int score = (int) Math.round(lineF1 * 40.0 + (principleMatched ? 30.0 : 0.0) + kwRatio * 30.0);
        score = Math.max(0, Math.min(100, score));

        String summary = score >= 80
                ? "走查准确度良好，已精准定位缺陷行并给出合理重构策略。"
                : score >= 50
                ? "已识别部分问题线索，请结合下方反事实最小重构 Diff 补全遗漏边界。"
                : "建议重新对比违规行与「" + c.expectedPrinciple() + "」的核心约束，再审阅最小重构对比。";

        return new ClinicEvaluationResult(
                c.caseId(),
                score,
                principleMatched,
                c.expectedPrinciple(),
                matched,
                missed,
                round4(lineF1),
                kwHit,
                kwMiss,
                summary,
                c.beforeSnippet(),
                c.afterSnippet(),
                c.counterfactualExplanation(),
                c.relatedConcepts()
        );
    }

    private static Map<String, InternalClinicCase> initCases() {
        Map<String, InternalClinicCase> map = new LinkedHashMap<>();

        map.put("srp-order-god-service", new InternalClinicCase(
                "srp-order-god-service",
                "订单服务职责过载（上帝类）",
                "java",
                "基础",
                "请审查以下代码，指出违背核心设计原则的代码行，并说明最小拆分方案。",
                linesOf(
                        "public class OrderService {",
                        "    public void createOrder(Order req) {",
                        "        if (req.getAmount() <= 0) throw new IllegalArgumentException();",
                        "        Connection conn = DriverManager.getConnection(url, user, pwd);",
                        "        conn.createStatement().executeUpdate(\"INSERT INTO orders ...\");",
                        "        SmtpClient.send(req.getEmail(), \"下单成功\", req.toString());",
                        "    }",
                        "}"
                ),
                "单一职责原则 (SRP)",
                Set.of(4, 5, 6),
                List.of("拆分", "Repository", "通知", "职责"),
                "OrderService 同时校验订单、直连 JDBC 落库并调用 SmtpClient 发邮件。",
                "OrderService 仅编排流程，注入 OrderValidator、OrderRepository 与 OrderNotifier 三个协作者。",
                "反事实对比：若只更换邮件供应商或数据库驱动，原类必须被反复修改，引入回归风险；拆分后变化原因彼此正交。",
                List.of("单一职责原则", "高内聚低耦合", "软件设计")
        ));

        map.put("ocp-discount-switch", new InternalClinicCase(
                "ocp-discount-switch",
                "硬编码折扣分支阻碍扩展",
                "java",
                "基础",
                "系统每逢大促都需要新增折扣规则，请指出最不利于扩展的设计位置。",
                linesOf(
                        "public class DiscountCalculator {",
                        "    public double calc(String memberLevel, double price) {",
                        "        if (\"VIP\".equals(memberLevel)) return price * 0.85;",
                        "        else if (\"SVIP\".equals(memberLevel)) return price * 0.75;",
                        "        else if (\"NEW\".equals(memberLevel)) return price * 0.90;",
                        "        return price;",
                        "    }",
                        "}"
                ),
                "开闭原则 (OCP)",
                Set.of(3, 4, 5),
                List.of("策略", "接口", "多态", "扩展"),
                "在 calc() 内持续堆叠 if/else 字符串分支判断会员等级。",
                "抽象 DiscountPolicy 接口与实现类（VipPolicy/SvipPolicy），通过 Map/策略注册表分派。",
                "反事实对比：新增“校园优惠”规则时，原代码需修改核心计算类；采用策略接口后只需新增实现类并注册。",
                List.of("开闭原则", "策略模式", "软件设计")
        ));

        map.put("sql-concat-injection", new InternalClinicCase(
                "sql-concat-injection",
                "动态字符串拼接 SQL 查询",
                "java",
                "进阶",
                "以下登录/检索代码在上线前安全走查中被标记风险，请定位高危行并给出修复思路。",
                linesOf(
                        "public User findByName(String username) {",
                        "    String sql = \"SELECT id, name FROM users WHERE name = '\" + username + \"'\";",
                        "    Statement stmt = dataSource.getConnection().createStatement();",
                        "    ResultSet rs = stmt.executeQuery(sql);",
                        "    return rs.next() ? new User(rs.getLong(1), rs.getString(2)) : null;",
                        "}"
                ),
                "安全编码 / 防 SQL 注入",
                Set.of(2, 3, 4),
                List.of("预编译", "PreparedStatement", "参数化", "占位符"),
                "直接将用户输入 username 拼接进 SQL 文本并用 Statement 执行。",
                "使用 PreparedStatement 与 ? 参数占位符绑定用户输入，并确保 try-with-resources 关闭连接。",
                "反事实对比：若输入 \"' OR '1'='1\"，原语句改变 SQL 语义导致越权；参数化预编译始终将输入视为纯字面量。",
                List.of("SQL注入", "参数化查询", "软件安全")
        ));

        map.put("spring-self-tx-bypass", new InternalClinicCase(
                "spring-self-tx-bypass",
                "同类自调用导致事务注解失效",
                "java",
                "进阶",
                "开发者反馈异常抛出后余额扣减未回滚，请找出导致事务代理失效的关键行。",
                linesOf(
                        "@Service",
                        "public class PaymentService {",
                        "    public void checkout(Long orderId) {",
                        "        this.deductAndRecord(orderId);",
                        "    }",
                        "    @Transactional",
                        "    public void deductAndRecord(Long orderId) {",
                        "        accountMapper.deduct(orderId);",
                        "        throw new RuntimeException(\"simulated error\");",
                        "    }",
                        "}"
                ),
                "事务代理边界规范",
                Set.of(4, 6),
                List.of("代理", "拆分", "TransactionTemplate", "事务"),
                "checkout() 通过 this.deductAndRecord() 直接内部自调用，绕过 Spring AOP 代理。",
                "将事务方法拆到独立 Service Bean 调用，或使用 TransactionTemplate 显式划定编程式事务边界。",
                "反事实对比：只要调用经过代理对象或显式事务管理器，抛出的 RuntimeException 就会触发回滚；this 自调用永远跳过切面拦截。",
                List.of("事务管理", "AOP代理", "Spring")
        ));

        map.put("dip-hardcoded-gateway", new InternalClinicCase(
                "dip-hardcoded-gateway",
                "高层模块直接实例化具体支付网关",
                "java",
                "基础",
                "单元测试无法在不联网扣款的情况下测试结算流程，请定位紧耦合位置。",
                linesOf(
                        "public class BillingService {",
                        "    private final AlipaySdkClient client = new AlipaySdkClient();",
                        "    public boolean pay(String orderNo, long cents) {",
                        "        return client.chargeOnline(orderNo, cents);",
                        "    }",
                        "}"
                ),
                "依赖倒置原则 (DIP)",
                Set.of(2),
                List.of("接口", "构造", "注入", "Mock"),
                "BillingService 内部直接 new AlipaySdkClient() 强绑定具体第三方 SDK。",
                "定义 PaymentGateway 接口，通过构造器注入具体实现，单测中可注入内存 Fake/Mock 实现。",
                "反事实对比：依赖抽象接口后，替换支付渠道或编写离线单元测试均无需改动 BillingService 源码。",
                List.of("依赖倒置原则", "单元测试", "软件设计")
        ));

        map.put("boundary-null-off-by-one", new InternalClinicCase(
                "boundary-null-off-by-one",
                "循环边界越界与空集合防护缺失",
                "java",
                "基础",
                "请用黑盒边界值与白盒路径思维审查以下均值计算函数中的隐患行。",
                linesOf(
                        "public double averageScore(int[] scores) {",
                        "    int sum = 0;",
                        "    for (int i = 0; i <= scores.length; i++) {",
                        "        sum += scores[i];",
                        "    }",
                        "    return sum / scores.length;",
                        "}"
                ),
                "防御性编程与边界检查",
                Set.of(3, 6),
                List.of("空", "越界", "length", "除零"),
                "未判空/空数组且使用 i <= scores.length 触发越界，return 语句还存在整数除法精度丢失与除零风险。",
                "前置校验 if (scores == null || scores.length == 0) return 0.0;，循环改为 i < scores.length，返回 (double) sum / scores.length。",
                "反事实对比：传入空数组或长度 1 数组时，原实现必抛异常；补充边界防护后所有等价类输入均行为确定。",
                List.of("边界值分析", "软件测试", "防御性编程")
        ));

        return map;
    }

    private static List<CodeLine> linesOf(String... rows) {
        List<CodeLine> list = new ArrayList<>(rows.length);
        for (int i = 0; i < rows.length; i++) {
            list.add(new CodeLine(i + 1, rows[i]));
        }
        return list;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}，。；：、（）()]", "");
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
