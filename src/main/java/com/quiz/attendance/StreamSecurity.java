package com.quiz.attendance;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * The lecture live stream is opened with EventSource, which can't send a bearer header: it is authenticated by
 * its one-time ticket in the controller instead (redeemed, then the owner is checked again). This chain covers
 * only that GET route and runs before the main API chain.
 */
@Configuration
public class StreamSecurity {

    @Bean
    @Order(1)
    SecurityFilterChain ticketStreams(HttpSecurity http) throws Exception {
        http.securityMatcher(PathPatternRequestMatcher.withDefaults()
                        .matcher(HttpMethod.GET, "/lecture-sessions/{id}/live"))
                .csrf(c -> c.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .logout(l -> l.disable())
                .requestCache(r -> r.disable())
                .anonymous(Customizer.withDefaults())
                .authorizeHttpRequests(a -> a.anyRequest().permitAll());
        return http.build();
    }
}
