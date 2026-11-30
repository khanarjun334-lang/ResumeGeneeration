package com.resume.common.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resume.common.mapper.IdempotencyRecordMapper;
import com.resume.common.security.JwtAuthenticationEntryPoint;
import com.resume.common.service.RateLimiter;
import com.resume.user.security.JwtTokenProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@TestConfiguration
public class TestSecurityConfig {

    @Bean
    @Primary
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // 与生产 SecurityConfig 对齐：未认证请求返回 401（而非默认 403）
            .exceptionHandling(ex -> ex.authenticationEntryPoint(
                    new JwtAuthenticationEntryPoint(new ObjectMapper())))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/auth/**", "/templates/thumbs/**",
                        "/uploads/**", "/actuator/health",
                        "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/templates", "/templates/**").authenticated()
                .requestMatchers("/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated()
            );
        return http.build();
    }

    @Bean
    public IdempotencyRecordMapper idempotencyRecordMapper() {
        return mock(IdempotencyRecordMapper.class);
    }

    @Bean
    public JwtTokenProvider jwtTokenProvider() {
        return mock(JwtTokenProvider.class);
    }

    @Bean
    public RateLimiter rateLimiter() {
        RateLimiter mock = mock(RateLimiter.class);
        when(mock.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);
        return mock;
    }
}
