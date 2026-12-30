package edu.wfust.learning.platform.tutor;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.flashcard.FlashcardService;
import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import edu.wfust.learning.platform.mapper.FlashcardMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.notes.LearningNotesMapper;
import edu.wfust.learning.platform.notes.LearningNotesService;
import edu.wfust.learning.platform.search.LongTextChangedEvent;
import edu.wfust.learning.platform.search.SearchModels;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * AI 未解决问题转交教师、管理端解答及已读状态流转服务。
 */
@Service
public class TutorUnresolvedQuestionService {
    private static final Pattern PROMPT_MARKER_PATTERN = Pattern.compile("\\[(?:EVIDENCE_SELECTION_V1|GROUNDED_ANSWER_V3|DIRECT|TRIPLES|RANKED|COMPARE)]");
    private static final Pattern CONTROL_CHAR_PATTERN = Pattern.compile("[\\p{Cntrl}]+");
    private static final int CONTROLLED_GRAPH_SPACE_ID = 3;
    private static final String DEFAULT_GRAPH_SUBJECT_NAME = "课程知识图谱";
    private static final Set<String> VALID_FILTERS = Set.of("ALL", "PENDING", "RESOLVED");
    private static final ReentrantLock[] NOTE_SEED_LOCKS = createLocks(64);

    private final JdbcTemplate db;
    private final UnresolvedQuestionNotificationBroker broker;
    private final LearningNotesService notesService;
    private final LearningNotesMapper notesMapper;
    private final FlashcardService flashcardService;
    private final FlashcardMapper flashcardMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final Clock clock;
    private final RedisCacheClient cache;
    private final TransactionTemplate txTemplate;
    private final PythonGraphClient graphClient;
    private ApplicationEventPublisher eventPublisher;

    @Autowired(required = false)
    void setEventPublisher(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    public TutorUnresolvedQuestionService(JdbcTemplate db, UnresolvedQuestionNotificationBroker broker) {
        this(db, broker, (LearningNotesService) null, (LearningNotesMapper) null,
                (FlashcardService) null, (FlashcardMapper) null, (KnowledgePointMapper) null, (Clock) null,
                (RedisCacheClient) null, (PlatformTransactionManager) null, (PythonGraphClient) null);
    }

    public TutorUnresolvedQuestionService(
            JdbcTemplate db,
            UnresolvedQuestionNotificationBroker broker,
            ObjectProvider<LearningNotesService> notesServiceProvider,
            ObjectProvider<LearningNotesMapper> notesMapperProvider,
            ObjectProvider<FlashcardService> flashcardServiceProvider,
            ObjectProvider<FlashcardMapper> flashcardMapperProvider,
            ObjectProvider<KnowledgePointMapper> knowledgePointMapperProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider
    ) {
        this(
                db,
                broker,
                notesServiceProvider,
                notesMapperProvider,
                flashcardServiceProvider,
                flashcardMapperProvider,
                knowledgePointMapperProvider,
                clockProvider,
                cacheProvider,
                txManagerProvider,
                null
        );
    }

    @Autowired
    public TutorUnresolvedQuestionService(
            JdbcTemplate db,
            UnresolvedQuestionNotificationBroker broker,
            ObjectProvider<LearningNotesService> notesServiceProvider,
            ObjectProvider<LearningNotesMapper> notesMapperProvider,
            ObjectProvider<FlashcardService> flashcardServiceProvider,
            ObjectProvider<FlashcardMapper> flashcardMapperProvider,
            ObjectProvider<KnowledgePointMapper> knowledgePointMapperProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            ObjectProvider<PythonGraphClient> graphClientProvider
    ) {
        this(
                db,
                broker,
                notesServiceProvider == null ? null : notesServiceProvider.getIfAvailable(),
                notesMapperProvider == null ? null : notesMapperProvider.getIfAvailable(),
                flashcardServiceProvider == null ? null : flashcardServiceProvider.getIfAvailable(),
                flashcardMapperProvider == null ? null : flashcardMapperProvider.getIfAvailable(),
                knowledgePointMapperProvider == null ? null : knowledgePointMapperProvider.getIfAvailable(),
                clockProvider == null ? null : clockProvider.getIfAvailable(),
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                txManagerProvider == null ? null : txManagerProvider.getIfAvailable(),
                graphClientProvider == null ? null : graphClientProvider.getIfAvailable()
        );
    }

    TutorUnresolvedQuestionService(
            JdbcTemplate db,
            UnresolvedQuestionNotificationBroker broker,
            LearningNotesService notesService,
            LearningNotesMapper notesMapper,
            FlashcardService flashcardService,
            FlashcardMapper flashcardMapper,
            KnowledgePointMapper knowledgePointMapper,
            Clock clock
    ) {
        this(db, broker, notesService, notesMapper, flashcardService, flashcardMapper, knowledgePointMapper, clock, null, null, null);
    }

    TutorUnresolvedQuestionService(
            JdbcTemplate db,
            UnresolvedQuestionNotificationBroker broker,
            LearningNotesService notesService,
            LearningNotesMapper notesMapper,
            FlashcardService flashcardService,
            FlashcardMapper flashcardMapper,
            KnowledgePointMapper knowledgePointMapper,
            Clock clock,
            RedisCacheClient cache,
            PlatformTransactionManager txManager
    ) {
        this(db, broker, notesService, notesMapper, flashcardService, flashcardMapper, knowledgePointMapper, clock, cache, txManager, null);
    }

    TutorUnresolvedQuestionService(
            JdbcTemplate db,
            UnresolvedQuestionNotificationBroker broker,
            LearningNotesService notesService,
            LearningNotesMapper notesMapper,
            FlashcardService flashcardService,
            FlashcardMapper flashcardMapper,
            KnowledgePointMapper knowledgePointMapper,
            Clock clock,
            RedisCacheClient cache,
            PlatformTransactionManager txManager,
            PythonGraphClient graphClient
    ) {
        this.db = db;
        this.broker = broker;
        this.notesService = notesService;
        this.notesMapper = notesMapper;
        this.flashcardService = flashcardService;
        this.flashcardMapper = flashcardMapper;
        this.knowledgePointMapper = knowledgePointMapper;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.cache = cache;
        this.txTemplate = txManager == null ? null : new TransactionTemplate(txManager);
        this.graphClient = graphClient;
    }

    private static ReentrantLock[] createLocks(int count) {
        ReentrantLock[] locks = new ReentrantLock[count];
        for (int i = 0; i < count; i++) {
            locks[i] = new ReentrantLock();
        }
        return locks;
    }

    private <T> T executeInTx(Supplier<T> action) {
        if (txTemplate != null) {
            return txTemplate.execute(status -> action.get());
        }
        return action.get();
    }

    public record CreateRequest(
            @NotBlank @Size(max = 2000) String questionText,
            @Positive Long sessionId,
            @Positive Long messageId,
            @Size(max = 20000) String aiFallbackAnswer,
            @Size(max = 120) String knowledgePointHint
    ) { }

    public record ReplyRequest(
            @NotBlank @Size(min = 2, max = 4000) String replyContent
    ) { }

    public record GraphTripleDraftItem(
            @NotBlank @Size(max = 200) String subject,
            @NotBlank @Size(max = 120) String predicate,
            @NotBlank @Size(max = 200) String object,
            @Size(max = 500) String evidenceQuote
    ) { }

    public record GraphUpsertRequest(
            @Size(max = 120) String subjectName,
            @NotEmpty @Size(max = 10) List<@Valid GraphTripleDraftItem> triples
    ) { }

    public record TeacherQaGraphUpsertResponse(
            long questionId,
            int spaceId,
            String sourceDocument,
            int insertedVertices,
            int insertedEdges,
            int skippedDuplicates,
            List<PythonGraphClient.FailedTripleItem> failedItems,
            List<String> affectedEntities
    ) { }

    public record UnreadCountResponse(long unreadCount) { }

    public record StudentQuestionView(
            long id,
            Long sessionId,
            Long messageId,
            String questionText,
            String aiFallbackAnswer,
            String knowledgePointHint,
            String status,
            String teacherReply,
            Long repliedBy,
            String teacherName,
            LocalDateTime repliedAt,
            boolean studentRead,
            LocalDateTime studentReadAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            boolean duplicate
    ) { }

    public record AdminQuestionView(
            long id,
            long studentId,
            String studentUsername,
            String studentDisplayName,
            Long sessionId,
            Long messageId,
            String questionText,
            String aiFallbackAnswer,
            String knowledgePointHint,
            String status,
            String teacherReply,
            Long repliedBy,
            String teacherName,
            LocalDateTime repliedAt,
            boolean studentRead,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) { }

    public record AdminQuestionListResponse(
            long pendingCount,
            long resolvedCount,
            long totalCount,
            List<AdminQuestionView> items
    ) { }

    public record MatchedTeacherAnswer(
            long referenceQuestionId,
            String matchedQuestionText,
            String teacherReply,
            String teacherName,
            String knowledgePointHint,
            LocalDateTime repliedAt,
            double similarityScore
    ) { }

    public record TriageResponse(
            String outcome,
            String notice,
            StudentQuestionView ticket,
            MatchedTeacherAnswer matchedAnswer
    ) { }

    /**
     * 方案 2 零证据分级分流：
     * 1) 校验会话归属与去重已有工单（只读阶段不开启事务）；
     * 2) 过滤寒暄/无效短输入（不进教师队列）；
     * 3) 优先匹配教师既往已解答库（脱敏复用权威回复）；
     * 4) 仍未命中则仅在最终入库阶段通过短事务提交待处理工单。
     */
    public TriageResponse triageZeroEvidence(long studentId, CreateRequest request) {
        if (request == null || request.questionText() == null || request.questionText().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "提问正文不能为空");
        }
        String questionText = request.questionText().strip();
        if (questionText.length() > 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "提问正文不能超过 2000 个字符");
        }
        Long sessionId = request.sessionId();
        if (sessionId != null) {
            Integer ownedSession = db.queryForObject(
                    "SELECT COUNT(*) FROM ai_session WHERE id = ? AND user_id = ?",
                    Integer.class, sessionId, studentId);
            if (ownedSession == null || ownedSession == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "关联的助教会话不存在");
            }
        }
        Long messageId = request.messageId();
        if (messageId != null) {
            var existingByMessage = findStudentQuestion(
                    "WHERE q.student_id = ? AND q.tutor_message_id = ? ORDER BY q.id DESC LIMIT 1",
                    true, studentId, messageId);
            if (!existingByMessage.isEmpty()) {
                return new TriageResponse("ESCALATED", "当前内容暂未查询到相关资料，已同步关联教师答疑工单。",
                        existingByMessage.getFirst(), null);
            }
        }

        if (ResolvedQuestionMatcher.isNonQuestionOrChitchat(questionText)) {
            return new TriageResponse(
                    "SKIPPED_CHITCHAT",
                    "检测到当前输入暂未包含具体的课程问题，未自动提交至教师队列；请补充课程概念或章节关键词后再试。",
                    null,
                    null);
        }

        List<ResolvedQuestionMatcher.ResolvedCandidate> resolvedPool = db.query(
                "SELECT q.id, q.question_text, q.teacher_reply, q.replied_at, q.knowledge_point_hint, " +
                        "COALESCE(NULLIF(teacher.display_name, ''), teacher.username, '任课教师') AS teacher_name " +
                        "FROM tutor_unresolved_question q " +
                        "LEFT JOIN sys_user teacher ON q.replied_by = teacher.id " +
                        "WHERE q.status = 'RESOLVED' AND q.teacher_reply IS NOT NULL AND TRIM(q.teacher_reply) <> '' " +
                        "ORDER BY q.replied_at DESC, q.id DESC LIMIT 200",
                (rs, rowNum) -> new ResolvedQuestionMatcher.ResolvedCandidate(
                        rs.getLong("id"),
                        rs.getString("question_text"),
                        rs.getString("teacher_reply"),
                        rs.getString("teacher_name"),
                        rs.getString("knowledge_point_hint"),
                        nullableTime(rs, "replied_at")
                ));
        var matched = ResolvedQuestionMatcher.findBestMatch(questionText, resolvedPool);
        if (matched.isPresent()) {
            var cand = matched.get().candidate();
            var matchView = new MatchedTeacherAnswer(
                    cand.id(),
                    cand.questionText(),
                    cand.teacherReply(),
                    cand.teacherName(),
                    cand.knowledgePointHint(),
                    cand.repliedAt(),
                    matched.get().score());
            return new TriageResponse(
                    "MATCHED_RESOLVED",
                    "已在教师答疑知识库中匹配到任课教师的既往解答。",
                    null,
                    matchView);
        }

        StudentQuestionView ticket = submit(studentId, new CreateRequest(
                questionText, sessionId, messageId, null, request.knowledgePointHint()));
        return new TriageResponse(
                "ESCALATED",
                "当前内容暂未查询到相关资料，已自动转交任课教师解答。",
                ticket,
                null);
    }

    public StudentQuestionView submit(long studentId, CreateRequest request) {
        if (request == null || request.questionText() == null || request.questionText().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "提问正文不能为空");
        }
        String questionText = request.questionText().strip();
        if (questionText.length() > 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "提问正文不能超过 2000 个字符");
        }
        Long sessionId = request.sessionId();
        if (sessionId != null) {
            Integer ownedSession = db.queryForObject(
                    "SELECT COUNT(*) FROM ai_session WHERE id = ? AND user_id = ?",
                    Integer.class, sessionId, studentId);
            if (ownedSession == null || ownedSession == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "关联的助教会话不存在");
            }
        }
        Long messageId = request.messageId();
        if (messageId != null) {
            var existingByMessage = findStudentQuestion(
                    "WHERE q.student_id = ? AND q.tutor_message_id = ? ORDER BY q.id DESC LIMIT 1",
                    true, studentId, messageId);
            if (!existingByMessage.isEmpty()) {
                return existingByMessage.getFirst();
            }
        }

        try {
            return executeInTx(() -> {
                List<Object> dedupArgs = new ArrayList<>();
                dedupArgs.add(studentId);
                dedupArgs.add(questionText);
                String sessionClause = sessionId == null ? "AND q.tutor_session_id IS NULL" : "AND q.tutor_session_id = ?";
                if (sessionId != null) {
                    dedupArgs.add(sessionId);
                }
                var existingPending = findStudentQuestion(
                        "WHERE q.student_id = ? AND q.status = 'PENDING' AND q.question_text = ? " + sessionClause + " ORDER BY q.id DESC LIMIT 1",
                        true, dedupArgs.toArray());
                if (!existingPending.isEmpty()) {
                    return existingPending.getFirst();
                }

                String fallbackAnswer = sanitizeFallbackAnswer(request.aiFallbackAnswer());
                String kpHint = sanitizeKnowledgePointHint(request.knowledgePointHint());

                GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
                db.update(connection -> {
                    var ps = connection.prepareStatement(
                            "INSERT INTO tutor_unresolved_question (student_id, tutor_session_id, tutor_message_id, question_text, ai_fallback_answer, knowledge_point_hint, status, student_read) " +
                                    "VALUES (?, ?, ?, ?, ?, ?, 'PENDING', 0)",
                            new String[]{"id"});
                    ps.setLong(1, studentId);
                    if (sessionId != null) ps.setLong(2, sessionId);
                    else ps.setNull(2, Types.BIGINT);
                    if (messageId != null) ps.setLong(3, messageId);
                    else ps.setNull(3, Types.BIGINT);
                    ps.setString(4, questionText);
                    if (fallbackAnswer != null) ps.setString(5, fallbackAnswer);
                    else ps.setNull(5, Types.VARCHAR);
                    if (kpHint != null) ps.setString(6, kpHint);
                    else ps.setNull(6, Types.VARCHAR);
                    return ps;
                }, keyHolder);

                long createdId = Objects.requireNonNull(keyHolder.getKey()).longValue();
                if (eventPublisher != null) {
                    eventPublisher.publishEvent(LongTextChangedEvent.upsert(SearchModels.DocType.TEACHER_QA, createdId));
                }
                return findStudentQuestion("WHERE q.id = ? AND q.student_id = ?", false, createdId, studentId).getFirst();
            });
        } catch (DuplicateKeyException ex) {
            if (messageId != null) {
                var concurrent = findStudentQuestion(
                        "WHERE q.student_id = ? AND q.tutor_message_id = ? ORDER BY q.id DESC LIMIT 1",
                        true, studentId, messageId);
                if (!concurrent.isEmpty()) {
                    return concurrent.getFirst();
                }
            }
            throw ex;
        }
    }

    public List<StudentQuestionView> listMine(long studentId, String statusFilter, String keyword) {
        String normalizedFilter = normalizeFilter(statusFilter);
        StringBuilder where = new StringBuilder("WHERE q.student_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(studentId);
        if (!"ALL".equals(normalizedFilter)) {
            where.append(" AND q.status = ?");
            params.add(normalizedFilter);
        }
        String trimmedKeyword = keyword == null ? "" : keyword.strip();
        if (!trimmedKeyword.isEmpty()) {
            String like = "%" + trimmedKeyword.toLowerCase(Locale.ROOT) + "%";
            where.append(" AND (LOWER(q.question_text) LIKE ? OR LOWER(COALESCE(q.knowledge_point_hint, '')) LIKE ?)");
            params.add(like);
            params.add(like);
        }
        where.append(" ORDER BY CASE WHEN q.status = 'RESOLVED' AND q.student_read = 0 THEN 0 ELSE 1 END, q.created_at DESC, q.id DESC LIMIT 100");
        return findStudentQuestion(where.toString(), false, params.toArray());
    }

    public long unreadCount(long studentId) {
        Long count = db.queryForObject(
                "SELECT COUNT(*) FROM tutor_unresolved_question WHERE student_id = ? AND status = 'RESOLVED' AND student_read = 0",
                Long.class, studentId);
        return count == null ? 0L : count;
    }

    @Transactional
    public StudentQuestionView markRead(long studentId, long questionId) {
        var rows = db.query("SELECT id, student_id, status FROM tutor_unresolved_question WHERE id = ?",
                (rs, rowNum) -> new QuestionOwnership(rs.getLong("id"), rs.getLong("student_id"), rs.getString("status")),
                questionId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的提问记录");
        }
        QuestionOwnership record = rows.getFirst();
        if (record.studentId() != studentId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权操作其他学生的提问记录");
        }
        if (!"RESOLVED".equals(record.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "教师尚未回复该提问，暂不可标记已读");
        }
        db.update(
                "UPDATE tutor_unresolved_question SET student_read = 1, student_read_at = COALESCE(student_read_at, CURRENT_TIMESTAMP), updated_at = CURRENT_TIMESTAMP WHERE id = ? AND student_id = ?",
                questionId, studentId);
        return findStudentQuestion("WHERE q.id = ? AND q.student_id = ?", false, questionId, studentId).getFirst();
    }

    public AdminQuestionListResponse adminList(String statusFilter, String keyword) {
        String normalizedFilter = normalizeFilter(statusFilter);
        var summary = db.queryForObject(
                "SELECT COALESCE(SUM(CASE WHEN status = 'PENDING' THEN 1 ELSE 0 END), 0) AS pending_cnt, " +
                        "COALESCE(SUM(CASE WHEN status = 'RESOLVED' THEN 1 ELSE 0 END), 0) AS resolved_cnt, " +
                        "COUNT(*) AS total_cnt FROM tutor_unresolved_question",
                (rs, rowNum) -> new long[]{rs.getLong("pending_cnt"), rs.getLong("resolved_cnt"), rs.getLong("total_cnt")});
        long pendingCount = summary == null ? 0L : summary[0];
        long resolvedCount = summary == null ? 0L : summary[1];
        long totalCount = summary == null ? 0L : summary[2];

        StringBuilder sql = new StringBuilder(
                "SELECT q.*, stu.username AS student_username, stu.display_name AS student_display_name, " +
                        "COALESCE(NULLIF(teacher.display_name, ''), teacher.username) AS teacher_name " +
                        "FROM tutor_unresolved_question q " +
                        "JOIN sys_user stu ON q.student_id = stu.id " +
                        "LEFT JOIN sys_user teacher ON q.replied_by = teacher.id WHERE 1 = 1");
        List<Object> params = new ArrayList<>();
        if (!"ALL".equals(normalizedFilter)) {
            sql.append(" AND q.status = ?");
            params.add(normalizedFilter);
        }
        String trimmedKeyword = keyword == null ? "" : keyword.strip();
        if (!trimmedKeyword.isEmpty()) {
            String like = "%" + trimmedKeyword.toLowerCase(Locale.ROOT) + "%";
            sql.append(" AND (LOWER(q.question_text) LIKE ? OR LOWER(COALESCE(q.knowledge_point_hint, '')) LIKE ? OR LOWER(stu.username) LIKE ? OR LOWER(stu.display_name) LIKE ?)");
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }
        sql.append(" ORDER BY CASE WHEN q.status = 'PENDING' THEN 0 ELSE 1 END, q.created_at DESC, q.id DESC LIMIT 200");
        List<AdminQuestionView> items = db.query(sql.toString(), this::mapAdminRow, params.toArray());
        return new AdminQuestionListResponse(pendingCount, resolvedCount, totalCount, items);
    }

    @Transactional
    public AdminQuestionView adminReply(long teacherId, long questionId, ReplyRequest request) {
        if (request == null || request.replyContent() == null || request.replyContent().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "教师回复内容不能为空");
        }
        String reply = request.replyContent().strip();
        if (reply.length() < 2 || reply.length() > 4000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "教师回复长度需在 2 至 4000 个字符之间");
        }

        int updated = db.update(
                "UPDATE tutor_unresolved_question SET status = 'RESOLVED', teacher_reply = ?, replied_by = ?, " +
                        "replied_at = CURRENT_TIMESTAMP, student_read = 0, student_read_at = NULL, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                reply, teacherId, questionId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的学生提问记录");
        }

        AdminQuestionView view = db.queryForObject(
                "SELECT q.*, stu.username AS student_username, stu.display_name AS student_display_name, " +
                        "COALESCE(NULLIF(teacher.display_name, ''), teacher.username) AS teacher_name " +
                        "FROM tutor_unresolved_question q " +
                        "JOIN sys_user stu ON q.student_id = stu.id " +
                        "LEFT JOIN sys_user teacher ON q.replied_by = teacher.id WHERE q.id = ?",
                this::mapAdminRow, questionId);
        if (view == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的学生提问记录");
        }

        long unread = unreadCount(view.studentId());
        var notification = new UnresolvedQuestionNotificationBroker.TeacherReplyNotification(
                view.id(),
                summarizeQuestion(view.questionText()),
                view.teacherReply(),
                view.teacherName(),
                view.repliedAt(),
                unread);
        publishAfterCommit(view.studentId(), notification);
        if (eventPublisher != null) {
            eventPublisher.publishEvent(LongTextChangedEvent.upsert(SearchModels.DocType.TEACHER_QA, questionId));
        }
        return view;
    }

    private void publishAfterCommit(long studentId, UnresolvedQuestionNotificationBroker.TeacherReplyNotification notification) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    broker.publishTeacherReply(studentId, notification);
                }
            });
            return;
        }
        broker.publishTeacherReply(studentId, notification);
    }

    private List<StudentQuestionView> findStudentQuestion(String whereAndOrder, boolean duplicate, Object... args) {
        String sql = "SELECT q.*, COALESCE(NULLIF(teacher.display_name, ''), teacher.username) AS teacher_name " +
                "FROM tutor_unresolved_question q " +
                "LEFT JOIN sys_user teacher ON q.replied_by = teacher.id " + whereAndOrder;
        return db.query(sql, (rs, rowNum) -> mapStudentRow(rs, duplicate), args);
    }

    private StudentQuestionView mapStudentRow(ResultSet rs, boolean duplicate) throws SQLException {
        return new StudentQuestionView(
                rs.getLong("id"),
                nullableLong(rs, "tutor_session_id"),
                nullableLong(rs, "tutor_message_id"),
                rs.getString("question_text"),
                rs.getString("ai_fallback_answer"),
                rs.getString("knowledge_point_hint"),
                rs.getString("status"),
                rs.getString("teacher_reply"),
                nullableLong(rs, "replied_by"),
                rs.getString("teacher_name"),
                nullableTime(rs, "replied_at"),
                rs.getInt("student_read") == 1,
                nullableTime(rs, "student_read_at"),
                nullableTime(rs, "created_at"),
                nullableTime(rs, "updated_at"),
                duplicate
        );
    }

    private AdminQuestionView mapAdminRow(ResultSet rs, int rowNum) throws SQLException {
        return new AdminQuestionView(
                rs.getLong("id"),
                rs.getLong("student_id"),
                rs.getString("student_username"),
                rs.getString("student_display_name"),
                nullableLong(rs, "tutor_session_id"),
                nullableLong(rs, "tutor_message_id"),
                rs.getString("question_text"),
                rs.getString("ai_fallback_answer"),
                rs.getString("knowledge_point_hint"),
                rs.getString("status"),
                rs.getString("teacher_reply"),
                nullableLong(rs, "replied_by"),
                rs.getString("teacher_name"),
                nullableTime(rs, "replied_at"),
                rs.getInt("student_read") == 1,
                nullableTime(rs, "created_at"),
                nullableTime(rs, "updated_at")
        );
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static LocalDateTime nullableTime(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toLocalDateTime();
    }

    private static String normalizeFilter(String raw) {
        String candidate = raw == null || raw.isBlank() ? "ALL" : raw.strip().toUpperCase(Locale.ROOT);
        if (!VALID_FILTERS.contains(candidate)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "状态筛选参数仅支持 ALL、PENDING 或 RESOLVED");
        }
        return candidate;
    }

    private static String sanitizeFallbackAnswer(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String cleaned = PROMPT_MARKER_PATTERN.matcher(raw).replaceAll("").strip();
        if (cleaned.isEmpty()) return null;
        return cleaned.length() > 4000 ? cleaned.substring(0, 4000) : cleaned;
    }

    private static String sanitizeKnowledgePointHint(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String cleaned = raw.strip();
        return cleaned.length() > 120 ? cleaned.substring(0, 120) : cleaned;
    }

    private static String summarizeQuestion(String text) {
        if (text == null) return "";
        String stripped = text.strip().replaceAll("\\s+", " ");
        return stripped.length() > 48 ? stripped.substring(0, 48) + "…" : stripped;
    }

    private record QuestionOwnership(long id, long studentId, String status) { }

    public record TeacherQaNoteSeedResponse(Long noteId, Long knowledgePointId, boolean alreadyExists, String message) { }

    public record TeacherQaFlashcardSeedResponse(Long knowledgePointId, String knowledgePointName, boolean alreadyExists, String message) { }

    public TeacherQaNoteSeedResponse toNote(long studentId, long id) {
        if (notesService == null || notesMapper == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "笔记服务暂不可用");
        }
        StudentQuestionView ticket = requireResolvedStudentTicket(studentId, id);
        String marker = "[教师答疑#" + id + "]";
        LearningNotesMapper.NoteRow fastExisting = notesMapper.findByUserAndMarker(studentId, marker);
        if (fastExisting != null) {
            return new TeacherQaNoteSeedResponse(fastExisting.getId(), fastExisting.getKnowledgePointId(), true, "该答疑笔记已存在");
        }
        KnowledgePointEntity kp = resolveKnowledgePoint(ticket.knowledgePointHint(), ticket.questionText(), ticket.teacherReply());
        ReentrantLock localLock = NOTE_SEED_LOCKS[Math.floorMod(Objects.hash(studentId, id), NOTE_SEED_LOCKS.length)];
        localLock.lock();
        String lockKey = RedisKeys.teacherQaNoteSeedLock(studentId, id);
        String lockToken = UUID.randomUUID().toString();
        boolean redisLocked = cache == null || cache.tryLock(lockKey, lockToken, Duration.ofSeconds(5));
        try {
            if (!redisLocked) {
                LearningNotesMapper.NoteRow concurrent = notesMapper.findByUserAndMarker(studentId, marker);
                if (concurrent != null) {
                    return new TeacherQaNoteSeedResponse(concurrent.getId(), concurrent.getKnowledgePointId(), true, "该答疑笔记已存在");
                }
                throw new ResponseStatusException(HttpStatus.CONFLICT, "正在保存答疑笔记，请勿重复点击");
            }
            return executeInTx(() -> {
                LearningNotesMapper.NoteRow existing = notesMapper.findByUserAndMarker(studentId, marker);
                if (existing != null) {
                    return new TeacherQaNoteSeedResponse(existing.getId(), existing.getKnowledgePointId(), true, "该答疑笔记已存在");
                }
                StringBuilder content = new StringBuilder();
                content.append(marker).append("\n");
                content.append("**学生提问**：").append(ticket.questionText()).append("\n\n");
                content.append("**教师解答**：").append(ticket.teacherReply() == null ? "" : ticket.teacherReply()).append("\n");
                var created = notesService.create(studentId, new LearningNotesService.NoteRequest(
                        null,
                        kp.getId(),
                        "教师答疑沉淀 " + marker,
                        content.toString(),
                        List.of("教师答疑", "记忆沉淀")
                ));
                return new TeacherQaNoteSeedResponse(created.id(), kp.getId(), false, "已保存至学习笔记");
            });
        } finally {
            if (cache != null && redisLocked) {
                cache.unlock(lockKey, lockToken);
            }
            localLock.unlock();
        }
    }

    @Transactional
    public TeacherQaFlashcardSeedResponse toFlashcard(long studentId, long id) {
        if (flashcardService == null || flashcardMapper == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "闪卡服务暂不可用");
        }
        StudentQuestionView ticket = requireResolvedStudentTicket(studentId, id);
        KnowledgePointEntity kp = resolveKnowledgePoint(ticket.knowledgePointHint(), ticket.questionText(), ticket.teacherReply());
        LocalDateTime now = LocalDateTime.now(clock);
        List<FlashcardMapper.FlashcardRow> existing = flashcardMapper.findCards(studentId, null, kp.getId(), now);
        boolean alreadyInSchedule = !existing.isEmpty() && existing.getFirst().nextDueAt() != null;
        if (alreadyInSchedule) {
            return new TeacherQaFlashcardSeedResponse(kp.getId(), existing.getFirst().name(), true, "该知识点的复习闪卡已在调度队列中");
        }
        try {
            var card = flashcardService.enqueueForImmediateReview(studentId, kp.getId());
            return new TeacherQaFlashcardSeedResponse(kp.getId(), card.name(), false, "已生成复习闪卡并纳入间隔复习");
        } catch (DuplicateKeyException ignored) {
            return new TeacherQaFlashcardSeedResponse(kp.getId(), kp.getName(), true, "该知识点的复习闪卡已在调度队列中");
        }
    }

    private StudentQuestionView requireResolvedStudentTicket(long studentId, long id) {
        List<StudentQuestionView> rows = db.query("""
                SELECT q.id, q.tutor_session_id, q.tutor_message_id, q.question_text, q.ai_fallback_answer,
                       q.knowledge_point_hint, q.status, q.teacher_reply, q.replied_by,
                       u.display_name AS teacher_name, q.replied_at, q.student_read, q.student_read_at,
                       q.created_at, q.updated_at
                FROM tutor_unresolved_question q
                LEFT JOIN sys_user u ON u.id = q.replied_by
                WHERE q.id = ? AND q.student_id = ?
                """, (rs, idx) -> mapStudentRow(rs, false), id, studentId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "答疑工单不存在");
        }
        StudentQuestionView ticket = rows.getFirst();
        if (!"RESOLVED".equals(ticket.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "教师尚未解答该工单，暂无法沉淀");
        }
        return ticket;
    }

    private KnowledgePointEntity resolveKnowledgePoint(String hint, String questionText, String teacherReply) {
        if (knowledgePointMapper == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "知识点服务暂不可用");
        }
        List<KnowledgePointEntity> points = knowledgePointMapper.selectList(
                new QueryWrapper<KnowledgePointEntity>()
                        .eq("enabled", true)
                        .inSql("course_id", "SELECT id FROM course WHERE enabled = 1")
                        .orderByAsc("id")
        );
        if (points == null || points.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前没有可用的启用知识点");
        }
        List<SignalCandidate> signals = new ArrayList<>();
        if (hint != null && !hint.isBlank()) signals.add(new SignalCandidate(hint.strip(), true));
        if (questionText != null && !questionText.isBlank()) signals.add(new SignalCandidate(questionText.strip(), false));
        if (teacherReply != null && !teacherReply.isBlank()) signals.add(new SignalCandidate(teacherReply.strip(), false));

        for (SignalCandidate signal : signals) {
            String raw = signal.text();
            String lower = raw.toLowerCase(Locale.ROOT);
            for (KnowledgePointEntity kp : points) {
                if ((kp.getName() != null && kp.getName().equalsIgnoreCase(raw))
                        || (kp.getGraphEntity() != null && kp.getGraphEntity().equalsIgnoreCase(raw))) {
                    return kp;
                }
            }
            KnowledgePointEntity best = null;
            int bestLen = -1;
            for (KnowledgePointEntity kp : points) {
                String nameLower = kp.getName() == null ? "" : kp.getName().trim().toLowerCase(Locale.ROOT);
                String graphLower = kp.getGraphEntity() == null ? "" : kp.getGraphEntity().trim().toLowerCase(Locale.ROOT);
                boolean matchedName = !nameLower.isEmpty()
                        && (lower.contains(nameLower) || (signal.shortHint() && lower.length() >= 2 && nameLower.contains(lower)));
                boolean matchedGraph = !graphLower.isEmpty()
                        && (lower.contains(graphLower) || (signal.shortHint() && lower.length() >= 2 && graphLower.contains(lower)));
                if (matchedName || matchedGraph) {
                    int scoreLen = Math.max(matchedName ? nameLower.length() : 0, matchedGraph ? graphLower.length() : 0);
                    if (scoreLen > bestLen) {
                        best = kp;
                        bestLen = scoreLen;
                    }
                }
            }
            if (best != null) {
                return best;
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前答疑未能自动匹配到具体课程知识点，请前往对应知识点或章节页面手动添加");
    }

    private record SignalCandidate(String text, boolean shortHint) { }

    private record GraphUpsertTicketRow(
            long id,
            String questionText,
            String knowledgePointHint,
            String status,
            String teacherReply
    ) { }

    private record CleanedTripleDraft(
            String subject,
            String predicate,
            String object,
            String evidenceQuote
    ) { }

    /**
     * 教师已解答工单审校后受控反哺写入 Space 3 图谱（严禁包裹在 DB @Transactional / TransactionTemplate 内）。
     */
    public TeacherQaGraphUpsertResponse adminUpsertToGraph(long questionId, GraphUpsertRequest request) {
        if (request == null || request.triples() == null || request.triples().isEmpty() || request.triples().size() > 10) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请至少提交 1 条且不超过 10 条待入库三元组");
        }

        List<GraphUpsertTicketRow> rows = db.query(
                "SELECT id, question_text, knowledge_point_hint, status, teacher_reply FROM tutor_unresolved_question WHERE id = ?",
                (rs, rowNum) -> new GraphUpsertTicketRow(
                        rs.getLong("id"),
                        rs.getString("question_text"),
                        rs.getString("knowledge_point_hint"),
                        rs.getString("status"),
                        rs.getString("teacher_reply")
                ),
                questionId
        );
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应的学生提问记录");
        }
        GraphUpsertTicketRow ticket = rows.getFirst();
        String cleanedReply = sanitizeGraphText(ticket.teacherReply());
        if (!"RESOLVED".equals(ticket.status()) || cleanedReply.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请先提交并发布教师解答，再执行知识图谱反哺入库");
        }

        List<CleanedTripleDraft> cleanedTriples = new ArrayList<>(request.triples().size());
        Set<String> entitiesToEvict = new LinkedHashSet<>();
        for (GraphTripleDraftItem item : request.triples()) {
            if (item == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "三元组条目不能为空");
            }
            String s = sanitizeGraphText(item.subject());
            String p = sanitizeGraphText(item.predicate());
            String o = sanitizeGraphText(item.object());
            String quote = sanitizeGraphText(item.evidenceQuote());
            if (s.isEmpty() || p.isEmpty() || o.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "三元组的主语、谓词与宾语均不能为空");
            }
            if (s.length() > 200 || p.length() > 120 || o.length() > 200 || quote.length() > 500) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "三元组字段超出最大长度限制");
            }
            if (s.equalsIgnoreCase(o)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不允许写入主语与宾语相同的自环三元组: " + s);
            }
            cleanedTriples.add(new CleanedTripleDraft(s, p, o, quote));
            entitiesToEvict.add(s);
            entitiesToEvict.add(o);
        }

        if (graphClient == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "知识图谱服务暂未配置或不可用");
        }

        String effectiveSubjectName = resolveEffectiveGraphSubjectName(
                request.subjectName(),
                ticket.knowledgePointHint(),
                ticket.questionText(),
                cleanedReply
        );
        String sourceDocument = RedisKeys.teacherQaSourceDocument(questionId);
        String cleanedHint = sanitizeGraphText(ticket.knowledgePointHint());
        String section = !cleanedHint.isEmpty() ? cleanedHint : summarizeQuestion(ticket.questionText());
        String defaultEvidence = cleanedReply.length() > 180 ? cleanedReply.substring(0, 180) : cleanedReply;

        List<PythonGraphClient.TripleUpsertItem> items = cleanedTriples.stream()
                .map(t -> new PythonGraphClient.TripleUpsertItem(
                        t.subject(),
                        t.predicate(),
                        t.object(),
                        sourceDocument,
                        section,
                        List.of(),
                        !t.evidenceQuote().isEmpty() ? t.evidenceQuote() : defaultEvidence,
                        effectiveSubjectName
                ))
                .toList();

        // 在无 DB 事务状态下执行外部 HTTP 图谱增量写入
        PythonGraphClient.TriplesUpsertResponse res = graphClient.upsertTriples(
                CONTROLLED_GRAPH_SPACE_ID,
                effectiveSubjectName,
                items
        );

        List<PythonGraphClient.FailedTripleItem> failedItems =
                res.failedItems() == null ? List.of() : List.copyOf(res.failedItems());
        List<String> affectedEntities =
                res.affectedEntities() == null ? List.of() : List.copyOf(res.affectedEntities());

        if (cache != null) {
            for (String affected : affectedEntities) {
                String cleanAffected = sanitizeGraphText(affected);
                if (!cleanAffected.isEmpty()) {
                    entitiesToEvict.add(cleanAffected);
                }
            }
            for (String entity : entitiesToEvict) {
                cache.delete(RedisKeys.graphEntity(CONTROLLED_GRAPH_SPACE_ID, entity));
            }
        }

        return new TeacherQaGraphUpsertResponse(
                questionId,
                CONTROLLED_GRAPH_SPACE_ID,
                sourceDocument,
                res.insertedVertices(),
                res.insertedEdges(),
                res.skippedDuplicates(),
                failedItems,
                affectedEntities
        );
    }

    private String resolveEffectiveGraphSubjectName(
            String requestedSubjectName,
            String hint,
            String questionText,
            String teacherReply
    ) {
        String explicit = sanitizeGraphText(requestedSubjectName);
        if (!explicit.isEmpty()) {
            return explicit.length() > 120 ? explicit.substring(0, 120) : explicit;
        }
        try {
            record PointCourseCandidate(String pointName, String graphEntity, String courseName) { }
            List<PointCourseCandidate> candidates = db.query(
                    "SELECT kp.name AS point_name, kp.graph_entity AS graph_entity, c.name AS course_name " +
                            "FROM knowledge_point kp JOIN course c ON c.id = kp.course_id " +
                            "WHERE kp.enabled = 1 AND c.enabled = 1 ORDER BY kp.id ASC",
                    (rs, rowNum) -> new PointCourseCandidate(
                            rs.getString("point_name"),
                            rs.getString("graph_entity"),
                            rs.getString("course_name")
                    )
            );
            if (!candidates.isEmpty()) {
                List<SignalCandidate> signals = new ArrayList<>();
                if (hint != null && !hint.isBlank()) signals.add(new SignalCandidate(hint.strip(), true));
                if (questionText != null && !questionText.isBlank()) signals.add(new SignalCandidate(questionText.strip(), false));
                if (teacherReply != null && !teacherReply.isBlank()) signals.add(new SignalCandidate(teacherReply.strip(), false));

                for (SignalCandidate sig : signals) {
                    String raw = sig.text();
                    String lower = raw.toLowerCase(Locale.ROOT);
                    for (PointCourseCandidate cand : candidates) {
                        if ((cand.pointName() != null && cand.pointName().equalsIgnoreCase(raw))
                                || (cand.graphEntity() != null && cand.graphEntity().equalsIgnoreCase(raw))) {
                            String cn = sanitizeGraphText(cand.courseName());
                            if (!cn.isEmpty()) return cn;
                        }
                    }
                    PointCourseCandidate best = null;
                    int bestLen = -1;
                    for (PointCourseCandidate cand : candidates) {
                        String nameLower = cand.pointName() == null ? "" : cand.pointName().trim().toLowerCase(Locale.ROOT);
                        String graphLower = cand.graphEntity() == null ? "" : cand.graphEntity().trim().toLowerCase(Locale.ROOT);
                        boolean matchedName = !nameLower.isEmpty()
                                && (lower.contains(nameLower) || (sig.shortHint() && lower.length() >= 2 && nameLower.contains(lower)));
                        boolean matchedGraph = !graphLower.isEmpty()
                                && (lower.contains(graphLower) || (sig.shortHint() && lower.length() >= 2 && graphLower.contains(lower)));
                        if (matchedName || matchedGraph) {
                            int scoreLen = Math.max(matchedName ? nameLower.length() : 0, matchedGraph ? graphLower.length() : 0);
                            if (scoreLen > bestLen) {
                                best = cand;
                                bestLen = scoreLen;
                            }
                        }
                    }
                    if (best != null) {
                        String cn = sanitizeGraphText(best.courseName());
                        if (!cn.isEmpty()) return cn;
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // 知识点或课程表未就绪时平滑回退默认图谱学科名
        }
        return DEFAULT_GRAPH_SUBJECT_NAME;
    }

    private static String sanitizeGraphText(String raw) {
        if (raw == null) {
            return "";
        }
        return CONTROL_CHAR_PATTERN.matcher(raw).replaceAll(" ").replaceAll("\\s+", " ").strip();
    }
}
