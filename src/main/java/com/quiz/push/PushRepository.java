package com.quiz.push;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** SQL for push subscriptions and for the people each event goes to. */
@Repository
class PushRepository {

    /** A stored subscription: just what sending needs. */
    record Subscription(long id, String endpoint, String p256dh, String auth) {
    }

    /** Who owns a subscription: {@code staff} covers lecturers and admins (both in {@code lecturers}). */
    record Owner(String role, long id) {
        boolean staff() {
            return !"STUDENT".equals(role);
        }
    }

    /** The course code (and venue name) of a lecture session, for the notification text. */
    record LectureInfo(long courseId, String courseCode, String venueName) {
    }

    private static final RowMapper<Subscription> SUBSCRIPTION = (rs, n) -> new Subscription(rs.getLong("id"),
            rs.getString("endpoint"), rs.getString("p256dh"), rs.getString("auth"));
    private static final String COLUMNS = "ps.id, ps.endpoint, ps.p256dh, ps.auth";
    /** Matches an owner: a student exactly, staff whichever of LECTURER/ADMIN they had when subscribing. */
    private static final String OWNED = "(ps.owner_id = ? AND (ps.owner_role = 'STUDENT') = ?)";

    private final JdbcTemplate jdbc;

    PushRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── the caller's own ──

    boolean studentIsLinked(long studentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM students WHERE id = ? AND google_sub IS NOT NULL)", Boolean.class,
                studentId));
    }

    boolean lecturerExists(long lecturerId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM lecturers WHERE id = ?)",
                Boolean.class, lecturerId));
    }

    /** The owner of an endpoint, locking its row for the rest of the transaction. */
    Optional<Owner> ownerForUpdate(String endpoint) {
        return jdbc.query("SELECT owner_role, owner_id FROM push_subscriptions WHERE endpoint = ? FOR UPDATE",
                (rs, n) -> new Owner(rs.getString("owner_role"), rs.getLong("owner_id")), endpoint).stream().findFirst();
    }

    /** How many subscriptions the owner has, locking them so two devices can't both take the last place. */
    int countForUpdate(Owner owner) {
        return jdbc.queryForList("SELECT ps.id FROM push_subscriptions ps WHERE " + OWNED + " FOR UPDATE", Long.class,
                owner.id(), !owner.staff()).size();
    }

    /** Saves the endpoint for the owner: new, or moved from whoever had it (its times start again). */
    void upsert(Owner owner, String endpoint, String p256dh, String auth, Instant now) {
        jdbc.update("""
                INSERT INTO push_subscriptions (owner_role, owner_id, endpoint, p256dh, auth, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                  created_at = IF(owner_role = VALUES(owner_role) AND owner_id = VALUES(owner_id), created_at,
                                  VALUES(created_at)),
                  last_success_at = IF(owner_role = VALUES(owner_role) AND owner_id = VALUES(owner_id),
                                       last_success_at, NULL),
                  owner_role = VALUES(owner_role), owner_id = VALUES(owner_id),
                  p256dh = VALUES(p256dh), auth = VALUES(auth)""",
                owner.role(), owner.id(), endpoint, p256dh, auth, Timestamp.from(now));
    }

    int deleteOwn(Owner owner, String endpoint) {
        return jdbc.update("DELETE ps FROM push_subscriptions ps WHERE ps.endpoint = ? AND " + OWNED, endpoint,
                owner.id(), !owner.staff());
    }

    int deleteAllForStudent(long studentId) {
        return jdbc.update("DELETE FROM push_subscriptions WHERE owner_role = 'STUDENT' AND owner_id = ?", studentId);
    }

    // ── sending ──

    void delete(long id) {
        jdbc.update("DELETE FROM push_subscriptions WHERE id = ?", id);
    }

    void markSuccess(long id, Instant now) {
        jdbc.update("UPDATE push_subscriptions SET last_success_at = ? WHERE id = ?", Timestamp.from(now), id);
    }

    /** Removes subscriptions with no successful send (or, never sent to, no creation) since {@code before}. */
    int purgeUnusedBefore(Instant before) {
        return jdbc.update("DELETE FROM push_subscriptions WHERE COALESCE(last_success_at, created_at) < ?",
                Timestamp.from(before));
    }

    Optional<LectureInfo> lecture(long lectureSessionId) {
        return jdbc.query("""
                SELECT ls.course_id, c.code, v.name FROM lecture_sessions ls
                JOIN courses c ON c.id = ls.course_id JOIN venues v ON v.id = ls.venue_id WHERE ls.id = ?""",
                (rs, n) -> new LectureInfo(rs.getLong(1), rs.getString(2), rs.getString(3)), lectureSessionId)
                .stream().findFirst();
    }

    /** The lecture session a quiz run belongs to. */
    Optional<Long> lectureOfRun(long runId) {
        return jdbc.queryForList("SELECT lecture_session_id FROM quiz_runs WHERE id = ?", Long.class, runId).stream()
                .findFirst();
    }

    /** Devices of students on the course's register. */
    List<Subscription> registerOf(long courseId) {
        return jdbc.query("SELECT " + COLUMNS + """
                 FROM push_subscriptions ps JOIN students s ON ps.owner_role = 'STUDENT' AND ps.owner_id = s.id
                WHERE s.index_number IN (SELECT r.index_number FROM register_rows r WHERE r.course_id = ?)""",
                SUBSCRIPTION, courseId);
    }

    /** Devices of students checked in (present) to the lecture session. */
    List<Subscription> checkedIn(long lectureSessionId) {
        return jdbc.query("SELECT " + COLUMNS + """
                 FROM push_subscriptions ps
                WHERE ps.owner_role = 'STUDENT' AND ps.owner_id IN (
                  SELECT a.student_id FROM attendance a WHERE a.lecture_session_id = ? AND a.status = 'present')""",
                SUBSCRIPTION, lectureSessionId);
    }

    /** Devices of students who were served questions in the run. */
    List<Subscription> servedIn(long runId) {
        return jdbc.query("SELECT " + COLUMNS + """
                 FROM push_subscriptions ps
                WHERE ps.owner_role = 'STUDENT' AND ps.owner_id IN (
                  SELECT sq.student_id FROM served_questions sq WHERE sq.run_id = ?)""", SUBSCRIPTION, runId);
    }

    /** Devices of the course's lecturers. */
    List<Subscription> lecturersOf(long courseId) {
        return jdbc.query("SELECT " + COLUMNS + """
                 FROM push_subscriptions ps
                WHERE ps.owner_role IN ('LECTURER', 'ADMIN') AND ps.owner_id IN (
                  SELECT cl.lecturer_id FROM course_lecturers cl WHERE cl.course_id = ?)""", SUBSCRIPTION, courseId);
    }

    /** B42: devices of active admin accounts (for system health alerts). */
    List<Subscription> admins() {
        return jdbc.query("SELECT " + COLUMNS + """
                 FROM push_subscriptions ps
                WHERE ps.owner_role = 'ADMIN' AND ps.owner_id IN (
                  SELECT l.id FROM lecturers l WHERE l.role = 'ADMIN' AND l.disabled_at IS NULL)""", SUBSCRIPTION);
    }

    /** {present, flagged} for a lecture session's check-ins. */
    int[] attendanceCounts(long lectureSessionId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*), COALESCE(SUM(flags <> ''), 0) FROM attendance
                WHERE lecture_session_id = ? AND status = 'present'""",
                (rs, n) -> new int[]{rs.getInt(1), rs.getInt(2)}, lectureSessionId);
    }

    /** Lecture sessions whose check-in ended (closed by the lecturer or its window ran out) in (after, upTo]. */
    List<Long> checkInsEnded(Instant after, Instant upTo) {
        return jdbc.queryForList("""
                SELECT id FROM lecture_sessions
                WHERE COALESCE(closed_at, closes_at) > ? AND COALESCE(closed_at, closes_at) <= ?""", Long.class,
                Timestamp.from(after), Timestamp.from(upTo));
    }
}
