package edu.wfust.learning.aitests;

import edu.wfust.learning.ai.AiExceptionHandler;
import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.LearningWriteClient;
import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import edu.wfust.learning.ai.agent.workspace.WorkspaceController;
import edu.wfust.learning.ai.security.AiJwtFilter;
import edu.wfust.learning.ai.security.AiJwtService;
import edu.wfust.learning.ai.security.AiSecurityConfig;
import edu.wfust.learning.ai.security.AiTokenRevocationChecker;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.nio.file.Path;
import java.time.Clock;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WorkspaceControllerTest {

    @TempDir
    static Path tempWorkspace;

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private SessionWorkspaceFileService fileService;
    private LearningWriteClient writeClient;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        fileService = context.getBean(SessionWorkspaceFileService.class);
        writeClient = context.getBean(LearningWriteClient.class);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(FilterChainProxy.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void enforcesStudentOnlyAccessCrossUserIsolationSafeDownloadAndSaveNoteValidation() throws Exception {
        // 匿名 401
        mvc.perform(get("/api/ai/workspace/sess-ctrl-1/files"))
                .andExpect(status().isUnauthorized());

        // 管理员 403
        mvc.perform(get("/api/ai/workspace/sess-ctrl-1/files")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());

        // 学生 42 创建学习产物
        fileService.writeFile("42", "sess-ctrl-1", "review.md", "# 复习讲义\n- 边界值分析", "创建讲义");

        // 学生 42 列表读取 200
        mvc.perform(get("/api/ai/workspace/sess-ctrl-1/files")
                        .header("Authorization", "Bearer student42-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sessionId").value("sess-ctrl-1"))
                .andExpect(jsonPath("$.fileCount").value(1))
                .andExpect(jsonPath("$.files[0].filename").value("review.md"));

        // 跨学生 88 访问同一会话 403 Forbidden（列表、下载、转存均拦截）
        mvc.perform(get("/api/ai/workspace/sess-ctrl-1/files")
                        .header("Authorization", "Bearer student88-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/ai/workspace/sess-ctrl-1/files/review.md/download")
                        .header("Authorization", "Bearer student88-jwt"))
                .andExpect(status().isForbidden());

        // 安全下载（UTF-8 + attachment + nosniff）
        mvc.perform(get("/api/ai/workspace/sess-ctrl-1/files/review.md/download")
                        .header("Authorization", "Bearer student42-jwt"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(content().string(containsString("边界值分析")));

        // 转存笔记必须校验 courseId 与 knowledgePointId 必填
        mvc.perform(post("/api/ai/workspace/sess-ctrl-1/files/review.md/save-note")
                        .header("Authorization", "Bearer student42-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"courseId\":1}"))
                .andExpect(status().isBadRequest());

        when(writeClient.createNoteFromWorkspace(
                eq(12L), eq("复习讲义"), org.mockito.ArgumentMatchers.contains("边界值分析"), anyList(),
                eq("Bearer student42-jwt"), any()))
                .thenReturn(new LearningWriteClient.ExecutionOutcome(701L, "已保存学习笔记", "/notes?knowledgePointId=12"));

        mvc.perform(post("/api/ai/workspace/sess-ctrl-1/files/review.md/save-note")
                        .header("Authorization", "Bearer student42-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"courseId\":1,\"knowledgePointId\":12,\"title\":\"复习讲义\",\"tags\":[\"软件测试\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noteId").value(701))
                .andExpect(jsonPath("$.targetPath").value("/notes?knowledgePointId=12"));

        verify(writeClient).createNoteFromWorkspace(
                eq(12L), eq("复习讲义"), anyString(), anyList(), eq("Bearer student42-jwt"), any());
    }

    @Test
    void deletesWorkspaceFilesWithRoleAndOwnershipChecksAndSupportsChineseFilenames() throws Exception {
        // 匿名 401、管理员 403
        mvc.perform(delete("/api/ai/workspace/sess-del-ctrl-1/files/review.md"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/ai/workspace/sess-del-ctrl-1/files/review.md")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());

        fileService.writeFile("42", "sess-del-ctrl-1", "review.md", "# 复习讲义\n- 边界值分析", "创建讲义");
        fileService.writeFile("42", "sess-del-ctrl-1", "数据库复习笔记.txt", "InnoDB 支持事务", "创建文本");

        // 跨学生 88 删除 403；非法后缀 400
        mvc.perform(delete("/api/ai/workspace/sess-del-ctrl-1/files/review.md")
                        .header("Authorization", "Bearer student88-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/ai/workspace/sess-del-ctrl-1/files/bad.html")
                        .header("Authorization", "Bearer student42-jwt"))
                .andExpect(status().isBadRequest());

        // 本人删除中文文件名返回 200 及剩余文件列表
        mvc.perform(delete("/api/ai/workspace/sess-del-ctrl-1/files/数据库复习笔记.txt")
                        .header("Authorization", "Bearer student42-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileCount").value(1))
                .andExpect(jsonPath("$.files[0].filename").value("review.md"));

        // 删除最后一份文件返回空列表，再次删除返回 404
        mvc.perform(delete("/api/ai/workspace/sess-del-ctrl-1/files/review.md")
                        .header("Authorization", "Bearer student42-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileCount").value(0))
                .andExpect(jsonPath("$.files").isEmpty());

        mvc.perform(delete("/api/ai/workspace/sess-del-ctrl-1/files/review.md")
                        .header("Authorization", "Bearer student42-jwt"))
                .andExpect(status().isNotFound());
    }

    @Test
    void deletesEntireSessionWorkspaceWithRoleAndCrossStudentIsolation() throws Exception {
        mvc.perform(delete("/api/ai/workspace/sess-clear-1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/ai/workspace/sess-clear-1")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());

        fileService.writeFile("42", "sess-clear-1", "a.md", "# A", "A");
        fileService.writeFile("42", "sess-clear-1", "b.txt", "B", "B");

        mvc.perform(delete("/api/ai/workspace/sess-clear-1")
                        .header("Authorization", "Bearer student88-jwt"))
                .andExpect(status().isForbidden());

        mvc.perform(delete("/api/ai/workspace/sess-clear-1")
                        .header("Authorization", "Bearer student42-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileCount").value(0))
                .andExpect(jsonPath("$.files").isEmpty());
    }

    @org.springframework.boot.test.context.TestConfiguration
    @EnableWebSecurity
    @EnableWebMvc
    @Import({AiSecurityConfig.class, AiExceptionHandler.class, WorkspaceController.class})
    static class TestConfig {
        @Bean
        AiJwtFilter workspaceJwtFilter() {
            AiJwtService jwt = mock(AiJwtService.class);
            when(jwt.parse("admin-jwt")).thenReturn(Jwts.claims().subject("1").add("role", "ADMIN").build());
            when(jwt.parse("student42-jwt")).thenReturn(Jwts.claims().subject("42").add("role", "STUDENT").build());
            when(jwt.parse("student88-jwt")).thenReturn(Jwts.claims().subject("88").add("role", "STUDENT").build());
            AiTokenRevocationChecker checker = mock(AiTokenRevocationChecker.class);
            return new AiJwtFilter(jwt, checker, "internal-secret");
        }

        @Bean
        SessionWorkspaceFileService sessionWorkspaceFileService() {
            AgentScopeProperties props = new AgentScopeProperties();
            props.getWorkspace().setBaseDir(tempWorkspace.toString());
            return new SessionWorkspaceFileService(props, null, Clock.systemUTC());
        }

        @Bean
        LearningWriteClient learningWriteClient() {
            return mock(LearningWriteClient.class);
        }
    }
}
