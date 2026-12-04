package com.quiz.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The refresh-token cookie: {@code cq_refresh=<token>; HttpOnly; Secure; SameSite=Strict; Path=/api/auth}.
 * Browsers treat http://localhost as a secure context, so the Secure flag also works in development.
 */
@Component
public class RefreshCookies {

    public static final String NAME = "cq_refresh";
    public static final Duration TTL = Duration.ofDays(30);

    public void set(HttpServletRequest req, HttpServletResponse res, String token) {
        res.addHeader(HttpHeaders.SET_COOKIE, cookie(req, token, TTL).toString());
    }

    public void clear(HttpServletRequest req, HttpServletResponse res) {
        res.addHeader(HttpHeaders.SET_COOKIE, cookie(req, "", Duration.ZERO).toString());
    }

    private static ResponseCookie cookie(HttpServletRequest req, String value, Duration maxAge) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path(req.getContextPath() + "/auth")
                .maxAge(maxAge)
                .build();
    }
}
