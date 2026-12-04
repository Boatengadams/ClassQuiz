package com.quiz.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/**
 * Writes the insert-only audit log: who did what, to what, why, and when. There is deliberately no way to
 * update or delete a row; the database rejects both (triggers in V2).
 */
@Service
public class AuditService {

    /** Who acted: {@code type} is ADMIN, LECTURER, STUDENT, ANONYMOUS or SYSTEM. */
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
        jdbc.update("INSERT INTO audit_log (actor_type, actor_id, action, target, reason, details) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                actor.type(), actor.id(), action, target, reason,
                details == null || details.isEmpty() ? null : mapper.writeValueAsString(details));
    }

    public void record(Actor actor, String action, String target) {
        record(actor, action, target, null, null);
    }
}
