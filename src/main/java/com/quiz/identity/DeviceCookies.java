package com.quiz.identity;

import com.quiz.common.Tokens;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * B52: the browser's own random ID, {@code cq_device=<random>; HttpOnly; Secure; SameSite=Strict;
 * Path=/api/passkeys}, so a student signing in again on the same phone isn't mistaken for a second phone. Only its
 * SHA-256 is stored, with the session. It isn't cleared on sign-out: it names the browser, not the person.
 */
@Component
public class DeviceCookies {

    public static final String NAME = "cq_device";
    static final Duration TTL = Duration.ofDays(400);

    /** The browser's device ID, set now if it had none; returns its hash. */
    public String hash(HttpServletRequest req, HttpServletResponse res) {
        String value = read(req);
        if (value == null) {
            value = Tokens.random();
        }
        // re-set every time, so it lives 400 days from the last sign-in
        res.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Strict")
                .path(req.getContextPath() + "/passkeys")
                .maxAge(TTL)
                .build().toString());
        return Tokens.sha256(value);
    }

    private static String read(HttpServletRequest req) {
        Cookie[] cookies = req.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            // a well-formed value only: anything else gets a fresh ID
            if (NAME.equals(c.getName()) && c.getValue() != null && c.getValue().matches("[A-Za-z0-9_-]{20,128}")) {
                return c.getValue();
            }
        }
        return null;
    }
}
