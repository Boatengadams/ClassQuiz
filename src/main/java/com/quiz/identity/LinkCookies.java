package com.quiz.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * The pending-link cookie: {@code cq_link=<token>; HttpOnly; Secure; SameSite=Lax; Path=/api/students/link},
 * 10 minutes. Lax, because it is set on the redirect back from Google.
 */
@Component
public class LinkCookies {

    public static final String NAME = "cq_link";

    public void set(HttpServletRequest req, HttpServletResponse res, String token) {
        res.addHeader(HttpHeaders.SET_COOKIE, cookie(req, token, LinkService.PENDING_TTL).toString());
    }

    public void clear(HttpServletRequest req, HttpServletResponse res) {
        res.addHeader(HttpHeaders.SET_COOKIE, cookie(req, "", Duration.ZERO).toString());
    }

    private static ResponseCookie cookie(HttpServletRequest req, String value, Duration maxAge) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path(req.getContextPath() + "/students/link")
                .maxAge(maxAge)
                .build();
    }
}
