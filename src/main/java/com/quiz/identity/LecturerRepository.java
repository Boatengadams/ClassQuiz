package com.quiz.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Optional;

/** SQL for lecturer and admin accounts (table {@code lecturers}). */
@Repository
public class LecturerRepository {

    public record Lecturer(long id, String email, String passwordHash, String displayName, String role) {

        @Override
        public String toString() {
            return "Lecturer[id=" + id + ", role=" + role + "]";
        }
    }

    private static final RowMapper<Lecturer> ROW = (rs, n) -> new Lecturer(
            rs.getLong("id"), rs.getString("email"), rs.getString("password_hash"),
            rs.getString("display_name"), rs.getString("role"));

    private static final String COLUMNS = "SELECT id, email, password_hash, display_name, role FROM lecturers ";

    private final JdbcTemplate jdbc;

    public LecturerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Lecturer> findByEmail(String email) {
        return jdbc.query(COLUMNS + "WHERE email = ?", ROW, email).stream().findFirst();
    }

    /** Locks the account's row until the transaction ends, so two sign-ins at once count each other's devices. */
    public void lock(long id) {
        jdbc.queryForList("SELECT id FROM lecturers WHERE id = ? FOR UPDATE", Long.class, id);
    }

    public Optional<Lecturer> findById(long id) {
        return jdbc.query(COLUMNS + "WHERE id = ?", ROW, id).stream().findFirst();
    }

    public boolean emailExists(String email) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM lecturers WHERE email = ?", Integer.class, email);
        return n != null && n > 0;
    }

    public boolean anyAdmin() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM lecturers WHERE role = 'ADMIN'", Integer.class);
        return n != null && n > 0;
    }

    public long insert(String email, String passwordHash, String displayName, String role) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO lecturers (email, password_hash, display_name, role) VALUES (?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, email);
            ps.setString(2, passwordHash);
            ps.setString(3, displayName);
            ps.setString(4, role);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public void updateDisplayName(long id, String displayName) {
        jdbc.update("UPDATE lecturers SET display_name = ? WHERE id = ?", displayName, id);
    }

    /** One lecturer account for the admin's course screens: never the password hash. */
    public record LecturerAccount(String id, String name, String email) {
    }

    /** Every lecturer account (not the admin), ordered by name. */
    public java.util.List<LecturerAccount> lecturerAccounts() {
        return jdbc.query("SELECT id, display_name, email FROM lecturers WHERE role = 'LECTURER' "
                        + "ORDER BY display_name, id",
                (rs, n) -> new LecturerAccount(String.valueOf(rs.getLong(1)), rs.getString(2), rs.getString(3)));
    }

    public void updatePasswordHash(long id, String passwordHash) {
        jdbc.update("UPDATE lecturers SET password_hash = ? WHERE id = ?", passwordHash, id);
    }
}
