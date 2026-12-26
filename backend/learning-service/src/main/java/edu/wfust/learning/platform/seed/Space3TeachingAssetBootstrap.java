package edu.wfust.learning.platform.seed;

import edu.wfust.learning.platform.admin.AdminPayloads;
import edu.wfust.learning.platform.admin.QuestionPayloadValidator;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.microcourse.MicroLessonService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 图空间 3 九门课程教学资产启动期幂等引导器：
 * 在保持 0 新增 Flyway 迁移与不改动 V24 既有种子的前提下，为 36 个知识点幂等补齐梯度同源变式题、
 * 干扰项错因诊断及基于真实 Space 3 三元组的已审核发布证据微课。
 */
@Component
@ConditionalOnProperty(name = "spring.flyway.enabled", havingValue = "true", matchIfMissing = true)
public class Space3TeachingAssetBootstrap {

    private static final Logger log = LoggerFactory.getLogger(Space3TeachingAssetBootstrap.class);
    public static final String VARIANT_SOURCE = "SPACE3_VARIANT_SEED";
    private static final String ASSET_RESOURCE_PATH = "seed/space3-teaching-assets.json";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper json;
    private final Clock clock;
    private final RedisCacheClient cache;
    private final boolean enabled;
    private final ReentrantLock seedLock = new ReentrantLock();
    private final AtomicBoolean fullyCompleted = new AtomicBoolean(false);

    public Space3TeachingAssetBootstrap(
            JdbcTemplate jdbc,
            TransactionTemplate transactionTemplate,
            ObjectMapper json,
            Clock clock,
            RedisCacheClient cache,
            boolean enabled
    ) {
        this.jdbc = jdbc;
        this.transactionTemplate = transactionTemplate;
        this.json = json;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.cache = cache;
        this.enabled = enabled;
    }

    @Autowired
    public Space3TeachingAssetBootstrap(
            JdbcTemplate jdbc,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            ObjectMapper json,
            Clock clock,
            ObjectProvider<RedisCacheClient> cacheProvider,
            @Value("${learning.seed.space3-assets.enabled:true}") boolean enabled
    ) {
        this(
                jdbc,
                transactionTemplateProvider == null ? null : transactionTemplateProvider.getIfAvailable(),
                json,
                clock,
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                enabled
        );
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!enabled) {
            return;
        }
        try {
            SeedReport report = seedIfNeeded();
            if (report.insertedQuestions() > 0 || report.insertedMicroLessons() > 0) {
                log.info("Space 3 teaching assets enriched: +{} variant questions, +{} option diagnoses, +{} published micro-lessons",
                        report.insertedQuestions(), report.insertedDiagnoses(), report.insertedMicroLessons());
            }
        } catch (Exception ex) {
            log.warn("Skipped Space 3 teaching asset bootstrap during startup: {}", ex.getMessage());
        }
    }

    public boolean isFullyCompleted() {
        return fullyCompleted.get();
    }

    public SeedReport seedIfNeeded() {
        if (!enabled || fullyCompleted.get()) {
            return SeedReport.EMPTY;
        }
        seedLock.lock();
        try {
            if (fullyCompleted.get()) {
                return SeedReport.EMPTY;
            }
            AssetBundle bundle = loadBundle();
            if (bundle == null || bundle.items() == null || bundle.items().isEmpty()) {
                return SeedReport.EMPTY;
            }

            SeedExecutionResult result = transactionTemplate != null
                    ? transactionTemplate.execute(status -> doSeed(bundle))
                    : doSeed(bundle);
            if (result == null) {
                return SeedReport.EMPTY;
            }
            if (result.allMicroLessonsVerified()) {
                fullyCompleted.set(true);
            }
            SeedReport report = result.report();
            if (cache != null && (report.insertedQuestions() > 0 || report.insertedMicroLessons() > 0)) {
                cache.bumpVersion(RedisKeys.catalogVersion());
                cache.bumpVersion(RedisKeys.teachingDashboardVersion());
            }
            return report;
        } finally {
            seedLock.unlock();
        }
    }

    private AssetBundle loadBundle() {
        ClassPathResource resource = new ClassPathResource(ASSET_RESOURCE_PATH);
        if (!resource.exists()) {
            return null;
        }
        try (InputStream in = resource.getInputStream()) {
            return json.readValue(in, AssetBundle.class);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse " + ASSET_RESOURCE_PATH, ex);
        }
    }

    private SeedExecutionResult doSeed(AssetBundle bundle) {
        Map<String, Long> courseIdsByKey = loadSpace3Courses();
        if (courseIdsByKey.isEmpty()) {
            return new SeedExecutionResult(SeedReport.EMPTY, false);
        }

        Map<Long, Map<String, KpRow>> kpsByCourseAndEntity = new HashMap<>();
        Map<Long, KpRow> kpsById = new HashMap<>();
        for (Long courseId : courseIdsByKey.values()) {
            List<KpRow> rows = jdbc.query(
                    "SELECT id, course_id, name, graph_entity, prerequisites_json " +
                            "FROM knowledge_point WHERE course_id = ? AND enabled = TRUE",
                    (rs, idx) -> new KpRow(
                            rs.getLong("id"),
                            rs.getLong("course_id"),
                            rs.getString("name"),
                            rs.getString("graph_entity"),
                            rs.getString("prerequisites_json")
                    ),
                    courseId
            );
            Map<String, KpRow> byEntity = new HashMap<>();
            for (KpRow kp : rows) {
                byEntity.put(kp.graphEntity(), kp);
                kpsById.put(kp.id(), kp);
            }
            kpsByCourseAndEntity.put(courseId, byEntity);
        }

        int insertedQuestions = 0;
        int insertedDiagnoses = 0;

        // 1. 幂等补齐梯度同源变式题与干扰项错因诊断（无 sys_user 外键依赖）
        for (AssetItem item : bundle.items()) {
            Long courseId = courseIdsByKey.get(courseKey(item.courseCode(), item.term()));
            if (courseId == null) {
                continue;
            }
            Map<String, KpRow> courseKps = kpsByCourseAndEntity.getOrDefault(courseId, Map.of());
            KpRow kp = courseKps.get(item.graphEntity());
            if (kp == null || item.variantQuestions() == null) {
                continue;
            }

            for (VariantQuestionSeed vq : item.variantQuestions()) {
                QuestionPayloadValidator.validate(new AdminPayloads.QuestionRequest(
                        courseId,
                        kp.id(),
                        vq.type(),
                        vq.stem(),
                        vq.options(),
                        vq.answer(),
                        vq.explanation(),
                        vq.difficulty()
                ));

                Long questionId = findExistingQuestionId(courseId, vq.stem());
                if (questionId == null) {
                    questionId = insertVariantQuestion(courseId, kp.id(), vq);
                    insertedQuestions++;
                }

                if (vq.diagnoses() != null && questionId != null) {
                    for (DiagnosisSeed diag : vq.diagnoses()) {
                        KpRow diagKp = courseKps.getOrDefault(diag.diagGraphEntity(), kp);
                        if (insertOptionDiagnosisIfAbsent(questionId, diag.optionKey(), diagKp.id(), diag.rationale())) {
                            insertedDiagnoses++;
                        }
                    }
                }
            }
        }

        // 2. 幂等补齐 36 篇已发布证据微课（需存在 ADMIN 账号满足 fk_micro_lesson_creator）
        Long adminUserId = findAdminCreatorId();
        if (adminUserId == null) {
            return new SeedExecutionResult(
                    new SeedReport(insertedQuestions, insertedDiagnoses, 0),
                    false
            );
        }

        int insertedMicroLessons = 0;
        int matchedSections = 0;
        LocalDateTime now = LocalDateTime.now(clock);

        for (AssetItem item : bundle.items()) {
            if (item.microLesson() == null) {
                continue;
            }
            Long courseId = courseIdsByKey.get(courseKey(item.courseCode(), item.term()));
            if (courseId == null) {
                continue;
            }
            Map<String, KpRow> courseKps = kpsByCourseAndEntity.getOrDefault(courseId, Map.of());
            KpRow kp = courseKps.get(item.graphEntity());
            if (kp == null) {
                continue;
            }
            SectionMeta section = findSection(courseId, kp.id());
            if (section == null) {
                continue;
            }
            matchedSections++;

            if (hasPublishedMicroLesson(courseId, section.id())) {
                continue;
            }

            List<String> objectives = readList(section.objectivesJson(), new TypeReference<>() {});
            List<MicroLessonService.PrerequisiteView> prerequisites = resolvePrerequisites(kp, kpsById);
            List<MicroLessonService.SelfTestView> selfTests = loadSelfTests(kp.id());
            List<MicroLessonService.CommonErrorView> commonErrors = loadSeedCommonErrors(kp.id());
            List<MicroLessonService.TripleView> triples = item.microLesson().triples();
            MicroLessonService.EvidenceView evidence = new MicroLessonService.EvidenceView(
                    courseId,
                    section.id(),
                    kp.id(),
                    kp.graphEntity(),
                    triples.size(),
                    now
            );

            insertPublishedMicroLesson(
                    courseId,
                    section.id(),
                    section.title(),
                    item.microLesson().summary(),
                    item.microLesson().generatedText(),
                    json.writeValueAsString(objectives),
                    json.writeValueAsString(triples),
                    json.writeValueAsString(commonErrors),
                    json.writeValueAsString(selfTests),
                    json.writeValueAsString(prerequisites),
                    json.writeValueAsString(evidence),
                    adminUserId,
                    now
            );
            insertedMicroLessons++;
        }

        boolean allReady = matchedSections >= bundle.items().size();
        return new SeedExecutionResult(
                new SeedReport(insertedQuestions, insertedDiagnoses, insertedMicroLessons),
                allReady
        );
    }

    private Map<String, Long> loadSpace3Courses() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, code, term FROM course WHERE enabled = TRUE AND graph_space_id = 3");
        Map<String, Long> map = new HashMap<>();
        for (Map<String, Object> row : rows) {
            map.put(
                    courseKey(String.valueOf(row.get("code")), String.valueOf(row.get("term"))),
                    ((Number) row.get("id")).longValue()
            );
        }
        return map;
    }

    private static String courseKey(String code, String term) {
        return code + "::" + term;
    }

    private Long findExistingQuestionId(long courseId, String stem) {
        List<Long> ids = jdbc.query(
                "SELECT id FROM quiz_question WHERE course_id = ? AND stem = ? ORDER BY id ASC LIMIT 1",
                (rs, idx) -> rs.getLong("id"),
                courseId,
                stem
        );
        return ids.isEmpty() ? null : ids.getFirst();
    }

    private Long insertVariantQuestion(long courseId, long kpId, VariantQuestionSeed vq) {
        String optionsJson = json.writeValueAsString(vq.options());
        String answerJson = json.writeValueAsString(vq.answer());
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO quiz_question (course_id, knowledge_point_id, question_type, stem, " +
                            "options_json, answer_json, explanation, difficulty, source, enabled) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, TRUE)",
                    new String[]{"id"}
            );
            ps.setLong(1, courseId);
            ps.setLong(2, kpId);
            ps.setString(3, vq.type());
            ps.setString(4, vq.stem());
            ps.setString(5, optionsJson);
            ps.setString(6, answerJson);
            ps.setString(7, vq.explanation());
            ps.setInt(8, vq.difficulty());
            ps.setString(9, VARIANT_SOURCE);
            return ps;
        }, keyHolder);

        Number key = keyHolder.getKey();
        if (key != null) {
            return key.longValue();
        }
        return findExistingQuestionId(courseId, vq.stem());
    }

    private boolean insertOptionDiagnosisIfAbsent(long questionId, String optionKey, long diagKpId, String rationale) {
        Integer existing = jdbc.queryForObject(
                "SELECT COUNT(*) FROM quiz_option_diagnosis WHERE question_id = ? AND option_key = ?",
                Integer.class,
                questionId,
                optionKey
        );
        if (existing != null && existing > 0) {
            return false;
        }
        jdbc.update(
                "INSERT INTO quiz_option_diagnosis (question_id, option_key, knowledge_point_id, rationale, enabled) " +
                        "VALUES (?, ?, ?, ?, TRUE)",
                questionId,
                optionKey,
                diagKpId,
                rationale
        );
        return true;
    }

    private Long findAdminCreatorId() {
        List<Long> enabledAdmins = jdbc.query(
                "SELECT id FROM sys_user WHERE role = 'ADMIN' AND enabled = TRUE ORDER BY id ASC LIMIT 1",
                (rs, idx) -> rs.getLong("id")
        );
        if (!enabledAdmins.isEmpty()) {
            return enabledAdmins.getFirst();
        }
        List<Long> anyAdmins = jdbc.query(
                "SELECT id FROM sys_user WHERE role = 'ADMIN' ORDER BY id ASC LIMIT 1",
                (rs, idx) -> rs.getLong("id")
        );
        return anyAdmins.isEmpty() ? null : anyAdmins.getFirst();
    }

    private SectionMeta findSection(long courseId, long kpId) {
        List<SectionMeta> rows = jdbc.query(
                "SELECT id, title, objectives_json FROM course_study_section " +
                        "WHERE course_id = ? AND knowledge_point_id = ? ORDER BY sort_order ASC, id ASC LIMIT 1",
                (rs, idx) -> new SectionMeta(
                        rs.getLong("id"),
                        rs.getString("title"),
                        rs.getString("objectives_json")
                ),
                courseId,
                kpId
        );
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private boolean hasPublishedMicroLesson(long courseId, long sectionId) {
        Integer cnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM micro_lesson_draft WHERE course_id = ? AND section_id = ? AND status = 'PUBLISHED'",
                Integer.class,
                courseId,
                sectionId
        );
        return cnt != null && cnt > 0;
    }

    private List<MicroLessonService.PrerequisiteView> resolvePrerequisites(KpRow kp, Map<Long, KpRow> kpsById) {
        List<Long> ids = readList(kp.prerequisitesJson(), new TypeReference<>() {});
        List<MicroLessonService.PrerequisiteView> out = new ArrayList<>();
        for (Long id : ids) {
            KpRow pre = kpsById.get(id);
            if (pre != null && pre.courseId() == kp.courseId()) {
                out.add(new MicroLessonService.PrerequisiteView(pre.id(), pre.name(), pre.graphEntity()));
            }
        }
        return out;
    }

    private List<MicroLessonService.SelfTestView> loadSelfTests(long kpId) {
        return jdbc.query(
                "SELECT id, stem, options_json FROM quiz_question " +
                        "WHERE knowledge_point_id = ? AND enabled = TRUE ORDER BY id ASC LIMIT 3",
                (rs, idx) -> new MicroLessonService.SelfTestView(
                        rs.getLong("id"),
                        rs.getString("stem"),
                        readList(rs.getString("options_json"), new TypeReference<>() {})
                ),
                kpId
        );
    }

    private List<MicroLessonService.CommonErrorView> loadSeedCommonErrors(long kpId) {
        return jdbc.query(
                "SELECT q.stem, d.rationale, q.explanation " +
                        "FROM quiz_option_diagnosis d JOIN quiz_question q ON q.id = d.question_id " +
                        "WHERE q.knowledge_point_id = ? AND q.enabled = TRUE AND d.enabled = TRUE " +
                        "ORDER BY d.id ASC LIMIT 3",
                (rs, idx) -> new MicroLessonService.CommonErrorView(
                        rs.getString("stem"),
                        rs.getString("rationale") + "（正解依据：" + rs.getString("explanation") + "）",
                        0L
                ),
                kpId
        );
    }

    private void insertPublishedMicroLesson(
            long courseId,
            long sectionId,
            String title,
            String summary,
            String generatedText,
            String objectivesJson,
            String triplesJson,
            String commonErrorsJson,
            String selfTestJson,
            String prerequisitesJson,
            String evidenceJson,
            long createdBy,
            LocalDateTime now
    ) {
        Timestamp ts = Timestamp.valueOf(now);
        jdbc.update(
                "INSERT INTO micro_lesson_draft (" +
                        "course_id, section_id, title, status, summary, " +
                        "objectives_json, triples_json, common_errors_json, self_test_json, prerequisites_json, " +
                        "generated_text, evidence_json, created_by, created_at, updated_at, published_at" +
                        ") VALUES (?, ?, ?, 'PUBLISHED', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                courseId,
                sectionId,
                title,
                summary,
                objectivesJson,
                triplesJson,
                commonErrorsJson,
                selfTestJson,
                prerequisitesJson,
                generatedText,
                evidenceJson,
                createdBy,
                ts,
                ts,
                ts
        );
    }

    private <T> List<T> readList(String raw, TypeReference<List<T>> type) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return json.readValue(raw, type);
    }

    public record SeedReport(int insertedQuestions, int insertedDiagnoses, int insertedMicroLessons) {
        public static final SeedReport EMPTY = new SeedReport(0, 0, 0);
    }

    private record SeedExecutionResult(SeedReport report, boolean allMicroLessonsVerified) { }
    private record KpRow(long id, long courseId, String name, String graphEntity, String prerequisitesJson) { }
    private record SectionMeta(long id, String title, String objectivesJson) { }

    public record AssetBundle(String schemaVersion, List<AssetItem> items) { }
    public record AssetItem(
            String courseCode,
            String term,
            String graphEntity,
            MicroLessonSeed microLesson,
            List<VariantQuestionSeed> variantQuestions
    ) { }
    public record MicroLessonSeed(
            String summary,
            String generatedText,
            List<MicroLessonService.TripleView> triples
    ) { }
    public record VariantQuestionSeed(
            String type,
            String stem,
            List<AdminPayloads.Option> options,
            List<String> answer,
            String explanation,
            Integer difficulty,
            List<DiagnosisSeed> diagnoses
    ) { }
    public record DiagnosisSeed(String optionKey, String diagGraphEntity, String rationale) { }
}
