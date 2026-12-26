package com.quiz.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** SQL for teaching assistants (B46): TA accounts, their course ticks and their invites' courses. */
@Repository
public class AssistantRepository {

    /** One course, as the assistant screens show it. */
    public record CourseRef(String id, String code, String title) {
    }

    /** An active TA account (never the password hash). */
    public record AssistantRow(long id, String name, String email, long lecturerId, String lecturerName,
                               Instant createdAt, boolean mayExport) {
    }

    private static final RowMapper<AssistantRow> ROW = (rs, n) -> new AssistantRow(
            rs.getLong("id"), rs.getString("display_name"), rs.getString("email"), rs.getLong("lecturer_id"),
            rs.getString("lecturer_name"), rs.getTimestamp("created_at").toInstant(), rs.getBoolean("may_export"));

    private static final String SELECT = "SELECT t.id, t.display_name, t.email, t.lecturer_id, "
            + "o.display_name AS lecturer_name, t.created_at, t.may_export FROM lecturers t JOIN lecturers o ON o.id = t.lecturer_id "
            + "WHERE t.role = 'TA' AND t.disabled_at IS NULL ";

    private final JdbcTemplate jdbc;

    public AssistantRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** True when the lecturer is one of the course's own lecturers (a TA's help doesn't count here). */
    public boolean lecturerTeaches(long lecturerId, long courseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM course_lecturers WHERE course_id = ? AND lecturer_id = ?)",
                Boolean.class, courseId, lecturerId));
    }

    public List<AssistantRow> assistantsOf(long lecturerId) {
        return jdbc.query(SELECT + "AND t.lecturer_id = ? ORDER BY t.display_name, t.id", ROW, lecturerId);
    }

    public List<AssistantRow> all() {
        return jdbc.query(SELECT + "ORDER BY t.display_name, t.id", ROW);
    }

    public Optional<AssistantRow> find(long taId) {
        return jdbc.query(SELECT + "AND t.id = ?", ROW, taId).stream().findFirst();
    }

    /** Replaces the TA's ticks. */
    public void setCourses(long taId, Collection<Long> courseIds) {
        jdbc.update("DELETE FROM course_assistants WHERE ta_id = ?", taId);
        for (long courseId : courseIds) {
            jdbc.update("INSERT IGNORE INTO course_assistants (course_id, ta_id) VALUES (?, ?)", courseId, taId);
        }
    }

    /** At sign-up: the invite's courses that its lecturer still teaches. */
    public void tickInviteCourses(long taId, InviteRepository.InviteRow invite) {
        jdbc.update("INSERT IGNORE INTO course_assistants (course_id, ta_id) "
                + "SELECT ic.course_id, ? FROM invite_courses ic JOIN course_lecturers cl "
                + "ON cl.course_id = ic.course_id AND cl.lecturer_id = ? WHERE ic.invite_id = ?",
                taId, invite.createdBy(), invite.id());
    }

    /** The courses each TA can work on now (ticked, and still taught by their lecturer), by code. */
    public Map<Long, List<CourseRef>> courses(Collection<Long> taIds) {
        return grouped("SELECT cs.staff_id AS owner, c.id, c.code, c.title FROM course_staff cs "
                + "JOIN courses c ON c.id = cs.course_id JOIN lecturers t ON t.id = cs.staff_id AND t.role = 'TA' "
                + "WHERE cs.staff_id IN (%s) ORDER BY c.code, c.id", taIds);
    }

    /** The courses each invite is for, by code. */
    public Map<Long, List<CourseRef>> inviteCourses(Collection<Long> inviteIds) {
        return grouped("SELECT ic.invite_id AS owner, c.id, c.code, c.title FROM invite_courses ic "
                + "JOIN courses c ON c.id = ic.course_id WHERE ic.invite_id IN (%s) ORDER BY c.code, c.id", inviteIds);
    }

    /** {@code sql} has one {@code %s} for the id placeholders (fixed SQL; the ids are bound with ?). */
    private Map<Long, List<CourseRef>> grouped(String sql, Collection<Long> ids) {
        Map<Long, List<CourseRef>> out = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        String marks = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        jdbc.query(sql.formatted(marks), rs -> {
            out.computeIfAbsent(rs.getLong("owner"), k -> new ArrayList<>()).add(new CourseRef(
                    String.valueOf(rs.getLong("id")), rs.getString("code"), rs.getString("title")));
        }, ids.toArray());
        return out;
    }

    /** B65: the lecturer's switch for whether this TA may download attendance exports. */
    public void setMayExport(long taId, boolean mayExport) {
        jdbc.update("UPDATE lecturers SET may_export = ? WHERE id = ? AND role = 'TA'", mayExport, taId);
    }
}
