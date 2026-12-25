package com.orbis.security;

import com.orbis.common.ApiError;
import com.orbis.common.CorrelationIdFilter;
import com.orbis.identity.AppUserRepository;
import com.orbis.organization.OrganizationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain chain(HttpSecurity http, ObjectMapper mapper, JwtService jwt, AppUserRepository users, OrganizationRepository orgs, com.orbis.identity.UserSessionRepository sessions,
                              ApiKeyAuthenticator apiKeys, RateLimiters limiters, com.orbis.common.IdempotencyStore idempotency, @Value("${orbis.rate-limit.api-key-per-minute:120}") int apiKeyPerMinute) throws Exception {
        http
            .csrf(AbstractHttpConfigurer::disable) // stateless bearer API; cookie endpoints are guarded separately (see docs/security.md)
            .cors(c -> {})
            .addFilterBefore(new JwtAuthFilter(jwt, users, orgs, sessions), org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(new ApiKeyAuthFilter(apiKeys, limiters.perMinute("api-key", apiKeyPerMinute), mapper), JwtAuthFilter.class)
            // after authorization, so requests refused by URL rules never reserve a key
            .addFilterAfter(new com.orbis.common.IdempotencyFilter(idempotency, mapper), org.springframework.security.web.access.intercept.AuthorizationFilter.class)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .headers(h -> h
                .contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                .frameOptions(f -> f.deny())
                .referrerPolicy(r -> r.policy(org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
            .authorizeHttpRequests(a -> a
                .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                .requestMatchers("/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh", "/api/v1/auth/logout", "/api/v1/auth/accept-invitation",
                        "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password", "/api/v1/auth/verify-email", "/api/v1/auth/login/mfa").permitAll()
                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                .requestMatchers("/api/v1/public/**").hasAuthority(ApiKeyAuthFilter.API_ACCESS)
                .anyRequest().authenticated())
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, ex) -> write(mapper, res, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required"))
                .accessDeniedHandler((req, res, ex) -> write(mapper, res, HttpStatus.FORBIDDEN, "FORBIDDEN", "Insufficient permissions")));
        return http.build();
    }

    private static void write(ObjectMapper mapper, jakarta.servlet.http.HttpServletResponse res, HttpStatus s, String code, String title)
            throws java.io.IOException {
        res.setStatus(s.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(res.getOutputStream(), new ApiError("orbis/" + code.toLowerCase(), title, s.value(), code,
                MDC.get(CorrelationIdFilter.MDC_KEY), null));
    }

    @Bean
    CorsConfigurationSource cors(@Value("${orbis.cors.allowed-origins}") String origins) {
        CorsConfiguration c = new CorsConfiguration();
        c.setAllowedOrigins(Arrays.stream(origins.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList());
        c.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        c.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "X-Requested-With"));
        c.setExposedHeaders(List.of(CorrelationIdFilter.HEADER, com.orbis.common.IdempotencyFilter.REPLAYED));
        c.setAllowCredentials(true);
        c.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource src = new UrlBasedCorsConfigurationSource();
        src.registerCorsConfiguration("/**", c);
        return src;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }
}
