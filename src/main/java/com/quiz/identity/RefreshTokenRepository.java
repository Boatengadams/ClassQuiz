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
                               Instant expiresAt, Instant usedAt, Instant revokedAt, String deviceHash) {
    }

    private static final RowMapper<RefreshToken> ROW = (rs, n) -> new RefreshToken(
            rs.getLong("id"), rs.getString("owner_type"), rs.getLong("owner_id"), rs.getString("family_id"),
            rs.getBoolean("passkey_verified"), instant(rs.getTimestamp("expires_at")),
            instant(rs.getTimestamp("used_at")), instant(rs.getTimestamp("revoked_at")), rs.getString("device_hash"));

    private final JdbcTemplate jdbc;

    public RefreshTokenRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long insert(String ownerType, long ownerId, String familyId, String tokenHash, boolean passkeyVerified,
                       Instant expiresAt) {
        return insert(ownerType, ownerId, familyId, tokenHash, passkeyVerified, expiresAt, null);
    }

    /** B52: {@code deviceHash} is the SHA-256 of the browser's cq_device cookie (student passkey sessions only). */
    public long insert(String ownerType, long ownerId, String familyId, String tokenHash, boolean passkeyVerified,
                       Instant expiresAt, String deviceHash) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO refresh_tokens (owner_type, owner_id, family_id, token_hash, passkey_verified, expires_at, "
                            + "device_hash) VALUES (?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, ownerType);
            ps.setLong(2, ownerId);
            ps.setString(3, familyId);
            ps.setString(4, tokenHash);
            ps.setBoolean(5, passkeyVerified);
            ps.setTimestamp(6, Timestamp.from(expiresAt));
            ps.setString(7, deviceHash);
            return ps;
        }, keys);
        return keys.getKey().longValue();
    }

    /** A live passkey-verified session of a student, with the browser it belongs to (null before B52). */
    public record LiveDevice(String familyId, String deviceHash) {
    }

    /**
     * B52: the student's live passkey-verified sessions (a session is live while any of its tokens is). A locking
     * read, so it sees sessions another sign-in committed while this transaction waited for the student's lock
     * (a plain read would see the transaction's older snapshot under REPEATABLE READ).
     */
    public List<LiveDevice> liveVerifiedDevices(long studentId, Instant now) {
        java.util.Map<String, String> families = new java.util.LinkedHashMap<>();
        jdbc.query("SELECT family_id, device_hash FROM refresh_tokens "
                        + "WHERE owner_type = 'STUDENT' AND owner_id = ? AND passkey_verified = TRUE "
                        + "AND revoked_at IS NULL AND expires_at > ? FOR UPDATE",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    String hash = rs.getString("device_hash");
                    families.merge(rs.getString("family_id"), hash == null ? "" : hash,
                            (a, b) -> a.isEmpty() ? b : a);
                },
                studentId, Timestamp.from(now));
        return families.entrySet().stream()
                .map(e -> new LiveDevice(e.getKey(), e.getValue().isEmpty() ? null : e.getValue())).toList();
    }

    /** B52: true while the session (family) of this owner still has an unrevoked, unexpired token. */
    public boolean familyLive(String ownerType, long ownerId, String familyId, Instant now) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM refresh_tokens WHERE owner_type = ? AND owner_id = ? "
                + "AND family_id = ? AND revoked_at IS NULL AND expires_at > ?", Integer.class, ownerType, ownerId,
                familyId, Timestamp.from(now));
        return n != null && n > 0;
    }

    public Optional<RefreshToken> findByHash(String tokenHash) {
        return jdbc.query("SELECT id, owner_type, owner_id, family_id, passkey_verified, expires_at, used_at, revoked_at, "
                + "device_hash FROM refresh_tokens WHERE token_hash = ?", ROW, tokenHash).stream().findFirst();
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
