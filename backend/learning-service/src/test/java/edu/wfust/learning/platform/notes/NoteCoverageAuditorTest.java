package edu.wfust.learning.platform.notes;

import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NoteCoverageAuditorTest {

    @Test
    void identifiesCoveredAndMissingGraphTriples() {
        var triples = List.of(
                new PythonGraphClient.Triple("黑盒测试", "包含", "等价类划分", 0.95),
                new PythonGraphClient.Triple("黑盒测试", "配合", "边界值分析", 0.91),
                new PythonGraphClient.Triple("黑盒测试", "区别于", "白盒测试", 0.88)
        );
        var result = NoteCoverageAuditor.audit(
                10L, 5L, "黑盒测试", "黑盒测试笔记",
                "黑盒测试主要包含等价类划分，也常与白盒测试做对比。",
                triples, true
        );
        assertThat(result.graphAvailable()).isTrue();
        assertThat(result.totalCount()).isEqualTo(3);
        assertThat(result.coveredCount()).isEqualTo(2);
        assertThat(result.coveragePercent()).isEqualTo(67);
        assertThat(result.missingPoints()).singleElement()
                .satisfies(p -> assertThat(p.object()).isEqualTo("边界值分析"));
    }

    @Test
    void degradesGracefullyWhenGraphOfflineAndRejectsUnauthorizedNoteOwner() {
        var offline = NoteCoverageAuditor.audit(1L, 2L, "黑盒测试", "t", "c", List.of(), false);
        assertThat(offline.graphAvailable()).isFalse();
        assertThat(offline.summary()).contains("暂不可用");

        LearningNotesMapper mapper = mock(LearningNotesMapper.class);
        when(mapper.owned(99L, 7L)).thenReturn(null);
        LearningNotesService service = new LearningNotesService(mapper, JsonMapper.builder().build());

        assertThatThrownBy(() -> service.coverageAudit(7L, 99L))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void resolvesKnowledgePointIdFromSectionWhenNoteOnlyBindsSection() {
        LearningNotesMapper mapper = mock(LearningNotesMapper.class);
        LearningNotesMapper.NoteRow row = new LearningNotesMapper.NoteRow();
        row.setId(55L);
        row.setUserId(7L);
        row.setSectionId(101L);
        row.setKnowledgePointId(null);
        row.setTitle("需求分析");
        row.setContent("无图谱服务降级测试");
        when(mapper.owned(55L, 7L)).thenReturn(row);
        when(mapper.findKnowledgePointIdBySection(101L)).thenReturn(33L);

        LearningNotesService service = new LearningNotesService(mapper, JsonMapper.builder().build());
        var res = service.coverageAudit(7L, 55L);
        assertThat(res.knowledgePointId()).isEqualTo(33L);
        assertThat(res.graphAvailable()).isFalse();
    }
}
