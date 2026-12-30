package edu.wfust.learning.ai.security;

import edu.wfust.learning.common.AuthRevocationKeys;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableMethodSecurity
public class AiSecurityConfig {
    @Bean
    SecurityFilterChain aiSecurityFilterChain(HttpSecurity http, AiJwtFilter jwtFilter) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/info", "/api/ai/matrix-health").permitAll()
                        .requestMatchers("/api/ai/ask", "/api/ai/ask/stream", "/api/ai/tutor/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/feynman/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/learning-guidance").hasRole("STUDENT")
                        .requestMatchers("/api/ai/wrong-question/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/hitl/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/workspace/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/memory", "/api/ai/memory/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/concept-map/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/case-rubric/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/debate/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/code-clinic/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/faded-example/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/blackbox-lab/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/srs-clinic/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/parsons/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/runs/**").hasRole("STUDENT")
                        .requestMatchers("/api/ai/micro-lesson").hasRole("ADMIN")
                        .requestMatchers("/api/ai/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/ai/compare", "/api/ai/compare/**")
                        .hasAnyAuthority("ROLE_ADMIN", AuthRevocationKeys.INTERNAL_EXPERIMENT_AUTHORITY)
                        .anyRequest().authenticated())
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }
}
