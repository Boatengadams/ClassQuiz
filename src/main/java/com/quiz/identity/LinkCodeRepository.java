package com.quiz.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/** B47: admin-issued one-time link codes, stored only as SHA-256 hashes ({@code student_link_codes}). */
@Repository
public class LinkCodeRepository {

    private final JdbcTemplate jdbc;

    public LinkCodeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Replaces the student's pending (unused) code with a new one. */
    public void replace(long studentId, String codeHash, long createdBy, Instant expiresAt) {
        jdbc.update("DELETE FROM student_link_codes WHERE student_id = ? AND used_at IS NULL", studentId);
        jdbc.update("INSERT INTO student_link_codes (student_id, code_hash, created_by, expires_at) VALUES (?, ?, ?, ?)",
                studentId, codeHash, createdBy, Timestamp.from(expiresAt));
    }

    /** Deletes the student's pending code (unlink, or linked another way). */
    public int deletePending(long studentId) {
        return jdbc.update("DELETE FROM student_link_codes WHERE student_id = ? AND used_at IS NULL", studentId);
    }

    /** Uses the student's code if it matches, is unused and unexpired. False otherwise (nothing changes). */
    public boolean use(long studentId, String codeHash, Instant now) {
        return jdbc.update("UPDATE student_link_codes SET used_at = ? WHERE student_id = ? AND code_hash = ? "
                + "AND used_at IS NULL AND expires_at > ?", Timestamp.from(now), studentId, codeHash,
                Timestamp.from(now)) == 1;
    }

    /** True when the student's unused, unexpired code has this hash. */
    public boolean isValid(long studentId, String codeHash, Instant now) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM student_link_codes WHERE student_id = ? AND code_hash = ? "
                + "AND used_at IS NULL AND expires_at > ?", Integer.class, studentId, codeHash, Timestamp.from(now));
        return n != null && n > 0;
    }

    /** When the student's pending code expires, if one is pending. */
    public Optional<Instant> pendingExpiry(long studentId, Instant now) {
        return jdbc.queryForList("SELECT MAX(expires_at) FROM student_link_codes WHERE student_id = ? "
                        + "AND used_at IS NULL AND expires_at > ?", Timestamp.class, studentId, Timestamp.from(now))
                .stream().filter(t -> t != null).map(Timestamp::toInstant).findFirst();
    }

    /** Deletes used and expired codes; returns how many. */
    public int purge(Instant now) {
        return jdbc.update("DELETE FROM student_link_codes WHERE used_at IS NOT NULL OR expires_at <= ?",
                Timestamp.from(now));
    }
}
