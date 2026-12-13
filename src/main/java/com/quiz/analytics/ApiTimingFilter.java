package com.quiz.analytics;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;

/**
 * B41: times every API request (including sign-in checks) and hands the route template to {@link ApiTimings}.
 * Event streams are skipped: they stay open for minutes by design.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class ApiTimingFilter extends OncePerRequestFilter {

    private final ApiTimings timings;

    ApiTimingFilter(ApiTimings timings) {
        this.timings = timings;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String accept = request.getHeader("Accept");
        String uri = request.getRequestURI();
        return (accept != null && accept.contains("text/event-stream")) || uri.endsWith("/live")
                || uri.endsWith("/events") && uri.contains("/quiz-runs/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            String route = pattern instanceof String p ? p : "unmatched";
            timings.record(route, request.getMethod(), response.getStatus(),
                    (System.nanoTime() - start) / 1_000_000);
        }
    }
}
