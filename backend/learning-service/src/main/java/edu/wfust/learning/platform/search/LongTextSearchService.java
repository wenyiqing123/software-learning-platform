package edu.wfust.learning.platform.search;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 长文本全文检索核心服务：MySQL 主存为真源，优先查询 Elasticsearch，离线或未启用时自动降级回 MySQL。
 */
@Service
public class LongTextSearchService {
    private static final Logger log = LoggerFactory.getLogger(LongTextSearchService.class);
    private static final int MAX_QUERY_LENGTH = 120;
    private static final int BULK_BATCH_SIZE = 200;
    private static final Duration RECONCILE_LOCK_TTL = Duration.ofSeconds(60);
    private static final long RECONCILE_INITIAL_LOOKBACK_MINUTES = 15L;
    private static final long RECONCILE_OVERLAP_SECONDS = 5L;

    private final ElasticsearchProperties properties;
    private final ElasticsearchRestClient esClient;
    private final LongTextSearchMapper mapper;
    private final ObjectMapper json;
    private RedisCacheClient cache;
    private Clock clock = Clock.systemDefaultZone();
    private final AtomicReference<LocalDateTime> lastReconciledAt = new AtomicReference<>(null);

    public LongTextSearchService(
            ElasticsearchProperties properties,
            ElasticsearchRestClient esClient,
            LongTextSearchMapper mapper,
            ObjectMapper json
    ) {
        this.properties = properties;
        this.esClient = esClient;
        this.mapper = mapper;
        this.json = json;
    }

    @Autowired(required = false)
    void setCache(RedisCacheClient cache) {
        this.cache = cache;
    }

    void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    public SearchModels.FullTextSearchResponse search(long userId, boolean isAdmin, String rawQuery, String typeFilterRaw, int rawLimit) {
        String query = normalizeQuery(rawQuery);
        if (query.isEmpty()) {
            String activeEngine = properties.isEnabled() ? SearchModels.ENGINE_ELASTICSEARCH : SearchModels.ENGINE_MYSQL_FALLBACK;
            return new SearchModels.FullTextSearchResponse("", activeEngine, 0L, 0L, List.of());
        }
        int limit = Math.max(1, Math.min(30, rawLimit <= 0 ? 10 : rawLimit));
        SearchModels.DocType typeFilter = SearchModels.DocType.parseOptional(typeFilterRaw);

        if (properties.isEnabled()) {
            try {
                return esClient.search(userId, isAdmin, query, typeFilter, limit);
            } catch (RuntimeException ex) {
                log.warn("Elasticsearch search unavailable, falling back to MySQL: {}", ex.getMessage());
            }
        }
        return searchFallbackMysql(userId, isAdmin, query, typeFilter, limit);
    }

    public SearchModels.SearchIndexStatus status() {
        String idx = properties.getIndexName() == null ? "slp_longtext_v1" : properties.getIndexName().trim();
        String analyzer = properties.getAnalyzer() == null ? "slp_cn_analyzer" : properties.getAnalyzer().trim();
        if (!properties.isEnabled()) {
            return new SearchModels.SearchIndexStatus(
                    false, false, SearchModels.ENGINE_MYSQL_FALLBACK,
                    idx, analyzer, "", "", 0L,
                    "当前未启用 Elasticsearch，全文检索自动使用 MySQL 兜底；可在 .env.local 设置 ELASTICSEARCH_ENABLED=true 启用。",
                    Instant.now()
            );
        }
        String circuit = esClient.circuitState();
        try {
            if (esClient.isCircuitOpen()) {
                return new SearchModels.SearchIndexStatus(
                        true, false, SearchModels.ENGINE_MYSQL_FALLBACK,
                        idx, analyzer, "", "", 0L,
                        "Elasticsearch 熔断保护已开启（状态：" + circuit + "），全文检索正快速降级至 MySQL 兜底。",
                        Instant.now(clock)
                );
            }
            boolean healthy = esClient.isHealthy();
            if (!healthy) {
                return new SearchModels.SearchIndexStatus(
                        true, false, SearchModels.ENGINE_MYSQL_FALLBACK,
                        idx, analyzer, "", "", 0L,
                        "Elasticsearch 服务暂不可达（熔断状态：" + circuit + "），已自动降级至 MySQL 兜底检索。",
                        Instant.now(clock)
                );
            }
            SearchModels.ClusterInfo info = esClient.fetchClusterInfo();
            long count = esClient.countDocuments();
            return new SearchModels.SearchIndexStatus(
                    true, true, SearchModels.ENGINE_ELASTICSEARCH,
                    idx, analyzer, info.clusterName(), info.version(), count,
                    "Elasticsearch 运行正常（熔断状态：" + circuit + "），当前已索引 " + count + " 篇长文本。",
                    Instant.now(clock)
            );
        } catch (RuntimeException ex) {
            return new SearchModels.SearchIndexStatus(
                    true, false, SearchModels.ENGINE_MYSQL_FALLBACK,
                    idx, analyzer, "", "", 0L,
                    "连接 Elasticsearch 失败（熔断状态：" + circuit + "，已降级 MySQL）：" + ex.getMessage(),
                    Instant.now(clock)
            );
        }
    }

    public SearchModels.ReindexResult reindexAll() {
        long startNs = System.nanoTime();
        String idx = properties.getIndexName() == null ? "slp_longtext_v1" : properties.getIndexName().trim();
        if (!properties.isEnabled()) {
            return new SearchModels.ReindexResult(
                    false, SearchModels.ENGINE_MYSQL_FALLBACK, idx, 0L, 0L, Map.of(),
                    "当前 ELASTICSEARCH_ENABLED=false，请先在 .env.local 启用 Elasticsearch 后再重建索引。"
            );
        }
        esClient.ensureIndex();

        List<SearchModels.LongTextDocument> allDocs = new ArrayList<>();
        Map<String, Long> counts = new LinkedHashMap<>();

        List<SearchModels.LongTextDocument> sections = safeList(mapper.findAllEnabledSections()).stream().map(this::toDoc).toList();
        counts.put(SearchModels.DocType.COURSE_SECTION.name(), (long) sections.size());
        allDocs.addAll(sections);

        List<SearchModels.LongTextDocument> microLessons = safeList(mapper.findAllPublishedMicroLessons()).stream().map(this::toDoc).toList();
        counts.put(SearchModels.DocType.MICRO_LESSON.name(), (long) microLessons.size());
        allDocs.addAll(microLessons);

        List<SearchModels.LongTextDocument> notes = safeList(mapper.findAllNotes()).stream().map(this::toDoc).toList();
        counts.put(SearchModels.DocType.NOTE.name(), (long) notes.size());
        allDocs.addAll(notes);

        List<SearchModels.LongTextDocument> messages = safeList(mapper.findAllTutorMessages()).stream().map(this::toDoc).toList();
        counts.put(SearchModels.DocType.TUTOR_MESSAGE.name(), (long) messages.size());
        allDocs.addAll(messages);

        List<SearchModels.LongTextDocument> qas = safeList(mapper.findAllTeacherQa()).stream().map(this::toDoc).toList();
        counts.put(SearchModels.DocType.TEACHER_QA.name(), (long) qas.size());
        allDocs.addAll(qas);

        long totalIndexed = 0L;
        for (int i = 0; i < allDocs.size(); i += BULK_BATCH_SIZE) {
            int end = Math.min(allDocs.size(), i + BULK_BATCH_SIZE);
            totalIndexed += esClient.bulkUpsert(allDocs.subList(i, end));
        }

        long tookMs = (System.nanoTime() - startNs) / 1_000_000L;
        return new SearchModels.ReindexResult(
                true, SearchModels.ENGINE_ELASTICSEARCH, idx, totalIndexed, tookMs, counts,
                "全量重建索引完成，共同步 " + totalIndexed + " 篇文档（耗时 " + tookMs + " ms）。"
        );
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onLongTextChanged(LongTextChangedEvent event) {
        if (!properties.isEnabled() || event == null) return;
        Thread.startVirtualThread(() -> syncEventSafely(event));
    }

    /**
     * 基于 updated_at / created_at 游标的轻量定时增量对账任务（零 DDL，配合 Redis 单键互斥锁防多实例重复执行）。
     */
    @Scheduled(fixedDelayString = "${slp.elasticsearch.reconcile-interval-ms:300000}", initialDelayString = "60000")
    public int reconcileRecentChanges() {
        if (!properties.isEnabled() || !properties.isReconcileEnabled() || esClient.isCircuitOpen()) {
            return 0;
        }
        String lockOwner = UUID.randomUUID().toString();
        boolean locked = cache == null || cache.tryLock(RedisKeys.esReconcileLock(), lockOwner, RECONCILE_LOCK_TTL);
        if (!locked) {
            return 0;
        }
        try {
            LocalDateTime cycleStart = LocalDateTime.now(clock);
            LocalDateTime since = lastReconciledAt.get();
            if (since == null) {
                since = cycleStart.minusMinutes(RECONCILE_INITIAL_LOOKBACK_MINUTES);
            }
            List<SearchModels.LongTextDocument> batch = new ArrayList<>();
            for (var row : safeList(mapper.findPublishedMicroLessonsUpdatedSince(since))) {
                batch.add(toDoc(row));
            }
            for (var row : safeList(mapper.findNotesUpdatedSince(since))) {
                batch.add(toDoc(row));
            }
            for (var row : safeList(mapper.findTutorMessagesCreatedSince(since))) {
                batch.add(toDoc(row));
            }
            for (var row : safeList(mapper.findTeacherQaUpdatedSince(since))) {
                batch.add(toDoc(row));
            }
            int synced = 0;
            if (!batch.isEmpty()) {
                for (int i = 0; i < batch.size(); i += BULK_BATCH_SIZE) {
                    int end = Math.min(batch.size(), i + BULK_BATCH_SIZE);
                    synced += esClient.bulkUpsert(batch.subList(i, end));
                }
                log.info("Elasticsearch reconciliation synced {} recently changed documents (since={})", synced, since);
            }
            lastReconciledAt.set(cycleStart.minusSeconds(RECONCILE_OVERLAP_SECONDS));
            return synced;
        } catch (RuntimeException ex) {
            log.warn("Elasticsearch reconciliation skipped due to error: {}", ex.getMessage());
            return 0;
        } finally {
            if (cache != null) {
                cache.unlock(RedisKeys.esReconcileLock(), lockOwner);
            }
        }
    }

    void syncEventSafely(LongTextChangedEvent event) {
        if (!properties.isEnabled() || event == null) return;
        try {
            if (event.action() == LongTextChangedEvent.Action.DELETE) {
                esClient.deleteById(SearchModels.DocType.docId(event.docType(), event.sourceId()));
                return;
            }
            if (event.action() == LongTextChangedEvent.Action.DELETE_BY_SESSION) {
                esClient.deleteMessagesBySession(event.sourceId());
                return;
            }
            SearchModels.LongTextDocument doc = loadDocument(event.docType(), event.sourceId());
            if (doc != null) {
                esClient.upsert(doc);
            }
        } catch (RuntimeException ex) {
            log.warn("Elasticsearch incremental sync failed ({} {} #{}): {}",
                    event.action(), event.docType(), event.sourceId(), ex.getMessage());
        }
    }

    private SearchModels.LongTextDocument loadDocument(SearchModels.DocType docType, long sourceId) {
        return switch (docType) {
            case COURSE_SECTION -> {
                var row = mapper.findSectionById(sourceId);
                yield row == null ? null : toDoc(row);
            }
            case MICRO_LESSON -> {
                var row = mapper.findPublishedMicroLessonById(sourceId);
                yield row == null ? null : toDoc(row);
            }
            case NOTE -> {
                var row = mapper.findNoteById(sourceId);
                yield row == null ? null : toDoc(row);
            }
            case TUTOR_MESSAGE -> {
                var row = mapper.findTutorMessageById(sourceId);
                yield row == null ? null : toDoc(row);
            }
            case TEACHER_QA -> {
                var row = mapper.findTeacherQaById(sourceId);
                yield row == null ? null : toDoc(row);
            }
        };
    }

    private SearchModels.FullTextSearchResponse searchFallbackMysql(
            long userId,
            boolean isAdmin,
            String query,
            SearchModels.DocType typeFilter,
            int limit
    ) {
        long startNs = System.nanoTime();
        List<SearchModels.FullTextHit> collected = new ArrayList<>();

        if (typeFilter == null || typeFilter == SearchModels.DocType.COURSE_SECTION) {
            for (var row : safeList(mapper.searchSectionsFallback(query, limit))) {
                collected.add(toFallbackHit(toDoc(row), query, 3.0));
            }
        }
        if (typeFilter == null || typeFilter == SearchModels.DocType.MICRO_LESSON) {
            for (var row : safeList(mapper.searchMicroLessonsFallback(query, limit))) {
                collected.add(toFallbackHit(toDoc(row), query, 2.8));
            }
        }
        if (typeFilter == null || typeFilter == SearchModels.DocType.NOTE) {
            for (var row : safeList(mapper.searchNotesFallback(userId, query, limit))) {
                collected.add(toFallbackHit(toDoc(row), query, 2.6));
            }
        }
        if (typeFilter == null || typeFilter == SearchModels.DocType.TEACHER_QA) {
            for (var row : safeList(mapper.searchTeacherQaFallback(userId, isAdmin, query, limit))) {
                collected.add(toFallbackHit(toDoc(row), query, 2.4));
            }
        }
        if (typeFilter == null || typeFilter == SearchModels.DocType.TUTOR_MESSAGE) {
            for (var row : safeList(mapper.searchTutorMessagesFallback(userId, query, limit))) {
                collected.add(toFallbackHit(toDoc(row), query, 2.0));
            }
        }

        collected.sort(Comparator.comparingDouble(SearchModels.FullTextHit::score).reversed());
        List<SearchModels.FullTextHit> trimmed = collected.size() > limit ? collected.subList(0, limit) : collected;
        long tookMs = (System.nanoTime() - startNs) / 1_000_000L;
        return new SearchModels.FullTextSearchResponse(
                query, SearchModels.ENGINE_MYSQL_FALLBACK, collected.size(), tookMs, List.copyOf(trimmed)
        );
    }

    private SearchModels.FullTextHit toFallbackHit(SearchModels.LongTextDocument doc, String query, double baseWeight) {
        String lowerQ = query.toLowerCase();
        double score = baseWeight;
        if (doc.title() != null && doc.title().toLowerCase().contains(lowerQ)) score += 2.0;
        if (doc.tags() != null && doc.tags().toLowerCase().contains(lowerQ)) score += 1.0;
        var snippetRes = HighlightSegmentParser.buildFallbackSnippet(
                doc.body() == null || doc.body().isBlank() ? doc.title() : doc.body(), query, 120
        );
        return new SearchModels.FullTextHit(
                doc.docId(),
                doc.docType().name(),
                doc.docType().label(),
                doc.sourceId(),
                doc.title(),
                snippetRes.snippet(),
                snippetRes.segments(),
                score,
                doc.courseId(),
                doc.sectionId(),
                doc.knowledgePointId(),
                doc.sessionId(),
                doc.updatedAt()
        );
    }

    private SearchModels.LongTextDocument toDoc(LongTextSearchMapper.SectionDocRow r) {
        String body = HighlightSegmentParser.extractCourseSectionPlainText(json, r.contentJson, r.objectivesJson);
        String tags = HighlightSegmentParser.collapseWhitespace((r.courseName == null ? "" : r.courseName) + " " + (r.kpName == null ? "" : r.kpName));
        return new SearchModels.LongTextDocument(
                SearchModels.DocType.docId(SearchModels.DocType.COURSE_SECTION, r.id),
                SearchModels.DocType.COURSE_SECTION, r.id,
                SearchModels.VISIBILITY_PUBLIC, null,
                r.title == null ? "课程小节" : r.title, body, tags,
                r.courseId, r.id, r.knowledgePointId, null, ""
        );
    }

    private SearchModels.LongTextDocument toDoc(LongTextSearchMapper.MicroLessonDocRow r) {
        String body = HighlightSegmentParser.collapseWhitespace((r.summary == null ? "" : r.summary) + " " + (r.generatedText == null ? "" : r.generatedText));
        return new SearchModels.LongTextDocument(
                SearchModels.DocType.docId(SearchModels.DocType.MICRO_LESSON, r.id),
                SearchModels.DocType.MICRO_LESSON, r.id,
                SearchModels.VISIBILITY_PUBLIC, null,
                r.title == null ? "证据微课" : r.title, body, r.courseName == null ? "" : r.courseName,
                r.courseId, r.sectionId, r.knowledgePointId, null, formatTime(r.updatedAt)
        );
    }

    private SearchModels.LongTextDocument toDoc(LongTextSearchMapper.NoteDocRow r) {
        String title = r.title == null || r.title.isBlank() ? "未命名笔记" : r.title;
        String tags = HighlightSegmentParser.extractTagsText(json, r.tagsJson);
        return new SearchModels.LongTextDocument(
                SearchModels.DocType.docId(SearchModels.DocType.NOTE, r.id),
                SearchModels.DocType.NOTE, r.id,
                SearchModels.VISIBILITY_PRIVATE, r.userId,
                title, r.content == null ? "" : r.content, tags,
                null, r.sectionId, r.knowledgePointId, null, formatTime(r.updatedAt)
        );
    }

    private SearchModels.LongTextDocument toDoc(LongTextSearchMapper.TutorMessageDocRow r) {
        String title = r.sessionTitle == null || r.sessionTitle.isBlank() ? "助教会话 #" + r.sessionId : r.sessionTitle;
        return new SearchModels.LongTextDocument(
                SearchModels.DocType.docId(SearchModels.DocType.TUTOR_MESSAGE, r.id),
                SearchModels.DocType.TUTOR_MESSAGE, r.id,
                SearchModels.VISIBILITY_PRIVATE, r.userId,
                title, r.content == null ? "" : r.content, r.role == null ? "" : r.role,
                null, null, null, r.sessionId, formatTime(r.createdAt)
        );
    }

    private SearchModels.LongTextDocument toDoc(LongTextSearchMapper.TeacherQaDocRow r) {
        boolean isPublic = "RESOLVED".equalsIgnoreCase(r.status);
        String body = HighlightSegmentParser.collapseWhitespace((r.questionText == null ? "" : r.questionText) + " " + (r.teacherReply == null ? "" : r.teacherReply));
        String title = HighlightSegmentParser.truncate(HighlightSegmentParser.collapseWhitespace(r.questionText), 60);
        return new SearchModels.LongTextDocument(
                SearchModels.DocType.docId(SearchModels.DocType.TEACHER_QA, r.id),
                SearchModels.DocType.TEACHER_QA, r.id,
                isPublic ? SearchModels.VISIBILITY_PUBLIC : SearchModels.VISIBILITY_PRIVATE, r.studentId,
                title.isEmpty() ? "师生答疑 #" + r.id : title, body,
                r.knowledgePointHint == null ? "" : r.knowledgePointHint,
                null, null, null, r.sessionId, formatTime(r.updatedAt)
        );
    }

    private static String normalizeQuery(String raw) {
        if (raw == null) return "";
        String cleaned = HighlightSegmentParser.collapseWhitespace(raw);
        if (cleaned.length() > MAX_QUERY_LENGTH) {
            return cleaned.substring(0, MAX_QUERY_LENGTH);
        }
        return cleaned;
    }

    private static String formatTime(LocalDateTime dt) {
        return dt == null ? "" : dt.toString();
    }

    private static <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }
}
