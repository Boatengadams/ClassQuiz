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
import java.util.List;
import java.util.Optional;

/** SQL for rotating refresh tokens. Only SHA-256 hashes are stored, never the tokens. */
@Repository
public class RefreshTokenRepository {

    public record RefreshToken(long id, String ownerType, long ownerId, String familyId, boolean passkeyVerified,
                               Instant expiresAt, Instant usedAt, Instant revokedAt) {
    }

    private static final RowMapper<RefreshToken> ROW = (rs, n) -> new RefreshToken(
            rs.getLong("id"), rs.getString("owner_type"), rs.getLong("owner_id"), rs.getString("family_id"),
            rs.getBoolean("passkey_verified"), instant(rs.getTimestamp("expires_at")),
            instant(rs.getTimestamp("used_at")), instant(rs.getTimestamp("revoked_at")));

    private final JdbcTemplate jdbc;

    public RefreshTokenRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(String ownerType, long ownerId, String familyId, String tokenHash, boolean passkeyVerified,
                       Instant expiresAt) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO refresh_tokens (owner_type, owner_id, family_id, token_hash, passkey_verified, expires_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, ownerType);
            ps.setLong(2, ownerId);
            ps.setString(3, familyId);
            ps.setString(4, tokenHash);
            ps.setBoolean(5, passkeyVerified);
            ps.setTimestamp(6, Timestamp.from(expiresAt));
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    public Optional<RefreshToken> findByHash(String tokenHash) {
        return jdbc.query("SELECT id, owner_type, owner_id, family_id, passkey_verified, expires_at, used_at, revoked_at "
                + "FROM refresh_tokens WHERE token_hash = ?", ROW, tokenHash).stream().findFirst();
    }

    /** Marks the token used. False when it was already used or revoked (a concurrent or repeated refresh). */
    public boolean markUsed(long id, Instant now) {
        return jdbc.update("UPDATE refresh_tokens SET used_at = ? WHERE id = ? AND used_at IS NULL AND revoked_at IS NULL",
                Timestamp.from(now), id) == 1;
    }

    public void setReplacedBy(long id, long replacementId) {
        jdbc.update("UPDATE refresh_tokens SET replaced_by = ? WHERE id = ?", replacementId, id);
    }

    public int revokeFamily(String familyId, Instant now) {
        return jdbc.update("UPDATE refresh_tokens SET revoked_at = ? WHERE family_id = ? AND revoked_at IS NULL",
                Timestamp.from(now), familyId);
    }

    /**
     * B48: one owner's signed-in devices: refresh families whose newest token is still usable (not used, revoked or
     * expired), the most recently used first (by that token's time, then id).
     */
    public List<String> liveFamilies(String ownerType, long ownerId, Instant now) {
        return jdbc.queryForList("SELECT family_id FROM refresh_tokens WHERE owner_type = ? AND owner_id = ? "
                + "AND used_at IS NULL AND revoked_at IS NULL AND expires_at > ? "
                + "GROUP BY family_id ORDER BY MAX(created_at) DESC, MAX(id) DESC",
                String.class, ownerType, ownerId, Timestamp.from(now));
    }

    /** Ends every session of one owner (unlink, passkey reset). */
    public int revokeOwner(String ownerType, long ownerId, Instant now) {
        return jdbc.update("UPDATE refresh_tokens SET revoked_at = ? WHERE owner_type = ? AND owner_id = ? "
                + "AND revoked_at IS NULL", Timestamp.from(now), ownerType, ownerId);
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
