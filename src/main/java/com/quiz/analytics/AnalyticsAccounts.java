package com.quiz.analytics;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;

/**
 * B41: each account's random analytics ID and its "Share usage data" switch. This table is the only link between
 * an account and its events; it is used to store events and to delete them, and never returned by any route.
 * {@code ownerType} is STUDENT or LECTURER (lecturers, admins and TAs share the lecturers table).
 */
@Repository
public class AnalyticsAccounts {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;

    public AnalyticsAccounts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The switch; on when the account has never set it. */
    public boolean shareUsage(String ownerType, long ownerId) {
        return jdbc.query("SELECT share_usage FROM analytics_ids WHERE owner_type = ? AND owner_id = ?",
                (rs, n) -> rs.getBoolean(1), ownerType, ownerId).stream().findFirst().orElse(true);
    }

    @Transactional
    public void setShareUsage(String ownerType, long ownerId, boolean share) {
        idFor(ownerType, ownerId);
        jdbc.update("UPDATE analytics_ids SET share_usage = ? WHERE owner_type = ? AND owner_id = ?", share,
                ownerType, ownerId);
    }

    /** The account's analytics ID, made on first use. */
    @Transactional
    public String idFor(String ownerType, long ownerId) {
        jdbc.update("INSERT IGNORE INTO analytics_ids (owner_type, owner_id, analytics_id) VALUES (?, ?, ?)",
                ownerType, ownerId, newId());
        return jdbc.queryForObject("SELECT analytics_id FROM analytics_ids WHERE owner_type = ? AND owner_id = ?",
                String.class, ownerType, ownerId);
    }

    /** Deletes the account's events and its analytics ID (unlink, TA removal). Returns the events deleted. */
    @Transactional
    public int forget(String ownerType, long ownerId) {
        int events = jdbc.update("DELETE e FROM analytics_events e JOIN analytics_ids a "
                + "ON a.analytics_id = e.analytics_id WHERE a.owner_type = ? AND a.owner_id = ?", ownerType, ownerId);
        jdbc.update("DELETE FROM analytics_ids WHERE owner_type = ? AND owner_id = ?", ownerType, ownerId);
        return events;
    }

    /** Raw events and API timings received before {@code before}. Returns the events deleted. */
    @Transactional
    public int purgeBefore(Instant before) {
        Timestamp t = Timestamp.from(before);
        jdbc.update("DELETE FROM api_timings WHERE minute < ?", t);
        return jdbc.update("DELETE FROM analytics_events WHERE received_at < ?", t);
    }

    private static String newId() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
