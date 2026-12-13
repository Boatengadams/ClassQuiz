package com.quiz.analytics;

import com.quiz.common.ApiException;
import org.springframework.http.HttpStatus;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The dashboard's filters (B42). Raw events are kept 90 days, so a range can't start earlier. */
record HealthFilter(LocalDate from, LocalDate to, Long courseId, Long lectureSessionId, String device,
                    Boolean installed) {

    static final int MAX_DAYS_BACK = 90;
    private static final Set<String> DEVICES = Set.of("phone", "tablet", "desktop");

    static HealthFilter parse(String from, String to, String courseId, String lectureSessionId, String device,
                              Boolean installed, LocalDate today) {
        LocalDate end = to == null ? today : date("to", to);
        LocalDate start = from == null ? end.minusDays(6) : date("from", from);
        if (end.isAfter(today)) {
            throw invalid("to", "must not be in the future");
        }
        if (start.isAfter(end)) {
            throw invalid("from", "must not be after to");
        }
        if (start.isBefore(today.minusDays(MAX_DAYS_BACK))) {
            throw invalid("from", "must be at most " + MAX_DAYS_BACK + " days back");
        }
        if (device != null && !DEVICES.contains(device)) {
            throw invalid("device", "must be phone, tablet or desktop");
        }
        return new HealthFilter(start, end, id("courseId", courseId), id("lectureSessionId", lectureSessionId),
                device, installed);
    }

    /** The WHERE clause for analytics_events aliased {@code e}; its values are added to {@code args}. */
    String where(List<Object> args) {
        StringBuilder w = new StringBuilder("e.at >= ? AND e.at < ?");
        args.add(Timestamp.from(from.atStartOfDay(ZoneOffset.UTC).toInstant()));
        args.add(Timestamp.from(to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()));
        if (courseId != null) {
            w.append(" AND (e.course_id = ? OR e.lecture_session_id IN "
                    + "(SELECT ls.id FROM lecture_sessions ls WHERE ls.course_id = ?))");
            args.add(courseId);
            args.add(courseId);
        }
        if (lectureSessionId != null) {
            w.append(" AND e.lecture_session_id = ?");
            args.add(lectureSessionId);
        }
        if (device != null) {
            w.append(" AND e.device_class = ?");
            args.add(device);
        }
        if (installed != null) {
            w.append(" AND e.installed = ?");
            args.add(installed);
        }
        return w.toString();
    }

    private static LocalDate date(String field, String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw invalid(field, "must be a date (YYYY-MM-DD)");
        }
    }

    private static Long id(String field, String value) {
        if (value == null) {
            return null;
        }
        if (!value.matches("[0-9]{1,18}")) {
            throw invalid(field, "must be an id");
        }
        return Long.parseLong(value);
    }

    private static ApiException invalid(String field, String problem) {
        return new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "Some fields are invalid.",
                Map.of("fields", Map.of(field, problem)));
    }
}
