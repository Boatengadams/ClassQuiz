package com.quiz.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** SQL for student accounts, pending Google sign-ins and link failures. */
@Repository
public class StudentRepository {

    /** A student. {@code refHash} never leaves the server. */
    public record Student(long id, String indexNumber, String googleSub, String displayName, String refHash,
                          Instant linkedAt, Instant consentAt, boolean haptics, String consentVersion,
                          boolean sound) {

        boolean linked() {
            return googleSub != null;
        }

        @Override
        public String toString() {
            return "Student[id=" + id + ", indexNumber=" + indexNumber + ", linked=" + linked() + "]";
        }
    }

    private static final RowMapper<Student> MAPPER = (rs, n) -> new Student(
            rs.getLong("id"), rs.getString("index_number"), rs.getString("google_sub"),
            rs.getString("display_name"), rs.getString("ref_hash"), instant(rs.getTimestamp("linked_at")),
            instant(rs.getTimestamp("consent_at")), rs.getBoolean("haptics"), rs.getString("consent_version"),
            rs.getBoolean("sound"));

    private final JdbcTemplate jdbc;

    public StudentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** B41: a linked student accepted a newer consent notice. False if they aren't linked. */
    public boolean acceptConsent(long studentId, String consentVersion, Instant now) {
        return jdbc.update("UPDATE students SET consent_version = ?, consent_at = ? WHERE id = ? "
                + "AND google_sub IS NOT NULL", consentVersion, Timestamp.from(now), studentId) == 1;
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    public Optional<Student> findById(long id) {
        return jdbc.query("SELECT * FROM students WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    public Optional<Student> findByIndex(String indexNumber) {
        return jdbc.query("SELECT * FROM students WHERE index_number = ?", MAPPER, indexNumber).stream().findFirst();
    }

    public Optional<Student> findByGoogleSub(String sub) {
        return jdbc.query("SELECT * FROM students WHERE google_sub = ?", MAPPER, sub).stream().findFirst();
    }

    /** The student for this index, created if missing. */
    public Student ensure(String indexNumber) {
        jdbc.update("INSERT IGNORE INTO students (index_number) VALUES (?)", indexNumber);
        return findByIndex(indexNumber).orElseThrow();
    }

    /** Links the student, unless someone else linked them first. Returns false when the row was taken. */
    public boolean link(long studentId, String sub, String name, String refHash, Instant now, String consentVersion) {
        return jdbc.update("""
                UPDATE students SET google_sub = ?, display_name = ?, ref_hash = ?, linked_at = ?, consent_at = ?,
                       consent_version = ?
                WHERE id = ? AND google_sub IS NULL""",
                sub, name, refHash, Timestamp.from(now), Timestamp.from(now), consentVersion, studentId) == 1;
    }

    /** B22: the student's own vibration setting. */
    /** B58: the student's own sound setting. */
    public void setSound(long studentId, boolean sound) {
        jdbc.update("UPDATE students SET sound = ? WHERE id = ?", sound, studentId);
    }

    public void setHaptics(long studentId, boolean haptics) {
        jdbc.update("UPDATE students SET haptics = ? WHERE id = ?", haptics, studentId);
    }

    public void unlink(long studentId) {
        jdbc.update("UPDATE students SET google_sub = NULL, ref_hash = NULL, linked_at = NULL WHERE id = ?",
                studentId);
    }

    /** The subset of these index numbers whose student is linked, in lower case. */
    public List<String> linkedIndexes(Collection<String> indexNumbers) {
        if (indexNumbers.isEmpty()) {
            return List.of();
        }
        String marks = String.join(",", java.util.Collections.nCopies(indexNumbers.size(), "?"));
        return jdbc.queryForList("SELECT LOWER(index_number) FROM students WHERE google_sub IS NOT NULL "
                + "AND index_number IN (" + marks + ")", String.class, indexNumbers.toArray());
    }

    // ── register rows holding an index (all courses) ──

    /** Ref IDs and names on every register row holding this index. */
    public record RegisterEntry(String name, String refId) {

        @Override
        public String toString() {
            return "RegisterEntry[name=" + name + "]";
        }
    }

    public List<RegisterEntry> registerEntries(String indexNumber) {
        return jdbc.query("SELECT name, ref_id FROM register_rows WHERE index_number = ? ORDER BY id",
                (rs, n) -> new RegisterEntry(rs.getString("name"), rs.getString("ref_id")), indexNumber);
    }

    // ── pending Google sign-ins ──

    public void insertPending(String tokenHash, String sub, Instant expiresAt) {
        jdbc.update("INSERT INTO pending_links (token_hash, google_sub, expires_at) VALUES (?, ?, ?)",
                tokenHash, sub, Timestamp.from(expiresAt));
    }

    /** The Google sub of an unexpired pending sign-in. */
    public Optional<String> pendingSub(String tokenHash, Instant now) {
        return jdbc.queryForList("SELECT google_sub FROM pending_links WHERE token_hash = ? AND expires_at > ?",
                String.class, tokenHash, Timestamp.from(now)).stream().findFirst();
    }

    public void deletePending(String tokenHash) {
        jdbc.update("DELETE FROM pending_links WHERE token_hash = ?", tokenHash);
    }

    public void deleteExpiredPending(Instant now) {
        jdbc.update("DELETE FROM pending_links WHERE expires_at <= ?", Timestamp.from(now));
    }

    // ── link failures ──

    public int failures(String indexNumber, String sub) {
        List<Integer> n = jdbc.queryForList(
                "SELECT failures FROM link_failures WHERE index_number = ? AND google_sub = ?", Integer.class,
                indexNumber, sub);
        return n.isEmpty() ? 0 : n.getFirst();
    }

    /** Counts one failure for the pair and logs the attempt; returns the pair's failures so far. */
    public int recordFailure(String indexNumber, String sub, int lockAt, Instant now) {
        jdbc.update("""
                INSERT INTO link_failures (index_number, google_sub, failures, locked_at) VALUES (?, ?, 1, ?)
                ON DUPLICATE KEY UPDATE failures = failures + 1,
                    locked_at = IF(failures >= ?, COALESCE(locked_at, ?), locked_at)""",
                indexNumber, sub, lockAt <= 1 ? Timestamp.from(now) : null, lockAt, Timestamp.from(now));
        jdbc.update("INSERT INTO link_attempts (index_number, google_sub, created_at) VALUES (?, ?, ?)",
                indexNumber, sub, Timestamp.from(now));
        return failures(indexNumber, sub);
    }

    public int failedAttemptsSince(String indexNumber, Instant since) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM link_attempts WHERE index_number = ? AND created_at > ?", Integer.class,
                indexNumber, Timestamp.from(since));
        return n == null ? 0 : n;
    }

    /**
     * When the {@code n}th newest failed attempt on this index since {@code since} was made, or empty when there
     * are fewer than {@code n}. Used for the per-index limit (B26).
     */
    public Optional<Instant> nthNewestFailureSince(String indexNumber, Instant since, int n) {
        return jdbc.query("""
                        SELECT created_at FROM link_attempts WHERE index_number = ? AND created_at > ?
                        ORDER BY created_at DESC LIMIT 1 OFFSET ?""",
                (rs, i) -> rs.getTimestamp("created_at").toInstant(),
                indexNumber, Timestamp.from(since), n - 1).stream().findFirst();
    }

    /**
     * Admin unlink: clears every account's lock on the index and its failed attempts, which also ends the
     * per-index limit (B26) and the alert. The audit log keeps the history.
     */
    public void clearFailures(String indexNumber) {
        jdbc.update("DELETE FROM link_failures WHERE index_number = ?", indexNumber);
        jdbc.update("DELETE FROM link_attempts WHERE index_number = ?", indexNumber);
    }

    public int lockedAccounts(String indexNumber, int lockAt) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM link_failures WHERE index_number = ? AND failures >= ?", Integer.class,
                indexNumber, lockAt);
        return n == null ? 0 : n;
    }

    /** B52: holds the student's row until the transaction ends, so two sign-ins at once are taken one at a time. */
    public void lock(long studentId) {
        jdbc.queryForList("SELECT id FROM students WHERE id = ? FOR UPDATE", Long.class, studentId);
    }
}
