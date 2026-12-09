package edu.wfust.learning.platform.questionbank;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.admin.AdminPayloads;
import edu.wfust.learning.platform.admin.QuestionPayloadValidator;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.QuestionBankImportEntity;
import edu.wfust.learning.platform.entity.QuestionBankVersionEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.QuestionBankImportMapper;
import edu.wfust.learning.platform.mapper.QuestionBankVersionMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class QuestionBankService {
    private final CourseMapper courses;
    private final KnowledgePointMapper points;
    private final QuizQuestionMapper questions;
    private final QuestionBankVersionMapper versions;
    private final QuestionBankImportMapper imports;
    private final ObjectMapper json;
    private final Clock clock;
    private final RedisCacheClient cache;

    public QuestionBankService(CourseMapper courses, KnowledgePointMapper points, QuizQuestionMapper questions,
                               QuestionBankVersionMapper versions, QuestionBankImportMapper imports,
                               ObjectMapper json, Clock clock) {
        this(courses, points, questions, versions, imports, json, clock, (RedisCacheClient) null);
    }

    QuestionBankService(CourseMapper courses, KnowledgePointMapper points, QuizQuestionMapper questions,
                        QuestionBankVersionMapper versions, QuestionBankImportMapper imports,
                        ObjectMapper json, Clock clock, RedisCacheClient cache) {
        this.courses = courses;
        this.points = points;
        this.questions = questions;
        this.versions = versions;
        this.imports = imports;
        this.json = json;
        this.clock = clock;
        this.cache = cache;
    }

    @Autowired
    public QuestionBankService(CourseMapper courses, KnowledgePointMapper points, QuizQuestionMapper questions,
                               QuestionBankVersionMapper versions, QuestionBankImportMapper imports,
                               ObjectMapper json, Clock clock,
                               ObjectProvider<RedisCacheClient> cacheProvider) {
        this(courses, points, questions, versions, imports, json, clock,
                cacheProvider == null ? null : cacheProvider.getIfAvailable());
    }

    public List<VersionView> listVersions(Long courseId) {
        if (courseId != null) course(courseId);
        var query = new QueryWrapper<QuestionBankVersionEntity>().orderByDesc("id");
        if (courseId != null) query.eq("course_id", courseId);
        List<QuestionBankVersionEntity> rows = versions.selectList(query);
        if (rows == null || rows.isEmpty()) return List.of();

        Set<Long> courseIds = rows.stream()
                .map(QuestionBankVersionEntity::getCourseId)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, CourseEntity> courseMap = loadCoursesByIds(courseIds);

        List<Long> versionIds = rows.stream()
                .map(QuestionBankVersionEntity::getId)
                .filter(java.util.Objects::nonNull)
                .toList();
        Map<Long, Long> countMap = loadQuestionCountsByVersions(versionIds);

        return rows.stream()
                .map(row -> viewWithPreloaded(row, courseMap, countMap))
                .toList();
    }

    public List<QuestionPreviewView> listVersionQuestions(Long versionId) {
        version(versionId);
        var rows = questions.selectList(new QueryWrapper<QuizQuestionEntity>()
                .eq("version_id", versionId).orderByAsc("id"));
        if (rows == null) return List.of();
        return rows.stream().map(row -> new QuestionPreviewView(
                row.getId(), row.getCourseId(), row.getKnowledgePointId(), row.getQuestionType(),
                row.getStem(), readJson(row.getOptionsJson(), new TypeReference<>() { }),
                readJson(row.getAnswerJson(), new TypeReference<>() { }),
                row.getExplanation(), row.getDifficulty(), row.getEnabled()
        )).toList();
    }

    @Transactional
    public VersionView createVersion(Long userId, CreateVersionRequest request) {
        if (request == null || request.courseId() == null || request.courseId() <= 0) {
            throw bad("请选择所属课程");
        }
        CourseEntity course = course(request.courseId());
        if (!Boolean.TRUE.equals(course.getEnabled())) throw bad("请先启用所属课程");
        if (request.versionName() == null || request.versionName().isBlank() || request.versionName().trim().length() > 120) {
            throw bad("版本名称不能为空或过长");
        }
        var row = new QuestionBankVersionEntity();
        row.setCourseId(request.courseId());
        row.setVersionName(request.versionName().trim());
        row.setStatus("DRAFT");
        row.setSourceFilename(request.sourceFilename() == null ? "" : request.sourceFilename().trim());
        row.setCreatedBy(userId);
        versions.insert(row);
        return view(row);
    }

    @Transactional
    public ImportResult importQuestions(Long versionId, Long userId, ImportRequest request) {
        QuestionBankVersionEntity version = version(versionId);
        if (!"DRAFT".equals(version.getStatus())) throw bad("只有草稿版本可以导入题目");
        if (request == null || request.questions() == null || request.questions().isEmpty()) {
            throw bad("导入题目不能为空");
        }
        CourseEntity course = course(version.getCourseId());
        if (!Boolean.TRUE.equals(course.getEnabled())) throw bad("请先启用所属课程");

        Set<Long> pointIds = new LinkedHashSet<>();
        for (ImportRow row : request.questions()) {
            if (row != null && row.knowledgePointId() != null) {
                pointIds.add(row.knowledgePointId());
            }
        }
        Map<Long, KnowledgePointEntity> pointCache = loadPointsByIds(pointIds);

        List<ImportError> errors = new ArrayList<>();
        int success = 0;
        for (int index = 0; index < request.questions().size(); index++) {
            ImportRow row = request.questions().get(index);
            try {
                validateRow(version, course, row, pointCache);
                QuizQuestionEntity question = toQuestion(version, row);
                questions.insert(question);
                success++;
            } catch (RuntimeException exception) {
                errors.add(new ImportError(index + 1, reason(exception)));
            }
        }

        var batch = new QuestionBankImportEntity();
        batch.setVersionId(versionId);
        batch.setSourceFilename(version.getSourceFilename() == null ? "" : version.getSourceFilename());
        batch.setTotalRows(request.questions().size());
        batch.setSuccessCount(success);
        batch.setErrorCount(errors.size());
        batch.setErrorDetailsJson(writeJson(errors));
        batch.setCreatedBy(userId);
        imports.insert(batch);
        return new ImportResult(batch.getId(), versionId, request.questions().size(), success, errors.size(), errors);
    }

    @Transactional
    public VersionView publishVersion(Long versionId) {
        QuestionBankVersionEntity current = version(versionId);
        if (!"DRAFT".equals(current.getStatus())) throw bad("只有草稿版本可以发布");
        if (versions.countQuestions(versionId) <= 0) throw bad("版本中没有可发布的合法题目");

        List<QuestionBankVersionEntity> oldVersions = versions.findPublishedByCourse(current.getCourseId(), versionId);
        versions.archivePublished(current.getCourseId(), versionId);
        for (QuestionBankVersionEntity old : oldVersions) {
            questions.disableVersionQuestions(old.getId());
        }
        questions.enableVersionQuestions(versionId);
        LocalDateTime publishedAt = LocalDateTime.now(clock);
        versions.markPublished(versionId, publishedAt);
        current.setStatus("PUBLISHED");
        current.setPublishedAt(publishedAt);
        if (cache != null) {
            final Long courseId = current.getCourseId();
            cache.runAfterCommit(() -> {
                cache.bumpVersion(RedisKeys.catalogVersion());
                cache.bumpVersion(RedisKeys.teachingDashboardVersion());
                if (courseId != null) {
                    cache.bumpVersion(RedisKeys.teachingDashboardVersion(courseId));
                }
            });
        }
        return view(current);
    }

    private void validateRow(QuestionBankVersionEntity version, CourseEntity course, ImportRow row,
                             Map<Long, KnowledgePointEntity> pointCache) {
        if (row == null) throw bad("题目行不能为空");
        if (!version.getCourseId().equals(row.courseId())) throw bad("题目课程必须与版本所属课程一致");
        var request = new AdminPayloads.QuestionRequest(row.courseId(), row.knowledgePointId(), row.type(), row.stem(),
            row.options(), row.answer(), row.explanation(), row.difficulty());
        QuestionPayloadValidator.validate(request);
        KnowledgePointEntity point = null;
        if (pointCache != null && row.knowledgePointId() != null) {
            if (pointCache.containsKey(row.knowledgePointId())) {
                point = pointCache.get(row.knowledgePointId());
            } else {
                point = points.selectById(row.knowledgePointId());
                if (point != null) {
                    pointCache.put(row.knowledgePointId(), point);
                }
            }
        } else {
            point = points.selectById(row.knowledgePointId());
        }
        if (point == null || !version.getCourseId().equals(point.getCourseId()) || !Boolean.TRUE.equals(point.getEnabled())) {
            throw bad("知识点必须属于同一课程且处于启用状态");
        }
        if (!Boolean.TRUE.equals(course.getEnabled())) throw bad("请先启用所属课程");
    }

    private QuizQuestionEntity toQuestion(QuestionBankVersionEntity version, ImportRow row) {
        var question = new QuizQuestionEntity();
        question.setCourseId(version.getCourseId());
        question.setKnowledgePointId(row.knowledgePointId());
        question.setQuestionType(row.type());
        question.setStem(row.stem().trim());
        question.setOptionsJson(writeJson(row.options().stream()
            .map(option -> new AdminPayloads.Option(option.key(), option.text().trim())).toList()));
        question.setAnswerJson(writeJson(row.answer()));
        question.setExplanation(row.explanation().trim());
        question.setDifficulty(row.difficulty());
        question.setSource("IMPORT");
        question.setVersionId(version.getId());
        question.setEnabled(false);
        return question;
    }

    private VersionView view(QuestionBankVersionEntity row) {
        CourseEntity course = courses.selectById(row.getCourseId());
        return new VersionView(row.getId(), row.getCourseId(), course == null ? "" : course.getName(), row.getVersionName(),
            row.getStatus(), row.getSourceFilename(), row.getCreatedBy(), row.getCreatedAt(), row.getPublishedAt(),
            versions.countQuestions(row.getId()));
    }

    private VersionView viewWithPreloaded(QuestionBankVersionEntity row, Map<Long, CourseEntity> courseMap,
                                          Map<Long, Long> countMap) {
        CourseEntity course = courseMap.get(row.getCourseId());
        if (course == null && row.getCourseId() != null) {
            course = courses.selectById(row.getCourseId());
            if (course != null) courseMap.put(row.getCourseId(), course);
        }
        long cnt = countMap.containsKey(row.getId()) ? countMap.get(row.getId()) : versions.countQuestions(row.getId());
        return new VersionView(row.getId(), row.getCourseId(), course == null ? "" : course.getName(), row.getVersionName(),
            row.getStatus(), row.getSourceFilename(), row.getCreatedBy(), row.getCreatedAt(), row.getPublishedAt(), cnt);
    }

    private Map<Long, CourseEntity> loadCoursesByIds(Set<Long> ids) {
        Map<Long, CourseEntity> map = new HashMap<>();
        if (ids.isEmpty()) return map;
        List<CourseEntity> list = courses.selectByIds(ids);
        if (list != null) {
            for (CourseEntity c : list) {
                if (c != null && c.getId() != null) map.put(c.getId(), c);
            }
        }
        return map;
    }

    private Map<Long, KnowledgePointEntity> loadPointsByIds(Set<Long> ids) {
        Map<Long, KnowledgePointEntity> map = new HashMap<>();
        if (ids.isEmpty()) return map;
        List<KnowledgePointEntity> list = points.selectByIds(ids);
        if (list != null) {
            for (KnowledgePointEntity p : list) {
                if (p != null && p.getId() != null) map.put(p.getId(), p);
            }
        }
        return map;
    }

    private Map<Long, Long> loadQuestionCountsByVersions(List<Long> versionIds) {
        Map<Long, Long> map = new HashMap<>();
        if (versionIds.isEmpty()) return map;
        List<QuestionBankVersionMapper.VersionQuestionCount> counts = versions.countQuestionsByVersions(versionIds);
        if (counts != null && !counts.isEmpty()) {
            for (Long id : versionIds) {
                map.put(id, 0L);
            }
            for (var item : counts) {
                if (item != null && item.versionId() != null) {
                    map.put(item.versionId(), item.cnt() == null ? 0L : item.cnt());
                }
            }
        }
        return map;
    }

    private CourseEntity course(Long id) {
        CourseEntity row = id == null ? null : courses.selectById(id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "课程不存在");
        return row;
    }

    private QuestionBankVersionEntity version(Long id) {
        QuestionBankVersionEntity row = id == null ? null : versions.selectById(id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "题库版本不存在");
        return row;
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private String reason(RuntimeException exception) {
        if (exception instanceof ResponseStatusException status && status.getReason() != null) return status.getReason();
        return exception.getMessage() == null || exception.getMessage().isBlank() ? "题目数据无效" : exception.getMessage();
    }

    private String writeJson(Object value) {
        try { return json.writeValueAsString(value); }
        catch (RuntimeException exception) { throw new IllegalStateException("无法保存导入数据", exception); }
    }

    private <T> T readJson(String raw, TypeReference<T> type) {
        if (raw == null || raw.isBlank()) {
            try { return json.readValue("[]", type); }
            catch (RuntimeException ignored) { throw new IllegalStateException("题目 JSON 数据无效"); }
        }
        try { return json.readValue(raw, type); }
        catch (RuntimeException exception) { throw new IllegalStateException("无法读取题目数据", exception); }
    }

    public record CreateVersionRequest(@NotNull Long courseId, @NotBlank @Size(max = 120) String versionName,
                                       @Size(max = 255) String sourceFilename) { }

    public record ImportRequest(@NotEmpty @Size(max = 1000) List<@NotNull ImportRow> questions) { }

    public record ImportRow(Long courseId, Long knowledgePointId, String type, String stem,
                            List<AdminPayloads.Option> options, List<String> answer,
                            String explanation, Integer difficulty) { }

    public record ImportError(int rowNumber, String message) { }

    public record ImportResult(Long importId, Long versionId, int totalRows, int successCount, int errorCount,
                               List<ImportError> errors) { }

    public record VersionView(Long id, Long courseId, String courseName, String versionName, String status,
                              String sourceFilename, Long createdBy, LocalDateTime createdAt, LocalDateTime publishedAt,
                              long questionCount) { }

    public record QuestionPreviewView(Long id, Long courseId, Long knowledgePointId, String type, String stem,
                                      List<AdminPayloads.Option> options, List<String> answer,
                                      String explanation, Integer difficulty, Boolean enabled) { }
}
