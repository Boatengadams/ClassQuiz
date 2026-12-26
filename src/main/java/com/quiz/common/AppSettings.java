package com.quiz.common;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.quiz.common.AuditService.Actor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * B63: limits the admin can change without a deploy. Each {@link Setting} has a default (from code, or from the
 * server's configuration for the ones that already had a property) and a range; an admin's change is stored, audited
 * with the old and new value and a reason, and read through a 30-second cache, so it takes effect within 30 s on
 * every server.
 */
@Service
public class AppSettings {

    public enum Setting {
        CHECKIN_MAX_ACCURACY_M("Most GPS inaccuracy a check-in accepts", "m", 50, 10, 200),
        CHECKIN_FLAG_ACCURACY_M("GPS inaccuracy that flags a check-in", "m", 30, 5, 200),
        CHECKIN_MAX_FAILURES("Failed check-in tries per lecture", "tries", 5, 1, 20),
        CHECKIN_LAST_MINUTE_S("Flag check-ins this close to the end", "s", 60, 0, 600),
        LECTURE_DEFAULT_WINDOW_MIN("Check-in window when the lecturer doesn't choose", "min", 10, 2, 60),
        CODE_DEFAULT_ROTATE_S("Code change interval when the lecturer doesn't choose", "s", 60, 30, 300),
        QUIZ_LAP_GRACE_S("Extra time before the next lap opens on its own", "s", 60, 0, 600),
        QUIZ_IDLE_END_MIN("A quiz with nothing happening ends after", "min", 30, 5, 240),
        AI_MONTHLY_CAP("AI question generations per lecturer per month", "count", 30, 0, 1000),
        AI_COACH_MONTHLY("AI coach notes per lecturer per month", "count", 300, 0, 5000);

        public final String label;
        public final String unit;
        final int codeDefault;
        public final int min;
        public final int max;

        Setting(String label, String unit, int codeDefault, int min, int max) {
            this.label = label;
            this.unit = unit;
            this.codeDefault = codeDefault;
            this.min = min;
            this.max = max;
        }

        /** The contract's name: lower_snake_case. */
        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Optional<Setting> of(String key) {
            return Arrays.stream(values()).filter(s -> s.key().equals(key)).findFirst();
        }
    }

    public record View(String name, String label, String unit, int value, int defaultValue, int min, int max,
                       String updatedAt, String updatedBy) {
    }

    private record Stored(int value, String updatedAt, String updatedBy) {
    }

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Clock clock;
    private final Map<Setting, Integer> configured = new HashMap<>();
    private final Cache<Setting, Optional<Integer>> cache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(30)).build();

    public AppSettings(JdbcTemplate jdbc, AuditService audit, Clock clock,
                       @Value("${app.quiz.lap-grace:1m}") Duration lapGrace,
                       @Value("${app.quiz.idle-end:30m}") Duration idleEnd,
                       @Value("${app.ai.monthly-cap:-1}") int aiCap,
                       @Value("${app.ai.coach-monthly-notes:300}") int coachMonthly) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        // settings that already had a server property keep it as their default
        configured.put(Setting.QUIZ_LAP_GRACE_S, (int) lapGrace.toSeconds());
        configured.put(Setting.QUIZ_IDLE_END_MIN, (int) idleEnd.toMinutes());
        if (aiCap >= 0) {
            configured.put(Setting.AI_MONTHLY_CAP, aiCap);
        }
        configured.put(Setting.AI_COACH_MONTHLY, coachMonthly);
    }

    public int defaultOf(Setting s) {
        return configured.getOrDefault(s, s.codeDefault);
    }

    /** The value in force now. */
    public int get(Setting s) {
        return cache.get(s, k -> jdbc.query("SELECT value FROM app_settings WHERE name = ?",
                (rs, n) -> rs.getInt(1), k.key()).stream().findFirst()).orElse(defaultOf(s));
    }

    public List<View> list() {
        Map<String, Stored> stored = new HashMap<>();
        jdbc.query("SELECT a.name, a.value, a.updated_at, l.display_name FROM app_settings a "
                + "LEFT JOIN lecturers l ON l.id = a.updated_by", rs -> {
            stored.put(rs.getString(1), new Stored(rs.getInt(2), rs.getTimestamp(3).toInstant().toString(),
                    rs.getString(4)));
        });
        return Arrays.stream(Setting.values()).map(s -> {
            Stored row = stored.get(s.key());
            return new View(s.key(), s.label, s.unit, row == null ? defaultOf(s) : row.value(), defaultOf(s), s.min,
                    s.max, row == null ? null : row.updatedAt(), row == null ? null : row.updatedBy());
        }).toList();
    }

    @Transactional
    public View update(long adminId, String key, int value, String reason) {
        Setting s = Setting.of(key).orElseThrow(() -> ApiException.notFound("setting_not_found", "No such setting."));
        if (value < s.min || value > s.max) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "setting_out_of_range",
                    "Choose a value from " + s.min + " to " + s.max + ".", Map.of("min", s.min, "max", s.max));
        }
        int old = get(s);
        jdbc.update("INSERT INTO app_settings (name, value, updated_by, updated_at) VALUES (?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE value = VALUES(value), updated_by = VALUES(updated_by), "
                + "updated_at = VALUES(updated_at)", s.key(), value, adminId, Timestamp.from(clock.instant()));
        cache.invalidate(s);
        audit.record(new Actor("ADMIN", String.valueOf(adminId)), "settings.changed", "setting:" + s.key(),
                reason.strip(), Map.of("old", old, "new", value));
        return list().stream().filter(v -> v.name().equals(s.key())).findFirst().orElseThrow();
    }
}
