package edu.wfust.learning.platform.pptpipeline;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.admin.AdminPayloads;
import edu.wfust.learning.platform.admin.AdminService;
import edu.wfust.learning.platform.admin.QuestionPayloadValidator;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.QuestionBankImportEntity;
import edu.wfust.learning.platform.entity.QuestionBankVersionEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import edu.wfust.learning.platform.mapper.AdminPptBootstrapMapper;
import edu.wfust.learning.platform.mapper.AdminPptBootstrapMapper.ChapterInsertRow;
import edu.wfust.learning.platform.mapper.AdminPptBootstrapMapper.SectionInsertRow;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.QuestionBankImportMapper;
import edu.wfust.learning.platform.mapper.QuestionBankVersionMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.ChapterDraft;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.ContentBlockDraft;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.ImportCourseRequest;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.ImportCourseResponse;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.KnowledgePointDraft;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.QuestionDraft;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.ResourceDraft;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.TripleDraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 管理端 PPT 智能建课事务性落库与受控图谱写入服务：
 * - 数据库建课与题库草案严格在独立短事务（TransactionTemplate）内执行，绝不携带任何外部 HTTP IO；
 * - 全部题目经 QuestionPayloadValidator 强校验，且版本与题目强制锁定 DRAFT + enabled=false；
 * - 事务提交后经 afterCommit 回调 AdminService.evictCatalogCaches(courseId)；
 * - 图谱入库在事务外执行（仅限 space_id=3），离线时诚实降级为 DEGRADED_EXPORT_PENDING 而不回滚课程。
 */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class AdminPptImportService {
    private static final Logger log = LoggerFactory.getLogger(AdminPptImportService.class);
    private static final int CONTROLLED_SPACE_ID = 3;
    private static final DateTimeFormatter VERSION_TIME_FMT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private record PersistedCourseResult(
            Long courseId,
            String courseCode,
            String courseTitle,
            int chaptersCreated,
            int knowledgePointsCreated,
            int sectionsCreated,
            Long questionVersionId,
            String questionVersionStatus,
            int questionsCreated
    ) { }

    private final CourseMapper courses;
    private final KnowledgePointMapper points;
    private final QuizQuestionMapper questions;
    private final QuestionBankVersionMapper versions;
    private final QuestionBankImportMapper imports;
    private final AdminPptBootstrapMapper bootstrapMapper;
    private final AdminService adminService;
    private final PythonGraphClient graphClient;
    private final RedisCacheClient cache;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate txTemplate;

    @Autowired
    public AdminPptImportService(
            CourseMapper courses,
            KnowledgePointMapper points,
            QuizQuestionMapper questions,
            QuestionBankVersionMapper versions,
            QuestionBankImportMapper imports,
            AdminPptBootstrapMapper bootstrapMapper,
            AdminService adminService,
            PythonGraphClient graphClient,
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectMapper json,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider
    ) {
        this(
                courses, points, questions, versions, imports, bootstrapMapper, adminService, graphClient,
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                json,
                clockProvider == null ? Clock.systemDefaultZone() : clockProvider.getIfAvailable(Clock::systemDefaultZone),
                txManagerProvider == null || txManagerProvider.getIfAvailable() == null
                        ? null
                        : new TransactionTemplate(txManagerProvider.getIfAvailable())
        );
    }

    public AdminPptImportService(
            CourseMapper courses,
            KnowledgePointMapper points,
            QuizQuestionMapper questions,
            QuestionBankVersionMapper versions,
            QuestionBankImportMapper imports,
            AdminPptBootstrapMapper bootstrapMapper,
            AdminService adminService,
            PythonGraphClient graphClient,
            RedisCacheClient cache,
            ObjectMapper json,
            Clock clock,
            TransactionTemplate txTemplate
    ) {
        this.courses = courses;
        this.points = points;
        this.questions = questions;
        this.versions = versions;
        this.imports = imports;
        this.bootstrapMapper = bootstrapMapper;
        this.adminService = adminService;
        this.graphClient = graphClient;
        this.cache = cache;
        this.json = json;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.txTemplate = txTemplate;
    }

    public ImportCourseResponse importCourse(Long adminUserId, ImportCourseRequest request) {
        if (adminUserId == null || adminUserId <= 0) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "管理员身份无效，请重新登录");
        }
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "建课请求不能为空");
        }
        if (request.targetSpaceId() == null || request.targetSpaceId() != CONTROLLED_SPACE_ID) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅允许向受控课程图空间 3 导入课程与三元组");
        }

        // Step 1: 事务内纯 DB 落库（零外部 HTTP IO）
        PersistedCourseResult persisted = txTemplate != null
                ? txTemplate.execute(status -> persistCourseWithinTransaction(adminUserId, request))
                : persistCourseWithinTransaction(adminUserId, request);
        if (persisted == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "建课事务未能返回有效结果");
        }

        // Step 2: 事务外执行 Space 3 受控图谱增量入库，离线/失败时诚实降级为待补录
        List<TripleDraft> requestedTriples = request.triples() == null ? List.of() : request.triples();
        if (requestedTriples.isEmpty()) {
            return new ImportCourseResponse(
                    persisted.courseId(),
                    persisted.courseCode(),
                    persisted.courseTitle(),
                    CONTROLLED_SPACE_ID,
                    persisted.chaptersCreated(),
                    persisted.knowledgePointsCreated(),
                    persisted.sectionsCreated(),
                    persisted.questionVersionId(),
                    persisted.questionVersionStatus(),
                    persisted.questionsCreated(),
                    "SKIPPED_NO_TRIPLES",
                    "未提交待写入图谱三元组，仅完成课程与草案题库落库。",
                    0, 0, 0,
                    List.of(),
                    List.of()
            );
        }

        List<PythonGraphClient.TripleUpsertItem> upsertItems = requestedTriples.stream()
                .map(t -> new PythonGraphClient.TripleUpsertItem(
                        trimOrEmpty(t.subject()),
                        trimOrEmpty(t.predicate()),
                        trimOrEmpty(t.object()),
                        trimOrNull(t.sourceDocument()),
                        trimOrNull(t.section()),
                        t.slideNumbers() == null ? List.of() : t.slideNumbers(),
                        trimOrNull(t.evidenceQuote()),
                        firstNonBlank(t.subjectName(), persisted.courseTitle())
                ))
                .toList();

        try {
            PythonGraphClient.TriplesUpsertResponse graphRes = graphClient.upsertTriples(
                    CONTROLLED_SPACE_ID,
                    persisted.courseTitle(),
                    upsertItems
            );
            evictAffectedEntityCaches(graphRes.affectedEntities());
            List<PythonGraphClient.FailedTripleItem> failedItems =
                    graphRes.failedItems() == null ? List.of() : graphRes.failedItems();
            String msg = String.format(
                    "已写入 Space 3：新增顶点 %d、新增边 %d、跳过重复 %d%s",
                    graphRes.insertedVertices(),
                    graphRes.insertedEdges(),
                    graphRes.skippedDuplicates(),
                    failedItems.isEmpty() ? "" : ("、过滤异常条目 " + failedItems.size() + " 条")
            );
            return new ImportCourseResponse(
                    persisted.courseId(),
                    persisted.courseCode(),
                    persisted.courseTitle(),
                    CONTROLLED_SPACE_ID,
                    persisted.chaptersCreated(),
                    persisted.knowledgePointsCreated(),
                    persisted.sectionsCreated(),
                    persisted.questionVersionId(),
                    persisted.questionVersionStatus(),
                    persisted.questionsCreated(),
                    "SYNCED",
                    msg,
                    graphRes.insertedVertices(),
                    graphRes.insertedEdges(),
                    graphRes.skippedDuplicates(),
                    failedItems,
                    List.of()
            );
        } catch (RuntimeException graphEx) {
            log.warn("PPT pipeline graph upsert failed after DB commit (courseId={}): {}",
                    persisted.courseId(), graphEx.getMessage());
            return new ImportCourseResponse(
                    persisted.courseId(),
                    persisted.courseCode(),
                    persisted.courseTitle(),
                    CONTROLLED_SPACE_ID,
                    persisted.chaptersCreated(),
                    persisted.knowledgePointsCreated(),
                    persisted.sectionsCreated(),
                    persisted.questionVersionId(),
                    persisted.questionVersionStatus(),
                    persisted.questionsCreated(),
                    "DEGRADED_EXPORT_PENDING",
                    "课程与草案题库已入库保存；图谱服务当前不可用或写入超时，已保留待补录三元组清单。",
                    0, 0, 0,
                    List.of(),
                    List.copyOf(requestedTriples)
            );
        }
    }

    private PersistedCourseResult persistCourseWithinTransaction(Long adminUserId, ImportCourseRequest request) {
        String mode = (request.mode() == null || request.mode().isBlank())
                ? "CREATE_NEW"
                : request.mode().trim().toUpperCase();
        if (!"CREATE_NEW".equals(mode) && !"ATTACH_EXISTING".equals(mode)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode 仅支持 CREATE_NEW 或 ATTACH_EXISTING");
        }

        CourseEntity course = resolveOrCreateCourse(mode, request);
        ensureDashboardConfig(course.getId());

        Map<String, Long> existingEntityMap = new LinkedHashMap<>();
        if ("ATTACH_EXISTING".equals(mode)) {
            List<KnowledgePointEntity> existingKps = points.selectList(
                    new QueryWrapper<KnowledgePointEntity>().eq("course_id", course.getId()));
            for (KnowledgePointEntity kp : existingKps) {
                if (kp.getGraphEntity() != null && !kp.getGraphEntity().isBlank()) {
                    existingEntityMap.put(kp.getGraphEntity().trim(), kp.getId());
                }
            }
        }

        int chapterCursor = bootstrapMapper.maxChapterSortOrder(course.getId());
        int kpCursor = bootstrapMapper.maxKnowledgePointSortOrder(course.getId());
        int sectionCursor = bootstrapMapper.maxSectionSortOrder(course.getId());

        int chaptersCreated = 0;
        int kpsCreated = 0;
        int sectionsCreated = 0;

        Map<String, Long> tempKeyToPointId = new LinkedHashMap<>();
        Map<String, KnowledgePointEntity> createdPointsByTempKey = new LinkedHashMap<>();
        List<KnowledgePointDraft> orderedPointDrafts = new ArrayList<>();
        Set<String> batchGraphEntities = new LinkedHashSet<>();

        for (ChapterDraft chapterDraft : request.chapters()) {
            String chapterName = chapterDraft.chapterTitle().trim();
            Long chapterId = "ATTACH_EXISTING".equals(mode)
                    ? bootstrapMapper.findChapterIdByName(course.getId(), chapterName)
                    : null;
            if (chapterId == null) {
                ChapterInsertRow chRow = new ChapterInsertRow();
                chRow.setCourseId(course.getId());
                chRow.setName(truncate(chapterName, 120));
                chRow.setDescription(truncate(trimOrEmpty(chapterDraft.description()), 500));
                int order = chapterDraft.sortOrder() != null && chapterDraft.sortOrder() > 0
                        ? chapterDraft.sortOrder()
                        : ++chapterCursor;
                chapterCursor = Math.max(chapterCursor, order);
                chRow.setSortOrder(order);
                bootstrapMapper.insertChapter(chRow);
                chapterId = chRow.getId();
                chaptersCreated++;
            }

            for (KnowledgePointDraft kpDraft : chapterDraft.knowledgePoints()) {
                String tempKey = kpDraft.tempKey().trim();
                if (tempKeyToPointId.containsKey(tempKey)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "知识点 tempKey 重复: " + tempKey);
                }
                String entity = truncate(kpDraft.graphEntity().trim(), 200);
                if (!batchGraphEntities.add(entity)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "同批草案包含重复图谱实体: " + entity);
                }

                Long kpId = existingEntityMap.get(entity);
                if (kpId == null) {
                    KnowledgePointEntity kp = new KnowledgePointEntity();
                    kp.setCourseId(course.getId());
                    kp.setChapterId(chapterId);
                    kp.setName(truncate(kpDraft.title().trim(), 160));
                    kp.setGraphEntity(entity);
                    kp.setDescription(truncate(trimOrEmpty(kpDraft.summary()), 800));
                    kp.setPrerequisitesJson(null);
                    kp.setSortOrder(++kpCursor);
                    kp.setEnabled(true);
                    try {
                        points.insert(kp);
                    } catch (DuplicateKeyException dup) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "同一课程下已存在相同图谱实体: " + entity);
                    }
                    kpId = kp.getId();
                    kpsCreated++;
                    createdPointsByTempKey.put(tempKey, kp);
                }
                tempKeyToPointId.put(tempKey, kpId);
                orderedPointDrafts.add(kpDraft);

                if (bootstrapMapper.findSectionIdByPointId(kpId) == null) {
                    SectionInsertRow sec = new SectionInsertRow();
                    sec.setCourseId(course.getId());
                    sec.setChapterId(chapterId);
                    sec.setKnowledgePointId(kpId);
                    sec.setTitle(truncate(firstNonBlank(kpDraft.sectionTitle(), kpDraft.title()), 160));
                    sec.setObjectivesJson(json.writeValueAsString(normalizeObjectives(kpDraft)));
                    sec.setContentJson(json.writeValueAsString(normalizeContentBlocks(kpDraft)));
                    sec.setResourcesJson(json.writeValueAsString(normalizeResources(kpDraft)));
                    sec.setSortOrder(++sectionCursor);
                    bootstrapMapper.insertStudySection(sec);
                    sectionsCreated++;
                }
            }
        }

        // 第二遍回填先修拓扑 prerequisites_json（仅关联同批有效且非自身的知识点 ID）
        for (KnowledgePointDraft kpDraft : orderedPointDrafts) {
            String tempKey = kpDraft.tempKey().trim();
            KnowledgePointEntity created = createdPointsByTempKey.get(tempKey);
            if (created == null || kpDraft.prerequisitesTempKeys() == null || kpDraft.prerequisitesTempKeys().isEmpty()) {
                continue;
            }
            Set<Long> prereqIds = new LinkedHashSet<>();
            for (String pKey : kpDraft.prerequisitesTempKeys()) {
                if (pKey == null || pKey.isBlank()) continue;
                Long mapped = tempKeyToPointId.get(pKey.trim());
                if (mapped != null && !mapped.equals(created.getId())) {
                    prereqIds.add(mapped);
                }
            }
            if (!prereqIds.isEmpty()) {
                created.setPrerequisitesJson(json.writeValueAsString(List.copyOf(prereqIds)));
                points.updateById(created);
            }
        }

        // 第三步：导入全部客观题草案到 DRAFT 版本且强锁定 enabled = false
        Long versionId = null;
        String versionStatus = "NONE";
        int questionsCreated = 0;
        List<QuestionDraft> draftQuestions = request.questionDrafts() == null ? List.of() : request.questionDrafts();
        if (!draftQuestions.isEmpty()) {
            String sourceFile = truncate(trimOrEmpty(request.sourceFilename()), 255);
            String verName = firstNonBlank(
                    request.versionName(),
                    "PPT智能导入-" + LocalDateTime.now(clock).format(VERSION_TIME_FMT)
            );
            var version = new QuestionBankVersionEntity();
            version.setCourseId(course.getId());
            version.setVersionName(truncate(verName, 120));
            version.setStatus("DRAFT");
            version.setSourceFilename(sourceFile);
            version.setCreatedBy(adminUserId);
            versions.insert(version);
            versionId = version.getId();
            versionStatus = "DRAFT";

            for (QuestionDraft qDraft : draftQuestions) {
                Long pointId = tempKeyToPointId.get(qDraft.knowledgePointTempKey().trim());
                if (pointId == null) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "题目关联的知识点 tempKey 不存在: " + qDraft.knowledgePointTempKey()
                    );
                }
                int diff = qDraft.difficulty() == null ? 2 : qDraft.difficulty();
                var validationReq = new AdminPayloads.QuestionRequest(
                        course.getId(),
                        pointId,
                        qDraft.questionType().trim().toUpperCase(),
                        qDraft.stem(),
                        qDraft.options(),
                        qDraft.answer(),
                        qDraft.explanation(),
                        diff
                );
                QuestionPayloadValidator.validate(validationReq);

                QuizQuestionEntity qEntity = new QuizQuestionEntity();
                qEntity.setCourseId(course.getId());
                qEntity.setKnowledgePointId(pointId);
                qEntity.setQuestionType(validationReq.type());
                qEntity.setStem(validationReq.stem().trim());
                qEntity.setOptionsJson(json.writeValueAsString(validationReq.options().stream()
                        .map(o -> new AdminPayloads.Option(o.key(), o.text().trim())).toList()));
                qEntity.setAnswerJson(json.writeValueAsString(validationReq.answer()));
                qEntity.setExplanation(validationReq.explanation().trim());
                qEntity.setDifficulty(validationReq.difficulty());
                qEntity.setSource("PPT_PIPELINE");
                qEntity.setVersionId(versionId);
                qEntity.setEnabled(false);
                questions.insert(qEntity);
                questionsCreated++;
            }

            QuestionBankImportEntity importBatch = new QuestionBankImportEntity();
            importBatch.setVersionId(versionId);
            importBatch.setSourceFilename(sourceFile);
            importBatch.setTotalRows(draftQuestions.size());
            importBatch.setSuccessCount(questionsCreated);
            importBatch.setErrorCount(0);
            importBatch.setErrorDetailsJson("[]");
            importBatch.setCreatedBy(adminUserId);
            imports.insert(importBatch);
        }

        // 事务提交后原子失效课程目录、学情与教学看板缓存
        if (adminService != null) {
            adminService.evictCatalogCaches(course.getId());
        }

        return new PersistedCourseResult(
                course.getId(),
                course.getCode(),
                course.getName(),
                chaptersCreated,
                kpsCreated,
                sectionsCreated,
                versionId,
                versionStatus,
                questionsCreated
        );
    }

    private CourseEntity resolveOrCreateCourse(String mode, ImportCourseRequest request) {
        if ("ATTACH_EXISTING".equals(mode)) {
            if (request.existingCourseId() == null || request.existingCourseId() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "追加入库模式必须提供有效的 existingCourseId");
            }
            CourseEntity existing = courses.selectById(request.existingCourseId());
            if (existing == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "目标课程不存在");
            }
            if (!Boolean.TRUE.equals(existing.getEnabled())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "目标课程已停用，请先启用后再导入内容");
            }
            if (!Integer.valueOf(CONTROLLED_SPACE_ID).equals(existing.getGraphSpaceId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "目标课程未绑定图空间 3，禁止向非受控图空间写入");
            }
            return existing;
        }

        String code = trimOrNull(request.courseCode());
        String title = trimOrNull(request.courseTitle());
        if (code == null || title == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "新建课程必须提供有效的课程代码与课程名称");
        }
        String term = firstNonBlank(request.term(), "2026 秋季");
        String desc = firstNonBlank(request.description(), "由管理端 PPT 智能建课流水线构建的课程：" + title);
        long dupCount = courses.selectCount(new QueryWrapper<CourseEntity>()
                .eq("code", code)
                .eq("term", term));
        if (dupCount > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "相同课程代码与学期已存在");
        }

        CourseEntity row = new CourseEntity();
        row.setCode(truncate(code, 40));
        row.setName(truncate(title, 120));
        row.setTerm(truncate(term, 40));
        row.setDescription(truncate(desc, 500));
        row.setGraphSpaceId(CONTROLLED_SPACE_ID);
        row.setEnabled(true);
        try {
            courses.insert(row);
        } catch (DuplicateKeyException dup) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "相同课程代码与学期已存在");
        }
        return row;
    }

    private void ensureDashboardConfig(Long courseId) {
        if (bootstrapMapper.countDashboardConfig(courseId) == 0) {
            bootstrapMapper.insertDashboardConfig(courseId);
        }
    }

    private void evictAffectedEntityCaches(List<String> affectedEntities) {
        if (cache == null || affectedEntities == null || affectedEntities.isEmpty()) {
            return;
        }
        for (String entity : affectedEntities) {
            if (entity == null || entity.isBlank()) continue;
            cache.delete(RedisKeys.graphEntity(CONTROLLED_SPACE_ID, entity.trim()));
        }
    }

    private static List<String> normalizeObjectives(KnowledgePointDraft kp) {
        if (kp.objectives() != null && !kp.objectives().isEmpty()) {
            List<String> cleaned = kp.objectives().stream()
                    .map(AdminPptImportService::trimOrNull)
                    .filter(java.util.Objects::nonNull)
                    .toList();
            if (!cleaned.isEmpty()) return cleaned;
        }
        return List.of("理解「" + kp.title().trim() + "」的核心定义与工程场景", "结合图谱关联梳理先修与后继概念");
    }

    private static List<Map<String, Object>> normalizeContentBlocks(KnowledgePointDraft kp) {
        if (kp.contentBlocks() != null && !kp.contentBlocks().isEmpty()) {
            List<Map<String, Object>> blocks = new ArrayList<>();
            for (ContentBlockDraft b : kp.contentBlocks()) {
                if (b == null) continue;
                List<String> paras = b.paragraphs() == null ? List.of() : b.paragraphs().stream()
                        .map(AdminPptImportService::trimOrNull)
                        .filter(java.util.Objects::nonNull)
                        .toList();
                if (!paras.isEmpty()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("heading", firstNonBlank(b.heading(), kp.title().trim()));
                    item.put("paragraphs", paras);
                    blocks.add(item);
                }
            }
            if (!blocks.isEmpty()) return blocks;
        }
        String fallbackPara = firstNonBlank(kp.summary(), "结合课件与知识图谱梳理解析「" + kp.title().trim() + "」的核心要点。");
        Map<String, Object> fallback = new LinkedHashMap<>();
        fallback.put("heading", "核心概念精要");
        fallback.put("paragraphs", List.of(fallbackPara));
        return List.of(fallback);
    }

    private static List<Map<String, String>> normalizeResources(KnowledgePointDraft kp) {
        if (kp.resources() == null || kp.resources().isEmpty()) {
            return List.of();
        }
        List<Map<String, String>> list = new ArrayList<>();
        for (ResourceDraft r : kp.resources()) {
            if (r == null) continue;
            String title = trimOrNull(r.title());
            if (title == null) continue;
            Map<String, String> item = new LinkedHashMap<>();
            item.put("title", title);
            item.put("url", trimOrEmpty(r.url()));
            item.put("description", trimOrEmpty(r.description()));
            list.add(item);
        }
        return list;
    }

    private static String trimOrEmpty(String v) {
        return v == null ? "" : v.trim();
    }

    private static String trimOrNull(String v) {
        if (v == null) return null;
        String trimmed = v.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String firstNonBlank(String primary, String fallback) {
        String p = trimOrNull(primary);
        return p != null ? p : trimOrEmpty(fallback);
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) return value;
        return value.substring(0, maxLen);
    }
}
