package edu.wfust.learning.platform.config;

import edu.wfust.learning.platform.security.JwtAuthenticationFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
public class SecurityConfig {
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationFilter jwtFilter) throws Exception {
        return http.csrf(csrf -> csrf.disable()).cors(Customizer.withDefaults())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                writeSecurityError(response, org.springframework.http.HttpStatus.UNAUTHORIZED,
                                        edu.wfust.learning.common.ErrorCodes.UNAUTHORIZED,
                                        "登录状态无效或已过期，请重新登录"))
                        .accessDeniedHandler((request, response, exception) ->
                                writeSecurityError(response, org.springframework.http.HttpStatus.FORBIDDEN,
                                        edu.wfust.learning.common.ErrorCodes.FORBIDDEN,
                                        "当前账号没有执行此操作的权限")))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR, jakarta.servlet.DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/api/auth/register", "/api/auth/login", "/api/auth/refresh", "/api/auth/logout", "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class).build();
    }

    private static void writeSecurityError(jakarta.servlet.http.HttpServletResponse response,
                                           org.springframework.http.HttpStatus status,
                                           String code,
                                           String message) throws java.io.IOException {
        if (response.isCommitted()) {
            return;
        }
        String traceId = org.slf4j.MDC.get(edu.wfust.learning.common.TraceHeaders.MDC_KEY);
        if (traceId != null && !traceId.isBlank()) {
            response.setHeader(edu.wfust.learning.common.TraceHeaders.REQUEST_ID, traceId);
        }
        response.setStatus(status.value());
        response.setCharacterEncoding(java.nio.charset.StandardCharsets.UTF_8.name());
        response.setContentType("application/json;charset=UTF-8");
        StringBuilder json = new StringBuilder(160);
        json.append("{\"code\":\"").append(escapeJson(code))
                .append("\",\"message\":\"").append(escapeJson(message))
                .append("\",\"timestamp\":\"").append(java.time.Instant.now())
                .append("\",\"traceId\":");
        if (traceId == null || traceId.isBlank()) {
            json.append("null");
        } else {
            json.append('"').append(escapeJson(traceId)).append('"');
        }
        json.append('}');
        response.getWriter().write(json.toString());
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
