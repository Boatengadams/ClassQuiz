package com.quiz.course;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService.Actor;
import org.springframework.security.oauth2.jwt.Jwt;

/** The signed-in lecturer or admin, from the access token. */
record Caller(long id, boolean admin) {

    static Caller of(Jwt jwt) {
        if (jwt == null || !"LECTURER".equals(jwt.getClaimAsString("typ"))) {
            throw ApiException.forbidden("forbidden", "Only lecturers and admins can do this.");
        }
        try {
            return new Caller(Long.parseLong(jwt.getSubject()), "ADMIN".equals(jwt.getClaimAsString("role")));
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
    }

    Actor actor() {
        return new Actor(admin ? "ADMIN" : "LECTURER", String.valueOf(id));
    }

    /** Lecturers manage only their own courses; admins manage all. */
    boolean manages(long courseLecturerId) {
        return admin || courseLecturerId == id;
    }
}
