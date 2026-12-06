package com.quiz.quiz;

import com.quiz.common.ApiException;
import com.quiz.course.CourseAccess;
import org.springframework.security.oauth2.jwt.Jwt;

/** The caller, from the access token: staff (lecturer or admin) or a student. */
record Me(long id, boolean student, boolean admin) {

    static Me of(Jwt jwt) {
        String type = jwt.getClaimAsString("typ");
        if (!"LECTURER".equals(type) && !"STUDENT".equals(type)) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
        try {
            return new Me(Long.parseLong(jwt.getSubject()), "STUDENT".equals(type),
                    "ADMIN".equals(jwt.getClaimAsString("role")));
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
    }

    /** Staff who may manage something in this course: an admin, or one of its lecturers (B14). */
    boolean manages(CourseAccess access, long courseId) {
        return !student && access.canManage(admin, id, courseId);
    }

    static long parse(String value, String code, String message) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException | NullPointerException e) {
            throw ApiException.notFound(code, message);
        }
    }
}
