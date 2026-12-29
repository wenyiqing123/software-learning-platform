package edu.wfust.learning.ai;

import edu.wfust.learning.ai.WorkspaceModelingDiagnosticModels.MmdDiagnoseRequest;
import edu.wfust.learning.ai.WorkspaceModelingDiagnosticModels.MmdDiagnoseResponse;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator;
import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator.GraphTriple;
import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator.ModelingDiagnosticResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 工作区 .mmd 建模图 × 课程知识图谱语义双诊断服务（支持离线纯结构降级）。
 */
@Service
public class WorkspaceModelingDiagnosticService {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceModelingDiagnosticService.class);

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;

    public WorkspaceModelingDiagnosticService(KnowledgeRetrievalEnhancer retrievalEnhancer) {
        this.retrievalEnhancer = retrievalEnhancer;
    }

    public MmdDiagnoseResponse diagnose(MmdDiagnoseRequest request) {
        String code = request == null || request.mermaidCode() == null ? "" : request.mermaidCode();
        String topic = resolveTopic(request);
        List<GraphTriple> graphTriples = new ArrayList<>();
        List<String> evidenceLabels = new ArrayList<>();
        boolean graphAvailable = false;

        if (!topic.isEmpty() && retrievalEnhancer != null) {
            try {
                PythonKnowledgeResponse resp = retrievalEnhancer.retrieve(
                        topic, List.of(topic), List.of(), List.of(), true);
                if (resp != null && !resp.triples().isEmpty()) {
                    graphAvailable = true;
                    for (PythonTriple t : resp.triples()) {
                        if (t == null || t.subject() == null || t.predicate() == null || t.object() == null) continue;
                        String s = t.subject().strip();
                        String p = t.predicate().strip();
                        String o = t.object().strip();
                        if (!s.isEmpty() && !o.isEmpty()) {
                            graphTriples.add(new GraphTriple(s, p, o));
                            if (evidenceLabels.size() < 8) {
                                evidenceLabels.add(s + " — " + p + " — " + o);
                            }
                        }
                    }
                }
            } catch (Exception ex) {
                log.debug("Workspace Mermaid diagnostic graph lookup degraded (topic={}): {}", topic, ex.getMessage());
            }
        }

        ModelingDiagnosticResult result = MermaidModelingEvaluator.evaluate(code, graphTriples);
        return new MmdDiagnoseResponse(
                topic.isEmpty() ? "未指定主题（纯结构诊断）" : topic,
                graphAvailable,
                graphTriples.size(),
                evidenceLabels,
                result
        );
    }

    private static String resolveTopic(MmdDiagnoseRequest request) {
        if (request == null) return "";
        if (request.topic() != null && !request.topic().strip().isEmpty()) {
            return request.topic().strip();
        }
        if (request.filename() != null && !request.filename().strip().isEmpty()) {
            String name = request.filename().strip();
            int dot = name.lastIndexOf('.');
            if (dot > 0) name = name.substring(0, dot);
            return name.replace('_', ' ').replace('-', ' ').strip();
        }
        return "";
    }
}
