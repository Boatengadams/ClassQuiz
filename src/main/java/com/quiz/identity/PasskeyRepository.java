package com.quiz.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** SQL for passkeys and the student's WebAuthn user handle. */
@Repository
public class PasskeyRepository {

    public record StoredPasskey(long id, long studentId, String credentialId, byte[] attestedCredential,
                                long signCount, boolean uvInitialized, boolean backupEligible, boolean backupState,
                                String transports, String label, Instant createdAt, Instant lastUsedAt) {
    }

    private static final RowMapper<StoredPasskey> MAPPER = (rs, n) -> new StoredPasskey(
            rs.getLong("id"), rs.getLong("student_id"), rs.getString("credential_id"),
            rs.getBytes("attested_credential"), rs.getLong("sign_count"), rs.getBoolean("uv_initialized"),
            rs.getBoolean("backup_eligible"), rs.getBoolean("backup_state"), rs.getString("transports"),
            rs.getString("label"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("last_used_at") == null ? null : rs.getTimestamp("last_used_at").toInstant());

    private final JdbcTemplate jdbc;

    public PasskeyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<StoredPasskey> forStudent(long studentId) {
        return jdbc.query("SELECT * FROM passkeys WHERE student_id = ? ORDER BY id", MAPPER, studentId);
    }

    public Optional<StoredPasskey> findByCredentialId(String credentialId) {
        return jdbc.query("SELECT * FROM passkeys WHERE credential_id = ?", MAPPER, credentialId).stream().findFirst();
    }

    public void insert(long studentId, String credentialId, byte[] attestedCredential, long signCount,
                       boolean uvInitialized, boolean backupEligible, boolean backupState, String transports,
                       String label) {
        jdbc.update("""
                INSERT INTO passkeys (student_id, credential_id, attested_credential, sign_count, uv_initialized,
                                      backup_eligible, backup_state, transports, label)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                studentId, credentialId, attestedCredential, signCount, uvInitialized, backupEligible, backupState,
                transports, label);
    }

    public void used(long id, long signCount, boolean uvInitialized, boolean backupState, Instant now) {
        jdbc.update("UPDATE passkeys SET sign_count = ?, uv_initialized = ?, backup_state = ?, last_used_at = ? "
                + "WHERE id = ?", signCount, uvInitialized, backupState, Timestamp.from(now), id);
    }

    public int deleteAll(long studentId) {
        return jdbc.update("DELETE FROM passkeys WHERE student_id = ?", studentId);
    }

    public int delete(long studentId, long passkeyId) {
        return jdbc.update("DELETE FROM passkeys WHERE student_id = ? AND id = ?", studentId, passkeyId);
    }

    /** Locks the student row, so two registrations can't both pass the limit check. */
    public void lockStudent(long studentId) {
        jdbc.queryForList("SELECT id FROM students WHERE id = ? FOR UPDATE", Long.class, studentId);
    }

    public Optional<String> userHandle(long studentId) {
        return jdbc.queryForList("SELECT webauthn_handle FROM students WHERE id = ? AND webauthn_handle IS NOT NULL",
                String.class, studentId).stream().findFirst();
    }

    /** Sets the handle unless one exists; returns the stored handle. */
    public String ensureUserHandle(long studentId, String candidate) {
        jdbc.update("UPDATE students SET webauthn_handle = ? WHERE id = ? AND webauthn_handle IS NULL",
                candidate, studentId);
        return userHandle(studentId).orElseThrow();
    }
}
