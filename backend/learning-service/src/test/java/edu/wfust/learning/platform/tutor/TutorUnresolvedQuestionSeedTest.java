package edu.wfust.learning.platform.tutor;

import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.flashcard.FlashcardService;
import edu.wfust.learning.platform.mapper.FlashcardMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.notes.LearningNotesMapper;
import edu.wfust.learning.platform.notes.LearningNotesService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TutorUnresolvedQuestionSeedTest {

    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-07T02:00:00Z"), ZoneId.of("Asia/Shanghai"));

    @SuppressWarnings("unchecked")
    private TutorUnresolvedQuestionService.StudentQuestionView resolvedView() {
        return new TutorUnresolvedQuestionService.StudentQuestionView(
                15L, null, null, "用例图与活动图区别？", null, "UML 用例图",
                "RESOLVED", "用例图关注功能目标，活动图关注控制流。", 2L, "张老师",
                LocalDateTime.of(2026, 12, 7, 10, 0), true, null,
                LocalDateTime.of(2026, 12, 7, 9, 0), LocalDateTime.of(2026, 12, 7, 10, 0), false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void toNoteAndToFlashcard_areIdempotentForResolvedQuestion() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        UnresolvedQuestionNotificationBroker broker = mock(UnresolvedQuestionNotificationBroker.class);
        LearningNotesService notesService = mock(LearningNotesService.class);
        LearningNotesMapper notesMapper = mock(LearningNotesMapper.class);
        FlashcardService flashcardService = mock(FlashcardService.class);
        FlashcardMapper flashcardMapper = mock(FlashcardMapper.class);
        KnowledgePointMapper kpMapper = mock(KnowledgePointMapper.class);

        when(db.query(anyString(), any(RowMapper.class), eq(15L), eq(1L))).thenReturn(List.of(resolvedView()));

        var existingNote = new LearningNotesMapper.NoteRow();
        existingNote.setId(301L);
        existingNote.setKnowledgePointId(5L);
        when(notesMapper.findByUserAndMarker(1L, "[教师答疑#15]")).thenReturn(existingNote);

        var kp = new KnowledgePointEntity();
        kp.setId(5L);
        kp.setName("UML 用例图");
        when(kpMapper.selectList(any())).thenReturn(List.of(kp));
        when(flashcardMapper.findCards(eq(1L), eq(null), eq(5L), any())).thenReturn(List.of());
        when(flashcardService.enqueueForImmediateReview(1L, 5L)).thenThrow(new DuplicateKeyException("dup"));

        TutorUnresolvedQuestionService service = new TutorUnresolvedQuestionService(
                db, broker, notesService, notesMapper, flashcardService, flashcardMapper, kpMapper, fixedClock);

        var noteRes = service.toNote(1L, 15L);
        assertThat(noteRes.alreadyExists()).isTrue();
        assertThat(noteRes.noteId()).isEqualTo(301L);

        var fcRes = service.toFlashcard(1L, 15L);
        assertThat(fcRes.alreadyExists()).isTrue();
        assertThat(fcRes.knowledgePointId()).isEqualTo(5L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void toNote_rejectsPendingTicketWithConflict() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        var pending = new TutorUnresolvedQuestionService.StudentQuestionView(
                16L, null, null, "待解答问题", null, null, "PENDING",
                null, null, null, null, false, null, null, null, false);
        when(db.query(anyString(), any(RowMapper.class), eq(16L), eq(1L))).thenReturn(List.of(pending));

        TutorUnresolvedQuestionService service = new TutorUnresolvedQuestionService(
                db, mock(UnresolvedQuestionNotificationBroker.class), mock(LearningNotesService.class),
                mock(LearningNotesMapper.class), mock(FlashcardService.class), mock(FlashcardMapper.class),
                mock(KnowledgePointMapper.class), fixedClock);

        assertThatThrownBy(() -> service.toNote(1L, 16L))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    @SuppressWarnings("unchecked")
    void toFlashcard_rejectsAmbiguousUnmatchedQuestionInsteadOfDefaultingToFirstPoint() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        var resolved = new TutorUnresolvedQuestionService.StudentQuestionView(
                17L, null, null, "请问这门课期末考试安排在什么时间？", null, null,
                "RESOLVED", "请关注教务处具体通知。", 2L, "张老师",
                LocalDateTime.of(2026, 12, 7, 10, 0), true, null,
                LocalDateTime.of(2026, 12, 7, 9, 0), LocalDateTime.of(2026, 12, 7, 10, 0), false);
        when(db.query(anyString(), any(RowMapper.class), eq(17L), eq(1L))).thenReturn(List.of(resolved));

        KnowledgePointMapper kpMapper = mock(KnowledgePointMapper.class);
        var firstKp = new KnowledgePointEntity();
        firstKp.setId(1L);
        firstKp.setName("需求分析");
        firstKp.setGraphEntity("需求分析");
        when(kpMapper.selectList(any())).thenReturn(List.of(firstKp));

        TutorUnresolvedQuestionService service = new TutorUnresolvedQuestionService(
                db, mock(UnresolvedQuestionNotificationBroker.class), mock(LearningNotesService.class),
                mock(LearningNotesMapper.class), mock(FlashcardService.class), mock(FlashcardMapper.class),
                kpMapper, fixedClock);

        assertThatThrownBy(() -> service.toFlashcard(1L, 17L))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST))
                .hasMessageContaining("未能自动匹配到具体课程知识点");
    }
}
