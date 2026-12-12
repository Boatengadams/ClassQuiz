package com.quiz.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Writes the insert-only audit log: who did what, to what, why, and when. There is deliberately no way to
 * update or delete a row; the database rejects both (triggers in V2).
 */
@Service
public class AuditService {

    /**
     * Who acted: {@code type} is ADMIN, LECTURER, STUDENT, ANONYMOUS or SYSTEM. A LECTURER actor whose account is a
     * teaching assistant is stored as TA (B46).
     */
    public record Actor(String type, String id) {

        public static final Actor SYSTEM = new Actor("SYSTEM", null);

        public static Actor anonymous() {
            return new Actor("ANONYMOUS", null);
        }
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public AuditService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public void record(Actor actor, String action, String target, String reason, Map<String, ?> details) {
        Map<String, Object> merged = details == null ? null : new LinkedHashMap<>(details);
        // B46: a teaching assistant signs in as a staff account; record them as TA, with the lecturer they work under
        if (("LECTURER".equals(actor.type()) || "TA".equals(actor.type())) && actor.id() != null) {
            Long lecturerId = assistantsLecturer(actor.id());
            if (lecturerId != null) {
                actor = new Actor("TA", actor.id());
                merged = merged == null ? new LinkedHashMap<>() : merged;
                merged.put("lecturerId", String.valueOf(lecturerId));
            }
        }
        jdbc.update("INSERT INTO audit_log (actor_type, actor_id, action, target, reason, details) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                actor.type(), actor.id(), action, target, reason,
                merged == null || merged.isEmpty() ? null : mapper.writeValueAsString(merged));
    }

    /** The lecturer a TA account works under, or null when the id isn't a TA's. */
    private Long assistantsLecturer(String staffId) {
        long id;
        try {
            id = Long.parseLong(staffId);
        } catch (NumberFormatException e) {
            return null;
        }
        return jdbc.query("SELECT lecturer_id FROM lecturers WHERE id = ? AND role = 'TA'",
                (rs, n) -> rs.getLong(1), id).stream().findFirst().orElse(null);
    }

    public void record(Actor actor, String action, String target) {
        record(actor, action, target, null, null);
    }
}
