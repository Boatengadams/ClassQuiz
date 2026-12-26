package com.quiz.analytics;

import com.quiz.analytics.AdminActivityRepository.Activity;
import com.quiz.analytics.AdminActivityRepository.Live;
import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.Paging;
import com.quiz.common.Paging.Page;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** B62: the admin's activity log and live monitor. Admin only; reading the log is itself audited. */
@RestController
@Validated
@PreAuthorize("hasRole('ADMIN')")
public class AdminActivityController {

    public record ActivityRow(String id, String at, String actorType, String actorId, String actorName, String action,
                              String target, String reason, Map<String, Object> details) {
    }

    public record LiveQuiz(String runId, String title, int unlockedLap, int laps, int playing) {
    }

    public record LiveLectureSummary(String lectureSessionId, String courseCode, String courseTitle, String venueName,
                                     String lecturerName, String opensAt, String closesAt, boolean checkInOpen,
                                     int checkedIn, int registerSize, int flagged, LiveQuiz quiz) {
    }

    private final AdminActivityRepository repo;
    private final AuditService audit;
    private final ObjectMapper mapper;
    private final Clock clock;

    public AdminActivityController(AdminActivityRepository repo, AuditService audit, ObjectMapper mapper, Clock clock) {
        this.repo = repo;
        this.audit = audit;
        this.mapper = mapper;
        this.clock = clock;
    }

    @GetMapping("/admin/activity")
    public Page<ActivityRow> activity(
            @RequestParam(required = false) @Pattern(regexp = "ADMIN|LECTURER|TA|STUDENT|SYSTEM|ANONYMOUS|GOOGLE") String actorType,
            @RequestParam(required = false) @Size(max = 64) String actorId,
            @RequestParam(required = false) @Size(max = 60) String action,
            @RequestParam(required = false) @Size(max = 255) String target,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) String cursor,
            @AuthenticationPrincipal Jwt jwt) {
        List<Activity> rows = repo.page(blank(actorType), blank(actorId), blank(action), blank(target), date(from, 0),
                date(to, 1), Paging.decode(cursor), limit);
        Map<String, Object> filters = new HashMap<>();
        filters.put("actorType", actorType);
        filters.put("action", action);
        filters.put("target", target);
        filters.values().removeIf(v -> v == null);
        audit.record(new Actor("ADMIN", jwt.getSubject()), "admin.activity_viewed", null, null,
                filters.isEmpty() ? null : filters);
        Page<Activity> page = Paging.page(rows, limit, Activity::id);
        return new Page<>(page.items().stream().map(this::view).toList(), page.nextCursor());
    }

    @GetMapping("/admin/live")
    public List<LiveLectureSummary> live() {
        return repo.live(clock.instant()).stream().map(AdminActivityController::view).toList();
    }

    private ActivityRow view(Activity a) {
        Map<String, Object> details = null;
        if (a.detailsJson() != null) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> parsed = mapper.readValue(a.detailsJson(), Map.class);
                details = parsed;
            } catch (RuntimeException e) {
                details = Map.of("raw", a.detailsJson());
            }
        }
        return new ActivityRow(String.valueOf(a.id()), a.at().toString(), a.actorType(), a.actorId(), a.actorName(),
                a.action(), a.target(), a.reason(), details);
    }

    private static LiveLectureSummary view(Live l) {
        LiveQuiz quiz = l.runId() == null ? null : new LiveQuiz(String.valueOf(l.runId()), l.quizTitle(),
                l.unlockedLap(), l.laps(), l.playing());
        return new LiveLectureSummary(String.valueOf(l.sessionId()), l.courseCode(), l.courseTitle(), l.venueName(),
                l.lecturerName(), l.opensAt().toString(), l.closesAt().toString(), l.checkInOpen(), l.checkedIn(),
                l.registerSize(), l.flagged(), quiz);
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static Instant date(String value, int plusDays) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value).plusDays(plusDays).atStartOfDay().toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("validation_failed", "Dates use the form 2026-12-05.");
        }
    }
}
