package com.quiz.common;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Stateless API security: JWT bearer tokens, roles STUDENT/LECTURER/ADMIN, method security, CORS for the
 * frontend origin only, and JSON 401/403 bodies.
 *
 * <p>CSRF protection is off: the API is called with a bearer token from JavaScript, and the only cookie
 * ({@code cq_refresh}) is {@code SameSite=Strict} and scoped to {@code /api/auth}, with CORS limited to the
 * frontend origin.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, JwtDecoder jwtDecoder, JsonErrorWriter errors)
            throws Exception {
        http.csrf(c -> c.disable())
                // uses the bean named corsConfigurationSource (CorsConfig)
                .cors(Customizer.withDefaults())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .logout(l -> l.disable())
                .requestCache(r -> r.disable())
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/error").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/signup", "/auth/login", "/auth/refresh", "/auth/logout")
                        .permitAll()
                        // B1 student routes: the participant token is checked in SessionController (replaced in B8).
                        .requestMatchers(HttpMethod.POST, "/sessions/*/join", "/sessions/*/unlock", "/sessions/*/answers")
                        .permitAll()
                        .requestMatchers(HttpMethod.GET, "/sessions/*/laps/*").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o
                        .bearerTokenResolver(jwtOnlyBearerTokenResolver())
                        .jwt(j -> j.decoder(jwtDecoder).jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint(errors::unauthenticated)
                        .accessDeniedHandler(errors::forbidden))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(errors::unauthenticated)
                        .accessDeniedHandler(errors::forbidden));
        return http.build();
    }

    @Bean
    JwtDecoder jwtDecoder(JwtService jwt) {
        return jwt.decoder();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        // BCrypt by default; stored hashes carry the {bcrypt} prefix.
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("role");
        roles.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(roles);
        return converter;
    }

    /**
     * Reads {@code Authorization: Bearer} only when the value looks like a JWT (three dot-separated parts).
     * The B1 participant tokens are UUIDs sent the same way; they are left to SessionController until B8.
     */
    static BearerTokenResolver jwtOnlyBearerTokenResolver() {
        DefaultBearerTokenResolver standard = new DefaultBearerTokenResolver();
        return (HttpServletRequest request) -> {
            String token = standard.resolve(request);
            if (token == null) {
                return null;
            }
            return token.chars().filter(c -> c == '.').count() == 2 ? token : null;
        };
    }
}
