package com.quiz.common;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {
    private final JdbcTemplate jdbc;

    public HealthController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/health")
    public ResponseEntity<Health> health() {
        try {
            jdbc.execute("SELECT 1", (org.springframework.jdbc.core.PreparedStatementCallback<Void>) ps -> {
                ps.setQueryTimeout(2);
                try (var rs = ps.executeQuery()) {
                    if (!rs.next() || rs.getInt(1) != 1) {
                        throw new org.springframework.dao.DataAccessResourceFailureException("health query failed");
                    }
                }
                return null;
            });
            return ResponseEntity.ok(new Health("up", "up"));
        } catch (DataAccessException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new Health("down", "down"));
        }
    }

    public record Health(String status, String database) { }
}
