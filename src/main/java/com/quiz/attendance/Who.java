package com.quiz.attendance;

import com.quiz.common.ApiException;
import org.springframework.security.oauth2.jwt.Jwt;

/** The caller, from the access token: a lecturer/admin (lecturers table) or a student. */
record Who(String type, long id, boolean admin, boolean passkeyVerified, String family) {

    static Who of(Jwt jwt) {
        String type = jwt.getClaimAsString("typ");
        long id;
        try {
            id = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        if (!"LECTURER".equals(type) && !"STUDENT".equals(type)) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        return new Who(type, id, "ADMIN".equals(jwt.getClaimAsString("role")),
                Boolean.TRUE.equals(jwt.getClaimAsBoolean("pkv")), jwt.getClaimAsString("fam"));
    }

    boolean student() {
        return "STUDENT".equals(type);
    }

    /** Lecturer or admin. */
    boolean staff() {
        return "LECTURER".equals(type);
    }
}
