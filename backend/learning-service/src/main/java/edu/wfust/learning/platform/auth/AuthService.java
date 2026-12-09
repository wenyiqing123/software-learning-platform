package edu.wfust.learning.platform.auth;

import edu.wfust.learning.platform.entity.SysUserEntity;
import edu.wfust.learning.platform.mapper.SysUserMapper;
import edu.wfust.learning.platform.security.JwtService;
import edu.wfust.learning.platform.security.TokenRevocationService;
import io.jsonwebtoken.Claims;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;

@Service
public class AuthService {
    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenMapper refreshTokenMapper;
    private final TokenRevocationService tokenRevocationService;
    private final LoginRateLimiter loginRateLimiter;
    private final TransactionTemplate txTemplate;
    private final edu.wfust.learning.platform.tutor.UnresolvedQuestionNotificationBroker notificationBroker;
    private static final SecureRandom RANDOM = new SecureRandom();

    public AuthService(SysUserMapper userMapper, PasswordEncoder passwordEncoder, JwtService jwtService, RefreshTokenMapper refreshTokenMapper) {
        this(userMapper, passwordEncoder, jwtService, refreshTokenMapper, (TokenRevocationService) null, (LoginRateLimiter) null, (PlatformTransactionManager) null, null);
    }

    AuthService(SysUserMapper userMapper, PasswordEncoder passwordEncoder, JwtService jwtService,
                RefreshTokenMapper refreshTokenMapper, TokenRevocationService tokenRevocationService,
                LoginRateLimiter loginRateLimiter) {
        this(userMapper, passwordEncoder, jwtService, refreshTokenMapper, tokenRevocationService, loginRateLimiter, (PlatformTransactionManager) null, null);
    }

    AuthService(SysUserMapper userMapper, PasswordEncoder passwordEncoder, JwtService jwtService,
                RefreshTokenMapper refreshTokenMapper, TokenRevocationService tokenRevocationService,
                LoginRateLimiter loginRateLimiter, PlatformTransactionManager txManager) {
        this(userMapper, passwordEncoder, jwtService, refreshTokenMapper, tokenRevocationService, loginRateLimiter, txManager, null);
    }

    AuthService(SysUserMapper userMapper, PasswordEncoder passwordEncoder, JwtService jwtService,
                RefreshTokenMapper refreshTokenMapper, TokenRevocationService tokenRevocationService,
                LoginRateLimiter loginRateLimiter, PlatformTransactionManager txManager,
                edu.wfust.learning.platform.tutor.UnresolvedQuestionNotificationBroker notificationBroker) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenMapper = refreshTokenMapper;
        this.tokenRevocationService = tokenRevocationService;
        this.loginRateLimiter = loginRateLimiter;
        this.txTemplate = txManager == null ? null : new TransactionTemplate(txManager);
        this.notificationBroker = notificationBroker;
    }

    @Autowired
    public AuthService(SysUserMapper userMapper, PasswordEncoder passwordEncoder, JwtService jwtService,
                       RefreshTokenMapper refreshTokenMapper,
                       ObjectProvider<TokenRevocationService> revocationProvider,
                       ObjectProvider<LoginRateLimiter> rateLimiterProvider,
                       ObjectProvider<PlatformTransactionManager> txManagerProvider,
                       ObjectProvider<edu.wfust.learning.platform.tutor.UnresolvedQuestionNotificationBroker> notificationBrokerProvider) {
        this(
                userMapper,
                passwordEncoder,
                jwtService,
                refreshTokenMapper,
                revocationProvider == null ? null : revocationProvider.getIfAvailable(),
                rateLimiterProvider == null ? null : rateLimiterProvider.getIfAvailable(),
                txManagerProvider == null ? null : txManagerProvider.getIfAvailable(),
                notificationBrokerProvider == null ? null : notificationBrokerProvider.getIfAvailable()
        );
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        PasswordPolicy.validate(request.password());
        if (userMapper.findByUsername(request.username()) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "用户名已被使用");
        }
        SysUserEntity user = new SysUserEntity();
        user.setUsername(request.username());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setDisplayName(request.displayName() == null || request.displayName().isBlank() ? request.username() : request.displayName().trim());
        user.setRole("STUDENT");
        user.setEnabled(true);
        userMapper.insert(user);
        return toResponse(user);
    }

    public AuthResponse login(LoginRequest request) {
        if (loginRateLimiter != null) {
            loginRateLimiter.checkAllowed(request.username());
        }
        SysUserEntity user = userMapper.findByUsername(request.username());
        // 慢 BCrypt 校验置于数据库事务外，避免占用连接池
        if (user == null || !Boolean.TRUE.equals(user.getEnabled()) || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            if (loginRateLimiter != null) {
                loginRateLimiter.recordFailure(request.username());
            }
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户名或密码不正确");
        }
        if (loginRateLimiter != null) {
            loginRateLimiter.clearFailures(request.username());
        }
        if (txTemplate != null) {
            return txTemplate.execute(status -> toResponse(user));
        }
        return toResponse(user);
    }

    @Transactional
    public AuthResponse refresh(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 512) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供有效的刷新令牌");
        RefreshTokenEntity existing = refreshTokenMapper.findActive(hash(rawToken));
        if (existing == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "会话已过期，请重新登录");
        existing.setRevokedAt(LocalDateTime.now());
        refreshTokenMapper.updateById(existing);
        SysUserEntity user = userMapper.selectById(existing.getUserId());
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户不存在或已停用");
        return toResponse(user);
    }

    @Transactional
    public void logout(String rawToken) {
        logout(rawToken, null);
    }

    @Transactional
    public void logout(String rawToken, String authorizationHeader) {
        Long userId = null;
        if (rawToken != null && !rawToken.isBlank()) {
            RefreshTokenEntity existing = refreshTokenMapper.findActive(hash(rawToken));
            if (existing != null) {
                existing.setRevokedAt(LocalDateTime.now());
                refreshTokenMapper.updateById(existing);
                userId = existing.getUserId();
            }
        }
        if (authorizationHeader != null && authorizationHeader.startsWith("Bearer ")) {
            String bearer = authorizationHeader.substring(7);
            try {
                Claims claims = jwtService.parse(bearer);
                if (userId == null) {
                    userId = edu.wfust.learning.common.AuthRevocationKeys.parsePositiveUserId(claims.getSubject());
                }
                if (tokenRevocationService != null && claims.getExpiration() != null) {
                    tokenRevocationService.blacklistToken(bearer, claims.getExpiration().toInstant());
                }
            } catch (RuntimeException ignored) {
                // 无效或已过期令牌忽略即可
            }
        }
        disconnectSse(userId);
    }

    @Transactional
    public void changePassword(Long userId, String currentPassword, String newPassword) {
        PasswordPolicy.validate(newPassword);
        SysUserEntity user = userMapper.selectById(userId);
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户不存在或已停用");
        }
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "当前密码不正确");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);
        refreshTokenMapper.revokeAllActiveByUserId(userId, LocalDateTime.now());
        if (tokenRevocationService != null) {
            tokenRevocationService.revokeAllUserTokens(userId, jwtService.maxTokenTtl());
        }
        disconnectSse(userId);
    }

    private void disconnectSse(Long userId) {
        if (notificationBroker != null && userId != null && userId > 0) {
            notificationBroker.disconnectUser(userId);
        }
    }

    public UserView currentUser(Long userId) {
        SysUserEntity user = userMapper.selectById(userId);
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户不存在或已停用");
        }
        return toView(user);
    }

    private AuthResponse toResponse(SysUserEntity user) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String refreshToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        RefreshTokenEntity refresh = new RefreshTokenEntity();
        refresh.setUserId(user.getId());
        refresh.setTokenHash(hash(refreshToken));
        refresh.setExpiresAt(LocalDateTime.now().plusDays(30));
        refreshTokenMapper.insert(refresh);
        return new AuthResponse(jwtService.issue(user), refreshToken, "Bearer", jwtService.expirationSeconds(), 2_592_000, toView(user));
    }

    private String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (Exception exception) { throw new IllegalStateException("无法处理会话令牌", exception); }
    }

    private UserView toView(SysUserEntity user) {
        return new UserView(user.getId(), user.getUsername(), user.getDisplayName(), user.getRole());
    }

    public record RegisterRequest(String username, String password, String displayName) { }
    public record LoginRequest(String username, String password) { }
    public record UserView(Long id, String username, String displayName, String role) { }
    public record RefreshRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 512) String refreshToken) { }
    public record AuthResponse(String accessToken, String refreshToken, String tokenType, long expiresIn, long refreshExpiresIn, UserView user) { }
}
