package edu.wfust.learning.ai.agent.workspace;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionWorkspaceFileServiceTest {

    @TempDir
    Path tempRoot;

    @Test
    void enforcesPathTraversalExtensionWhitelistQuotasPatchExactMatchAndAclSafeRedis() throws Exception {
        Map<String, String> redisBacking = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> redisBacking.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            redisBacking.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
            String k = inv.getArgument(0, String.class);
            String v = inv.getArgument(1, String.class);
            return redisBacking.putIfAbsent(k, v) == null;
        });

        AgentScopeProperties props = new AgentScopeProperties();
        props.getWorkspace().setBaseDir(tempRoot.toString());
        props.getWorkspace().setMaxFileBytes(4096);
        props.getWorkspace().setMaxFilesPerSession(3);
        props.getWorkspace().setMaxSessionBytes(16384);

        SessionWorkspaceFileService service = new SessionWorkspaceFileService(props, redis, Clock.systemUTC());

        // 1. 正常创建 Markdown 学习讲义
        WorkspaceModels.WorkspaceWriteResult created = service.writeFile(
                "42", "sess-1", "需求分析讲义.md", "# 需求分析\n- 数据流图\n- 用例图", "生成初始讲义");
        assertThat(created.file().filename()).isEqualTo("需求分析讲义.md");
        assertThat(created.file().revision()).isEqualTo(1);
        assertThat(created.sseEvent().action()).isEqualTo("CREATED");
        assertThat(Files.exists(tempRoot.resolve("42").resolve("sess-1").resolve("需求分析讲义.md"))).isTrue();

        // 2. 精确局部修订并生成 Diff
        WorkspaceModels.WorkspaceWriteResult patched = service.patchFile(
                "42", "sess-1", "需求分析讲义.md", "- 数据流图", "- 数据流图（遵循父子图平衡）", "补充核心原则");
        assertThat(patched.file().revision()).isEqualTo(2);
        assertThat(patched.sseEvent().action()).isEqualTo("PATCHED");
        assertThat(patched.sseEvent().diffPreview()).contains("父子图平衡");
        assertThat(service.readFile("42", "sess-1", "需求分析讲义.md")).contains("父子图平衡");

        // 3. 局部修订锚点 0 命中或多重命中均须明确拦截而不破坏文件
        assertThatThrownBy(() -> service.patchFile("42", "sess-1", "需求分析讲义.md", "不存在片段", "新内容", "测试"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.BAD_REQUEST));
        service.writeFile("42", "sess-1", "dup.txt", "重复行\n重复行\n", "测试重复");
        assertThatThrownBy(() -> service.patchFile("42", "sess-1", "dup.txt", "重复行", "唯一行", "测试"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.BAD_REQUEST));

        // 4. 跨学生 B (userId=88) 访问学生 A 的 sessionId 必须返回 403 Forbidden
        assertThatThrownBy(() -> service.listFiles("88", "sess-1"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.writeFile("88", "sess-1", "evil.md", "inject", "attempt"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));

        // 5. 路径穿越与非法后缀白名单拦截止损
        for (String badName : new String[]{"../secret.md", "..\\app.yml", ".env", "xss.html", "vector.svg", "run.sh", "a/b.md"}) {
            assertThatThrownBy(() -> service.writeFile("42", "sess-1", badName, "test", "bad"))
                    .isInstanceOf(AiFailure.class);
        }

        // 6. 敏感答案键与后台模式标记拦截/脱敏
        assertThatThrownBy(() -> service.writeFile(
                "42", "sess-1", "leak.md", "答案如下 {\"answer_json\":[\"A\"]}", "leak"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));

        // 7. 单文件字节上限（4096）与单会话文件数上限（3）校验
        assertThatThrownBy(() -> service.writeFile("42", "sess-1", "huge.md", "X".repeat(5000), "too big"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE));
        service.writeFile("42", "sess-1", "diagram.mmd", "graph TD\nA-->B", "补充架构图");
        assertThatThrownBy(() -> service.writeFile("42", "sess-1", "fourth.csv", "a,b\n1,2", "超出第4个"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE));

        // 8. 严格校验 Redis 仅使用 slp:as:ws:* 前缀且无 SCAN/KEYS/HSET/EVAL
        assertThat(redisBacking.keySet()).allSatisfy(k -> assertThat(k).startsWith("slp:as:ws:"));
        verify(redis, atLeastOnce()).opsForValue();
        verify(redis, never()).keys(anyString());
        verify(redis, never()).opsForHash();
        verify(redis, never()).opsForList();
    }

    @Test
    void enforcesGlobalDiskQuotaAndLazyTtlEvictionAndRejectsSymlinks() throws Exception {
        AtomicLong nowMillis = new AtomicLong(Instant.parse("2026-12-15T08:00:00Z").toEpochMilli());
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override
            public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override
            public Instant instant() { return Instant.ofEpochMilli(nowMillis.get()); }
        };

        AgentScopeProperties props = new AgentScopeProperties();
        props.getWorkspace().setBaseDir(tempRoot.toString());
        props.getWorkspace().setMaxFileBytes(8192);
        props.getWorkspace().setMaxSessionBytes(32768);
        props.getWorkspace().setMaxTotalBytes(65536L);
        props.getWorkspace().setTtl(Duration.ofMinutes(10));

        SessionWorkspaceFileService service = new SessionWorkspaceFileService(props, null, mutableClock);
        service.writeFile("10", "old-sess", "notes.md", "A".repeat(4000), "old");

        // 推进时间超过 TTL，再调用清理/写入会回收过期目录
        nowMillis.addAndGet(Duration.ofMinutes(15).toMillis());
        int cleaned = service.cleanupExpiredSessions();
        assertThat(cleaned).isGreaterThanOrEqualTo(1);
        assertThat(Files.exists(tempRoot.resolve("10").resolve("old-sess"))).isFalse();

        // 全局容量保护：maxTotalBytes = 65536L，每会话写 4×7KB=28KB，第 3 个会话触发总容量超限时按最旧时间淘汰早期会话
        for (int i = 1; i <= 4; i++) {
            service.writeFile("11", "sess-a", "a" + i + ".md", "B".repeat(7000), "sess-a");
        }
        nowMillis.addAndGet(2000L);
        for (int i = 1; i <= 4; i++) {
            service.writeFile("12", "sess-b", "b" + i + ".md", "C".repeat(7000), "sess-b");
        }
        nowMillis.addAndGet(2000L);
        for (int i = 1; i <= 2; i++) {
            service.writeFile("13", "sess-c", "c" + i + ".md", "D".repeat(7000), "sess-c");
        }
        assertThat(Files.exists(tempRoot.resolve("11").resolve("sess-a"))).isFalse();
        assertThat(service.readFile("13", "sess-c", "c2.md")).hasSize(7000);

        // 若目标文件为符号链接（如支持创建），拒绝读取/写入；否则检查符号链接检测逻辑稳健性
        Path userDir = tempRoot.resolve("20").resolve("sym-sess");
        Files.createDirectories(userDir);
        Path realOutside = Files.createTempFile("outside-secret-", ".txt");
        Files.writeString(realOutside, "secret", StandardCharsets.UTF_8);
        Path linkTarget = userDir.resolve("sneaky.txt");
        try {
            Files.createSymbolicLink(linkTarget, realOutside);
            assertThatThrownBy(() -> service.readFile("20", "sym-sess", "sneaky.txt"))
                    .isInstanceOf(AiFailure.class)
                    .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));
        } catch (UnsupportedOperationException | SecurityException | java.io.IOException windowsWithoutSymlinkPrivilege) {
            // Windows 无开发者/管理员 symlink 权限时跳过 symlink 创建本身
        } finally {
            Files.deleteIfExists(linkTarget);
            Files.deleteIfExists(realOutside);
        }
    }

    @Test
    void deletesWorkspaceFilesReleasesQuotaCleansEmptyDirsAndUsesSingleKeyDelete() {
        Map<String, String> redisBacking = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> redisBacking.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            redisBacking.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
            String k = inv.getArgument(0, String.class);
            String v = inv.getArgument(1, String.class);
            return redisBacking.putIfAbsent(k, v) == null;
        });
        when(redis.delete(anyString())).thenAnswer(inv -> redisBacking.remove(inv.getArgument(0, String.class)) != null);

        AgentScopeProperties props = new AgentScopeProperties();
        props.getWorkspace().setBaseDir(tempRoot.toString());
        props.getWorkspace().setMaxFileBytes(4096);
        props.getWorkspace().setMaxFilesPerSession(3);
        props.getWorkspace().setMaxSessionBytes(16384);

        SessionWorkspaceFileService service = new SessionWorkspaceFileService(props, redis, Clock.systemUTC());
        service.writeFile("42", "sess-del", "a.md", "# A", "A");
        service.writeFile("42", "sess-del", "b.md", "# B", "B");
        service.writeFile("42", "sess-del", "中文笔记.txt", "MySQL 存储引擎", "文本");

        // 跨学生删除拒绝 403，非法文件名拒绝 400
        assertThatThrownBy(() -> service.deleteFile("88", "sess-del", "a.md"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.deleteFile("42", "sess-del", "../a.md"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.deleteFile("42", "sess-del", "bad.html"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.BAD_REQUEST));

        // 删除后释放配额，可继续新建第 3 个文件
        WorkspaceModels.WorkspaceFileListResponse afterOne = service.deleteFile("42", "sess-del", "b.md");
        assertThat(afterOne.fileCount()).isEqualTo(2);
        assertThat(afterOne.files()).extracting(WorkspaceModels.WorkspaceFileView::filename)
                .containsExactlyInAnyOrder("a.md", "中文笔记.txt");
        service.writeFile("42", "sess-del", "d.csv", "k,v\n1,2", "CSV");

        // 连续删除至空：释放目录并单键 DEL 元数据，同时保留 ownerKey 防抢占
        service.deleteFile("42", "sess-del", "a.md");
        service.deleteFile("42", "sess-del", "中文笔记.txt");
        WorkspaceModels.WorkspaceFileListResponse afterAll = service.deleteFile("42", "sess-del", "d.csv");
        assertThat(afterAll.fileCount()).isZero();
        assertThat(afterAll.totalBytes()).isZero();
        assertThat(afterAll.files()).isEmpty();
        assertThat(Files.exists(tempRoot.resolve("42").resolve("sess-del"))).isFalse();
        assertThat(Files.exists(tempRoot.resolve("42"))).isFalse();
        assertThat(redisBacking).doesNotContainKey("slp:as:ws:meta:42:sess-del");
        assertThat(redisBacking).containsEntry("slp:as:ws:owner:sess-del", "42");

        // 重复删除不存在文件抛 404
        assertThatThrownBy(() -> service.deleteFile("42", "sess-del", "d.csv"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.NOT_FOUND));

        verify(redis).delete("slp:as:ws:meta:42:sess-del");
        verify(redis, never()).keys(anyString());
        verify(redis, never()).opsForHash();
        verify(redis, never()).opsForList();
    }

    @Test
    void persistsMetadataAcrossRestartRespectsExpireByTtlFlagAndCleansFullSession() throws Exception {
        AtomicLong nowMillis = new AtomicLong(Instant.parse("2026-12-18T08:00:00Z").toEpochMilli());
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override
            public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override
            public Instant instant() { return Instant.ofEpochMilli(nowMillis.get()); }
        };

        AgentScopeProperties props = new AgentScopeProperties();
        props.getWorkspace().setBaseDir(tempRoot.toString());
        props.getWorkspace().setTtl(Duration.ofMinutes(10));
        props.getWorkspace().setExpireByTtl(false);

        SessionWorkspaceFileService initialService = new SessionWorkspaceFileService(props, null, mutableClock);
        initialService.writeFile("42", "sess-persist", "note.md", "# 初始\n- 第一点", "初始生成");
        initialService.patchFile("42", "sess-persist", "note.md", "- 第一点", "- 第一点（修订）", "补充说明");

        // .slp-workspace-meta.json 落盘且绝不出现在文件列表中
        Path diskMeta = tempRoot.resolve("42").resolve("sess-persist").resolve(".slp-workspace-meta.json");
        assertThat(Files.exists(diskMeta)).isTrue();
        assertThat(initialService.listFiles("42", "sess-persist").files())
                .extracting(WorkspaceModels.WorkspaceFileView::filename)
                .containsExactly("note.md");

        // 模拟服务与 Redis 完全重启（全新服务实例、无内存缓存、无 Redis 缓存）
        SessionWorkspaceFileService restartedService = new SessionWorkspaceFileService(props, null, mutableClock);
        WorkspaceModels.WorkspaceFileListResponse recovered = restartedService.listFiles("42", "sess-persist");
        assertThat(recovered.fileCount()).isEqualTo(1);
        WorkspaceModels.WorkspaceFileView view = recovered.files().getFirst();
        assertThat(view.filename()).isEqualTo("note.md");
        assertThat(view.revision()).isEqualTo(2);
        assertThat(view.summary()).isEqualTo("补充说明");
        assertThat(view.revisions()).hasSize(2);
        assertThat(view.revisions().get(1).diffPreview()).contains("修订");

        // 重启后跨学生 88 仍被磁盘归属扫描拦截 403
        assertThatThrownBy(() -> restartedService.listFiles("88", "sess-persist"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));

        // expireByTtl=false 时，即使推进时间超过 TTL 再写入其他会话，老持久化会话也不会被懒清理删除
        nowMillis.addAndGet(Duration.ofMinutes(25).toMillis());
        restartedService.writeFile("43", "other-sess", "keep.txt", "保留", "新建");
        assertThat(restartedService.listFiles("42", "sess-persist").fileCount()).isEqualTo(1);

        // deleteSessionWorkspace：校验跨学生 403，本人清空含磁盘目录及 Redis metaKey + ownerKey 单键 DEL
        Map<String, String> redisBacking = new ConcurrentHashMap<>();
        redisBacking.put("slp:as:ws:owner:sess-persist", "42");
        redisBacking.put("slp:as:ws:meta:42:sess-persist", "{}");
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> redisBacking.get(inv.getArgument(0, String.class)));
        when(redis.delete(anyString())).thenAnswer(inv -> redisBacking.remove(inv.getArgument(0, String.class)) != null);

        SessionWorkspaceFileService redisService = new SessionWorkspaceFileService(props, redis, mutableClock);
        assertThatThrownBy(() -> redisService.deleteSessionWorkspace("88", "sess-persist"))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));

        WorkspaceModels.WorkspaceFileListResponse cleared = redisService.deleteSessionWorkspace("42", "sess-persist");
        assertThat(cleared.fileCount()).isZero();
        assertThat(Files.exists(tempRoot.resolve("42").resolve("sess-persist"))).isFalse();
        assertThat(redisBacking).doesNotContainKey("slp:as:ws:meta:42:sess-persist");
        assertThat(redisBacking).doesNotContainKey("slp:as:ws:owner:sess-persist");
        verify(redis).delete("slp:as:ws:meta:42:sess-persist");
        verify(redis).delete("slp:as:ws:owner:sess-persist");
        verify(redis, never()).keys(anyString());
    }

    @Test
    void preservesCtxOffloadDuringGlobalQuotaEviction() throws Exception {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("memory");
        props.getWorkspace().setBaseDir(tempRoot.toString());
        props.getWorkspace().setMaxFilesPerSession(10);
        props.getWorkspace().setMaxFileBytes(50000);
        props.getWorkspace().setMaxSessionBytes(60000);
        // AgentScopeProperties.setMaxTotalBytes 最小钳位为 65536 (64KB)
        props.getWorkspace().setMaxTotalBytes(65536);
        props.getWorkspace().setExpireByTtl(false);

        Path offloadFile = tempRoot.resolve(".ctx_offload").resolve("42").resolve("sess-active").resolve("off-1-abcd.txt");
        Files.createDirectories(offloadFile.getParent());
        Files.writeString(offloadFile, "1234567890", java.nio.charset.StandardCharsets.UTF_8);

        SessionWorkspaceFileService service = new SessionWorkspaceFileService(props, null, Clock.systemUTC());
        service.writeFile("10", "old-sess", "old.txt", "a".repeat(40000), "旧文件");
        // 新写入触发全局配额 LRU 淘汰（10 + 40000 + 30000 = 70010 > 65536），应淘汰 old-sess 但保留 .ctx_offload
        service.writeFile("42", "new-sess", "new.txt", "b".repeat(30000), "新文件");

        assertThat(Files.exists(offloadFile)).isTrue();
        assertThat(Files.exists(tempRoot.resolve("10").resolve("old-sess"))).isFalse();
        assertThat(Files.exists(tempRoot.resolve("42").resolve("new-sess").resolve("new.txt"))).isTrue();
    }
}
