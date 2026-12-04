package com.quiz.identity;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** SQL for lecturer invites. Only the SHA-256 of an invite token is stored. */
@Repository
public class InviteRepository {

    public record InviteRow(long id, String email, String createdByName, Instant createdAt, Instant expiresAt,
                            Instant usedAt, Instant revokedAt) {

        public String status(Instant now) {
            if (usedAt != null) {
                return "used";
            }
            if (revokedAt != null) {
                return "revoked";
            }
            return expiresAt.isAfter(now) ? "pending" : "expired";
        }
    }

    private static final RowMapper<InviteRow> ROW = (rs, n) -> new InviteRow(
            rs.getLong("id"), rs.getString("email"), rs.getString("created_by_name"),
            rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("expires_at").toInstant(),
            instant(rs.getTimestamp("used_at")), instant(rs.getTimestamp("revoked_at")));

    private static final String SELECT = "SELECT i.id, i.email, l.display_name AS created_by_name, i.created_at, "
            + "i.expires_at, i.used_at, i.revoked_at FROM invites i JOIN lecturers l ON l.id = i.created_by ";

    private final JdbcTemplate jdbc;

    public InviteRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(String email, String tokenHash, long createdBy, Instant createdAt, Instant expiresAt) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO invites (email, token_hash, created_by, created_at, expires_at) VALUES (?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, email);
            ps.setString(2, tokenHash);
            ps.setLong(3, createdBy);
            ps.setTimestamp(4, Timestamp.from(createdAt));
            ps.setTimestamp(5, Timestamp.from(expiresAt));
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public Optional<InviteRow> findById(long id) {
        return jdbc.query(SELECT + "WHERE i.id = ?", ROW, id).stream().findFirst();
    }

    public Optional<InviteRow> findByTokenHash(String tokenHash) {
        return jdbc.query(SELECT + "WHERE i.token_hash = ?", ROW, tokenHash).stream().findFirst();
    }

    /** Marks a pending invite used. False if it was used, revoked or expired in the meantime. */
    public boolean markUsed(long id, Instant now) {
        Timestamp t = Timestamp.from(now);
        return jdbc.update("UPDATE invites SET used_at = ? WHERE id = ? AND used_at IS NULL AND revoked_at IS NULL "
                + "AND expires_at > ?", t, id, t) == 1;
    }

    public int revokePendingForEmail(String email, Instant now) {
        Timestamp t = Timestamp.from(now);
        return jdbc.update("UPDATE invites SET revoked_at = ? WHERE email = ? AND used_at IS NULL AND revoked_at IS NULL "
                + "AND expires_at > ?", t, email, t);
    }

    public void revoke(long id, Instant now) {
        jdbc.update("UPDATE invites SET revoked_at = ? WHERE id = ? AND used_at IS NULL AND revoked_at IS NULL",
                Timestamp.from(now), id);
    }

    /** Newest first. {@code beforeId} is the cursor (null for the first page); fetches {@code limit} rows. */
    public List<InviteRow> page(String status, Long beforeId, int limit, Instant now) {
        StringBuilder sql = new StringBuilder(SELECT).append("WHERE 1 = 1 ");
        List<Object> args = new ArrayList<>();
        if (beforeId != null) {
            sql.append("AND i.id < ? ");
            args.add(beforeId);
        }
        // Fixed SQL fragments chosen in code; the only values are bound with ?.
        if (status != null) {
            switch (status) {
                case "pending" -> {
                    sql.append("AND i.used_at IS NULL AND i.revoked_at IS NULL AND i.expires_at > ? ");
                    args.add(Timestamp.from(now));
                }
                case "expired" -> {
                    sql.append("AND i.used_at IS NULL AND i.revoked_at IS NULL AND i.expires_at <= ? ");
                    args.add(Timestamp.from(now));
                }
                case "used" -> sql.append("AND i.used_at IS NOT NULL ");
                case "revoked" -> sql.append("AND i.used_at IS NULL AND i.revoked_at IS NOT NULL ");
                default -> throw new IllegalArgumentException("unknown status");
            }
        }
        sql.append("ORDER BY i.id DESC LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), ROW, args.toArray());
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
