package edu.wfust.learning.platform.tutor;

import edu.wfust.learning.platform.adminuser.AdminUserService;
import edu.wfust.learning.platform.auth.AuthService;
import edu.wfust.learning.platform.auth.LoginRateLimiter;
import edu.wfust.learning.platform.auth.RefreshTokenEntity;
import edu.wfust.learning.platform.auth.RefreshTokenMapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.entity.SysUserEntity;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.AdminUserMapper;
import edu.wfust.learning.platform.mapper.SysUserMapper;
import edu.wfust.learning.platform.security.JwtService;
import edu.wfust.learning.platform.security.TokenRevocationService;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.longThat;
import static org.mockito.Mockito.*;

/**
 * 验证账号登出、改密、禁用、改角、重置密码和强制踢下线时同步断开目标用户的 SSE 通知连接。
 */
class AuthAndAdminSseDisconnectTest {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    @Test
    void authLogoutAndChangePasswordDisconnectUserSse() {
        SysUserMapper users = mock(SysUserMapper.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        JwtService jwt = mock(JwtService.class);
        RefreshTokenMapper refreshMapper = mock(RefreshTokenMapper.class);
        TokenRevocationService revocation = mock(TokenRevocationService.class);
        UnresolvedQuestionNotificationBroker broker = mock(UnresolvedQuestionNotificationBroker.class);

        AuthService authService = new AuthService(
                users, encoder, jwt, refreshMapper,
                providerOf(revocation),
                providerOf((LoginRateLimiter) null),
                providerOf((PlatformTransactionManager) null),
                providerOf(broker)
        );

        RefreshTokenEntity rt = new RefreshTokenEntity();
        rt.setId(1L);
        rt.setUserId(42L);
        when(refreshMapper.findActive(any())).thenReturn(rt);
        authService.logout("raw-refresh-token", null);
        verify(broker).disconnectUser(42L);

        when(refreshMapper.findActive(any())).thenReturn(null);
        when(jwt.parse("bearer-77")).thenReturn(Jwts.claims().subject("77").add("role", "STUDENT").build());
        authService.logout(null, "Bearer bearer-77");
        verify(broker).disconnectUser(77L);

        SysUserEntity user = new SysUserEntity();
        user.setId(88L);
        user.setEnabled(true);
        user.setPasswordHash("hashed");
        when(users.selectById(88L)).thenReturn(user);
        when(encoder.matches("oldPass123", "hashed")).thenReturn(true);
        when(encoder.encode("NewStrong#123")).thenReturn("new-hash");
        when(jwt.maxTokenTtl()).thenReturn(java.time.Duration.ofMinutes(20));

        authService.changePassword(88L, "oldPass123", "NewStrong#123");
        verify(broker).disconnectUser(88L);
    }

    @Test
    void adminUserGovernanceActionsDisconnectUserSse() {
        SysUserMapper users = mock(SysUserMapper.class);
        AdminUserMapper adminUsers = mock(AdminUserMapper.class);
        RefreshTokenMapper refreshMapper = mock(RefreshTokenMapper.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        TokenRevocationService revocation = mock(TokenRevocationService.class);
        UnresolvedQuestionNotificationBroker broker = mock(UnresolvedQuestionNotificationBroker.class);

        AdminUserService adminUserService = new AdminUserService(
                users, adminUsers, refreshMapper, encoder,
                providerOf(revocation),
                providerOf((RedisCacheClient) null),
                providerOf(MasteryRetentionPolicy.DEFAULT_CLOCK),
                providerOf(broker)
        );

        SysUserEntity target = new SysUserEntity();
        target.setId(55L);
        target.setUsername("stu55");
        target.setDisplayName("学生55");
        target.setRole("STUDENT");
        target.setEnabled(true);
        when(users.selectById(55L)).thenReturn(target);

        var summaryAccount = new AdminUserMapper.UserAccountRow(
                55L, "stu55", "学生55", "STUDENT", true, java.time.LocalDateTime.now(), java.time.LocalDateTime.now());
        when(adminUsers.selectUserAccount(55L)).thenReturn(summaryAccount);
        when(adminUsers.selectReadingStatsByUsers(anyList())).thenReturn(List.of());
        when(adminUsers.selectQuizStatsByUsers(anyList())).thenReturn(List.of());
        when(adminUsers.selectUserMasteryRowsByUsers(anyList())).thenReturn(List.of());
        when(adminUsers.selectOpenWrongCountsByUsers(anyList())).thenReturn(List.of());
        when(adminUsers.selectDueReviewCountsByUsers(anyList())).thenReturn(List.of());
        when(adminUsers.selectActiveTokenCountsByUsers(anyList())).thenReturn(List.of());

        adminUserService.setUserEnabled(1L, 55L, false);
        adminUserService.updateUser(1L, 55L, new AdminUserService.UpdateUserRequest("学生55", "ADMIN"));
        when(encoder.encode("ResetPass#123")).thenReturn("reset-hash");
        adminUserService.resetPassword(55L, "ResetPass#123");
        adminUserService.revokeTokens(1L, 55L);

        verify(broker, times(4)).disconnectUser(55L);
        verify(broker, never()).disconnectUser(longThat(id -> id != 55L));
    }
}
