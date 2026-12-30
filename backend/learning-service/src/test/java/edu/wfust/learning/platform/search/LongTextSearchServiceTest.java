package edu.wfust.learning.platform.search;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LongTextSearchServiceTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void fallsBackToMysqlWithUserIsolationWhenElasticsearchFails() {
        var props = new ElasticsearchProperties();
        props.setEnabled(true);
        var esClient = mock(ElasticsearchRestClient.class);
        var mapper = mock(LongTextSearchMapper.class);

        when(esClient.search(anyLong(), anyBoolean(), anyString(), any(), anyInt()))
                .thenThrow(new IllegalStateException("Connection refused"));

        var noteRow = new LongTextSearchMapper.NoteDocRow();
        noteRow.id = 5L;
        noteRow.userId = 42L;
        noteRow.title = "边界值笔记";
        noteRow.content = "上点与离点是黑盒边界值分析的核心";
        noteRow.tagsJson = "[\"黑盒测试\"]";
        when(mapper.searchNotesFallback(42L, "边界值", 8)).thenReturn(List.of(noteRow));

        var service = new LongTextSearchService(props, esClient, mapper, json);
        var resp = service.search(42L, false, "边界值", null, 8);

        assertThat(resp.engine()).isEqualTo(SearchModels.ENGINE_MYSQL_FALLBACK);
        assertThat(resp.hits()).hasSize(1);
        assertThat(resp.hits().getFirst().docId()).isEqualTo("NOTE:5");
        assertThat(resp.hits().getFirst().segments()).anyMatch(s -> s.matched() && s.text().equals("边界值"));
        verify(mapper).searchNotesFallback(42L, "边界值", 8);
    }

    @Test
    void returnsMysqlFallbackStatusWhenDisabled() {
        var props = new ElasticsearchProperties();
        props.setEnabled(false);
        var service = new LongTextSearchService(props, mock(ElasticsearchRestClient.class), mock(LongTextSearchMapper.class), json);

        var status = service.status();
        assertThat(status.enabled()).isFalse();
        assertThat(status.healthy()).isFalse();
        assertThat(status.engine()).isEqualTo(SearchModels.ENGINE_MYSQL_FALLBACK);

        var reindex = service.reindexAll();
        assertThat(reindex.success()).isFalse();
    }

    @Test
    void reindexAllBulkUpsertsAllFiveDocumentTypes() {
        var props = new ElasticsearchProperties();
        props.setEnabled(true);
        var esClient = mock(ElasticsearchRestClient.class);
        var mapper = mock(LongTextSearchMapper.class);

        var sec = new LongTextSearchMapper.SectionDocRow();
        sec.id = 1L; sec.courseId = 3L; sec.knowledgePointId = 10L; sec.title = "需求分析";
        sec.objectivesJson = "[\"掌握目标\"]"; sec.contentJson = "[]"; sec.courseName = "软件工程";
        when(mapper.findAllEnabledSections()).thenReturn(List.of(sec));

        var ml = new LongTextSearchMapper.MicroLessonDocRow();
        ml.id = 2L; ml.courseId = 3L; ml.sectionId = 1L; ml.title = "需求微课"; ml.summary = "摘要"; ml.generatedText = "正文";
        when(mapper.findAllPublishedMicroLessons()).thenReturn(List.of(ml));

        var note = new LongTextSearchMapper.NoteDocRow();
        note.id = 3L; note.userId = 8L; note.title = "个人笔记"; note.content = "内容"; note.tagsJson = "[]";
        when(mapper.findAllNotes()).thenReturn(List.of(note));

        var msg = new LongTextSearchMapper.TutorMessageDocRow();
        msg.id = 4L; msg.sessionId = 9L; msg.userId = 8L; msg.sessionTitle = "对话"; msg.role = "ASSISTANT"; msg.content = "回复";
        when(mapper.findAllTutorMessages()).thenReturn(List.of(msg));

        var qa = new LongTextSearchMapper.TeacherQaDocRow();
        qa.id = 5L; qa.studentId = 8L; qa.questionText = "问题"; qa.teacherReply = "解答"; qa.status = "RESOLVED";
        when(mapper.findAllTeacherQa()).thenReturn(List.of(qa));

        when(esClient.bulkUpsert(any())).thenAnswer(inv -> ((List<?>) inv.getArgument(0)).size());

        var service = new LongTextSearchService(props, esClient, mapper, json);
        var result = service.reindexAll();

        assertThat(result.success()).isTrue();
        assertThat(result.totalIndexed()).isEqualTo(5L);
        assertThat(result.countsByType()).containsEntry("COURSE_SECTION", 1L)
                .containsEntry("MICRO_LESSON", 1L)
                .containsEntry("NOTE", 1L)
                .containsEntry("TUTOR_MESSAGE", 1L)
                .containsEntry("TEACHER_QA", 1L);
        verify(esClient).ensureIndex();
    }

    @Test
    void statusReportsOpenCircuitAndReconcileBulkSyncsRecentChanges() {
        var props = new ElasticsearchProperties();
        props.setEnabled(true);
        props.setReconcileEnabled(true);
        var esClient = mock(ElasticsearchRestClient.class);
        var mapper = mock(LongTextSearchMapper.class);

        when(esClient.isCircuitOpen()).thenReturn(true);
        when(esClient.circuitState()).thenReturn("OPEN");
        var service = new LongTextSearchService(props, esClient, mapper, json);
        var openStatus = service.status();
        assertThat(openStatus.healthy()).isFalse();
        assertThat(openStatus.engine()).isEqualTo(SearchModels.ENGINE_MYSQL_FALLBACK);
        assertThat(openStatus.message()).contains("OPEN");
        assertThat(service.reconcileRecentChanges()).isZero();

        // 熔断恢复后定时增量对账同步 4 类最近变更记录
        when(esClient.isCircuitOpen()).thenReturn(false);
        var note = new LongTextSearchMapper.NoteDocRow();
        note.id = 12L; note.userId = 8L; note.title = "增量笔记"; note.content = "内容"; note.tagsJson = "[]";
        when(mapper.findNotesUpdatedSince(any())).thenReturn(List.of(note));
        when(esClient.bulkUpsert(any())).thenAnswer(inv -> ((List<?>) inv.getArgument(0)).size());

        assertThat(service.reconcileRecentChanges()).isEqualTo(1);
        verify(esClient).bulkUpsert(any());
    }
}
