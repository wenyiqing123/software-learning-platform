package edu.wfust.learning.ai.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.AnswerResponse;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * 基于 MeanCache（arXiv:2403.02694）上下文感知语义缓存思想的客观概念问答缓存层。
 * <p>
 * 严格安全与防串话边界：
 * <ul>
 *   <li>仅缓存无个性化上下文、无附件/本机文件、非苏格拉底引导、单轮客观 {@code CONCEPT_QA} 回答；</li>
 *   <li>缓存键由规范化核心概念词面 + {@code mode} + {@code pedagogicalOverride} + 课程实体指纹计算 SHA-256，杜绝多轮上下文误命中；</li>
 *   <li>仅使用 Redis {@code GET / SET EX} 单键 ACL 命令，配合有界本地 LRU（256 条）兜底。</li>
 * </ul>
 */
@Component
public class SemanticTutorCache {
    private static final Logger log = LoggerFactory.getLogger(SemanticTutorCache.class);
    static final Duration DEFAULT_TTL = Duration.ofMinutes(15);
    static final int MAX_LOCAL_ENTRIES = 256;

    private static final Pattern FILLER_PREFIX = Pattern.compile(
            "^(请问|麻烦|帮我|你能|可以|我想问|请|能否|能不能|介绍一下|解释一下|解释下|说明一下|讲一下|讲讲|什么是|啥是|简述|概括)+");
    private static final Pattern PUNCTUATION = Pattern.compile("[\\s，。！？、；：,.!?;:（）()【】\\[\\]{}\"“”'‘’`~·—\\-]+");
    private static final Pattern PERSONALIZED_TERMS = Pattern.compile(
            "我的|我错|错题|掌握度|薄弱|复习计划|学习计划|进度|评分|打分|帮我记|记笔记|创建闪卡|生成文件|\\.md|\\.mmd|\\.csv|\\.txt|/doc|/plan");

    private final AgentScopeProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, AnswerResponse> localCache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, AnswerResponse> eldest) {
            return size() > MAX_LOCAL_ENTRIES;
        }
    };
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();

    public SemanticTutorCache() {
        this(new AgentScopeProperties(), (StringRedisTemplate) null);
    }

    @Autowired
    public SemanticTutorCache(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        this(properties, redisProvider == null ? null : redisProvider.getIfAvailable());
    }

    public SemanticTutorCache(AgentScopeProperties properties, StringRedisTemplate redisTemplate) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.redisTemplate = redisTemplate;
    }

    public boolean isCacheable(AnswerRequest request) {
        if (request == null) return false;
        if (request.mode() == QaMode.DIRECT) return false;
        if (Boolean.TRUE.equals(request.socraticMode())) return false;
        if (request.hasAttachments() || request.hasLocalFiles()) return false;
        if (!request.historyMessages().isEmpty()) return false;
        if (request.intentHint() != null && !"CONCEPT_QA".equalsIgnoreCase(request.intentHint())) return false;
        String override = request.pedagogicalOverride();
        if ("SOCRATIC".equalsIgnoreCase(override) || "TARGETED_PROBE".equalsIgnoreCase(override)) return false;
        String q = request.effectiveQuestion().trim();
        if (q.length() < 4 || q.length() > 160) return false;
        return !PERSONALIZED_TERMS.matcher(q).find();
    }

    public Optional<AnswerResponse> get(AnswerRequest request) {
        if (!isCacheable(request)) return Optional.empty();
        String key = buildCacheKey(request);
        if (key == null) return Optional.empty();

        if (useRedis()) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                if (raw != null && !raw.isBlank()) {
                    AnswerResponse parsed = jsonMapper.readValue(raw, AnswerResponse.class);
                    if (parsed != null && parsed.answer() != null && !parsed.answer().isBlank()) {
                        hits.incrementAndGet();
                        return Optional.of(parsed);
                    }
                }
            } catch (Exception ex) {
                log.debug("SemanticTutorCache Redis GET degraded: {}", ex.getMessage());
            }
        }
        lock.lock();
        try {
            AnswerResponse local = localCache.get(key);
            if (local != null) {
                hits.incrementAndGet();
                return Optional.of(local);
            }
        } finally {
            lock.unlock();
        }
        misses.incrementAndGet();
        return Optional.empty();
    }

    public void put(AnswerRequest request, AnswerResponse response) {
        if (!isCacheable(request) || response == null || response.answer() == null || response.answer().isBlank()) {
            return;
        }
        if (response.error() != null && !response.error().isBlank()) {
            return;
        }
        String key = buildCacheKey(request);
        if (key == null) return;

        lock.lock();
        try {
            localCache.put(key, response);
        } finally {
            lock.unlock();
        }
        if (useRedis()) {
            try {
                String raw = jsonMapper.writeValueAsString(response);
                redisTemplate.opsForValue().set(key, raw, DEFAULT_TTL);
            } catch (Exception ex) {
                log.debug("SemanticTutorCache Redis SET degraded: {}", ex.getMessage());
            }
        }
    }

    public String canonicalizeQuery(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        s = PUNCTUATION.matcher(s).replaceAll("");
        s = FILLER_PREFIX.matcher(s).replaceFirst("");
        s = s.replaceAll("(是什么|是什么意思|有什么区别|的区别|呢|啊|吧|吗)+$", "");
        return s.trim();
    }

    public String buildCacheKey(AnswerRequest request) {
        String canon = canonicalizeQuery(request.effectiveQuestion());
        if (canon.length() < 2) return null;
        String mode = request.mode() == null ? "RANKED" : request.mode().name();
        String style = request.pedagogicalOverride() == null ? "AUTO" : request.pedagogicalOverride();
        String entities = String.join(",", request.entities().stream().map(String::trim).sorted().toList());
        String signature = mode + "|" + style + "|" + entities + "|" + canon;
        return keyPrefix() + "semcache:" + sha256Short(signature);
    }

    public long hitCount() {
        return hits.get();
    }

    public long missCount() {
        return misses.get();
    }

    private boolean useRedis() {
        return redisTemplate != null
                && properties != null
                && properties.getSession() != null
                && "redis".equalsIgnoreCase(properties.getSession().getStore());
    }

    private String keyPrefix() {
        String prefix = (properties == null || properties.getSession() == null) ? "slp:as:" : properties.getSession().getKeyPrefix();
        String clean = (prefix == null || prefix.isBlank()) ? "slp:as:" : prefix.trim();
        return clean.endsWith(":") ? clean : clean + ":";
    }

    private static String sha256Short(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 12);
        } catch (Exception ex) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
