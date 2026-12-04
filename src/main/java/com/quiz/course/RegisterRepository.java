package com.quiz.course;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** SQL for register rows and students. Every query is scoped to one course. */
@Repository
public class RegisterRepository {

    /** A stored row. {@code refId} stays on the server: it is only compared, never returned. */
    record Row(long id, long courseId, String name, String refId, String indexNumber) {

        @Override
        public String toString() {
            return "Row[id=" + id + ", courseId=" + courseId + ", indexNumber=" + indexNumber + "]";
        }
    }

    /** A row to insert. */
    record NewRow(String name, String refId, String indexNumber) {

        @Override
        public String toString() {
            return "NewRow[name=" + name + ", refId=***, indexNumber=" + indexNumber + "]";
        }
    }

    private static final RowMapper<Row> MAPPER = (rs, n) -> new Row(
            rs.getLong("id"), rs.getLong("course_id"), rs.getString("name"), rs.getString("ref_id"),
            rs.getString("index_number"));

    private final JdbcTemplate jdbc;

    public RegisterRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Locks the course row until the transaction ends, so register writes to one course run one at a time. */
    public void lockCourse(long courseId) {
        jdbc.query("SELECT id FROM courses WHERE id = ? FOR UPDATE", rs -> null, courseId);
    }

    public Optional<Row> find(long courseId, long rowId) {
        return jdbc.query("SELECT * FROM register_rows WHERE id = ? AND course_id = ?", MAPPER, rowId, courseId)
                .stream().findFirst();
    }

    /** The name of a row of this course, for the keyset cursor. */
    public Optional<String> nameOf(long courseId, long rowId) {
        return jdbc.queryForList("SELECT name FROM register_rows WHERE id = ? AND course_id = ?", String.class,
                rowId, courseId).stream().findFirst();
    }

    /**
     * One page sorted by name, then id. {@code after} is the last (name, id) of the previous page, or null.
     * {@code q} filters by name or index number (substring, case-insensitive); null for all.
     */
    public List<Row> page(long courseId, String q, String afterName, Long afterId, int limit) {
        StringBuilder sql = new StringBuilder("SELECT * FROM register_rows WHERE course_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(courseId);
        appendFilter(sql, args, q);
        if (afterId != null) {
            sql.append(" AND (name > ? OR (name = ? AND id > ?))");
            args.add(afterName);
            args.add(afterName);
            args.add(afterId);
        }
        sql.append(" ORDER BY name, id LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), MAPPER, args.toArray());
    }

    public int count(long courseId, String q) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM register_rows WHERE course_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(courseId);
        appendFilter(sql, args, q);
        Integer n = jdbc.queryForObject(sql.toString(), Integer.class, args.toArray());
        return n == null ? 0 : n;
    }

    private static void appendFilter(StringBuilder sql, List<Object> args, String q) {
        if (q == null) {
            return;
        }
        String like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        sql.append(" AND (name LIKE ? OR index_number LIKE ?)");
        args.add(like);
        args.add(like);
    }

    /** True when another row of this course has this index number (compared case-insensitively). */
    public boolean indexTaken(long courseId, String indexNumber, Long exceptRowId) {
        return exists("index_number", courseId, indexNumber, exceptRowId);
    }

    /** True when another row of this course has this ref ID (compared case-insensitively). */
    public boolean refTaken(long courseId, String refId, Long exceptRowId) {
        return exists("ref_id", courseId, refId, exceptRowId);
    }

    private boolean exists(String column, long courseId, String value, Long exceptRowId) {
        // column is one of two fixed names chosen in code, never user input.
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM register_rows WHERE course_id = ? AND " + column + " = ? AND id <> ?",
                Integer.class, courseId, value, exceptRowId == null ? -1L : exceptRowId);
        return n != null && n > 0;
    }

    /** This course's index numbers and ref IDs, in lower case, for checking an import. */
    public Set<String> indexNumbers(long courseId) {
        return lowerSet(jdbc.queryForList("SELECT index_number FROM register_rows WHERE course_id = ?",
                String.class, courseId));
    }

    public Set<String> refIds(long courseId) {
        return lowerSet(jdbc.queryForList("SELECT ref_id FROM register_rows WHERE course_id = ?", String.class,
                courseId));
    }

    private static Set<String> lowerSet(List<String> values) {
        Set<String> set = new HashSet<>();
        values.forEach(v -> set.add(v.toLowerCase(Locale.ROOT)));
        return set;
    }

    public long insert(long courseId, NewRow row) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, courseId);
            ps.setString(2, row.name());
            ps.setString(3, row.refId());
            ps.setString(4, row.indexNumber());
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }

    public void insertAll(long courseId, List<NewRow> rows) {
        jdbc.batchUpdate("INSERT INTO register_rows (course_id, name, ref_id, index_number) VALUES (?, ?, ?, ?)",
                rows, 500, (ps, row) -> {
                    ps.setLong(1, courseId);
                    ps.setString(2, row.name());
                    ps.setString(3, row.refId());
                    ps.setString(4, row.indexNumber());
                });
    }

    public void update(long rowId, String name, String refId, String indexNumber) {
        jdbc.update("UPDATE register_rows SET name = ?, ref_id = ?, index_number = ? WHERE id = ?",
                name, refId, indexNumber, rowId);
    }

    public void delete(long rowId) {
        jdbc.update("DELETE FROM register_rows WHERE id = ?", rowId);
    }

    /** Makes sure a student exists for each index number (existing ones are kept). */
    public void ensureStudents(List<String> indexNumbers) {
        jdbc.batchUpdate("INSERT IGNORE INTO students (index_number) VALUES (?)", indexNumbers, 500,
                (ps, index) -> ps.setString(1, index));
    }
}
