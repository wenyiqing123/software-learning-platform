package edu.wfust.learning.ai.security;

import edu.wfust.learning.common.AuthRevocationKeys;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@Component
public class AiJwtFilter extends OncePerRequestFilter {
    private final AiJwtService jwtService;
    private final AiTokenRevocationChecker revocationChecker;
    private final String internalServiceToken;

    public AiJwtFilter(AiJwtService jwtService) {
        this(jwtService, null, "");
    }

    public AiJwtFilter(
            AiJwtService jwtService,
            AiTokenRevocationChecker revocationChecker,
            String internalServiceToken
    ) {
        this.jwtService = jwtService;
        this.revocationChecker = revocationChecker;
        this.internalServiceToken = internalServiceToken == null ? "" : internalServiceToken.trim();
    }

    @Autowired
    public AiJwtFilter(
            AiJwtService jwtService,
            ObjectProvider<AiTokenRevocationChecker> revocationCheckerProvider,
            @Value("${ai.service.internal-token:}") String explicitInternalToken,
            @Value("${security.jwt.secret:}") String jwtSecret
    ) {
        this(
                jwtService,
                revocationCheckerProvider == null ? null : revocationCheckerProvider.getIfAvailable(),
                AuthRevocationKeys.resolveInternalServiceToken(explicitInternalToken, jwtSecret)
        );
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ") && SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                String rawToken = header.substring(7);
                Claims claims = jwtService.parse(rawToken);
                String role = claims.get("role", String.class);
                if (AuthRevocationKeys.parsePositiveUserId(claims.getSubject()) == null
                        || !AuthRevocationKeys.isAllowedRole(role)
                        || (revocationChecker != null && revocationChecker.isRevoked(rawToken, claims))) {
                    SecurityContextHolder.clearContext();
                } else {
                    List<GrantedAuthority> authorities = new ArrayList<>(2);
                    authorities.add(new SimpleGrantedAuthority("ROLE_" + role));
                    String internalHeader = request.getHeader(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER);
                    if (AuthRevocationKeys.constantTimeEquals(internalServiceToken, internalHeader)) {
                        authorities.add(new SimpleGrantedAuthority(AuthRevocationKeys.INTERNAL_EXPERIMENT_AUTHORITY));
                    }
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(claims.getSubject(), null, authorities));
                }
            } catch (RuntimeException ignored) {
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(request, response);
    }
}
