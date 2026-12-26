package com.quiz.reporting;

import com.quiz.common.ApiException;
import com.quiz.reporting.TrendRepository.Trend;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;

/**
 * B64: the admin's attendance and quiz-participation trends by course, lecturer or term, as JSON or CSV. Groups
 * whose registers total fewer than {@link #MIN_REGISTER} students are left out, so no row describes one or two people.
 */
@RestController
@Validated
@PreAuthorize("hasRole('ADMIN')")
public class TrendController {

    static final int MIN_REGISTER = 5;

    private final TrendRepository repo;
    private final Clock clock;

    public TrendController(TrendRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    @GetMapping("/admin/reports/trends")
    public ResponseEntity<?> trends(@RequestParam(defaultValue = "course") @Pattern(regexp = "course|lecturer|term") String groupBy,
                                    @RequestParam(required = false) String from,
                                    @RequestParam(required = false) String to,
                                    @RequestParam(defaultValue = "json") @Pattern(regexp = "json|csv") String format) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDate first = date(from, today.minusDays(89));
        LocalDate last = date(to, today);
        if (last.isBefore(first)) {
            throw ApiException.badRequest("validation_failed", "The last date is before the first.");
        }
        List<Trend> rows = repo.trends(groupBy, start(first), start(last.plusDays(1)), MIN_REGISTER);
        if (!"csv".equals(format)) {
            return ResponseEntity.ok(rows);
        }
        StringBuilder csv = new StringBuilder("\"group\",\"lectures\",\"register\",\"attendance rate\",\"quizzes\","
                + "\"participation rate\"\r\n");
        for (Trend t : rows) {
            csv.append(cell(t.label())).append(',').append(cell(String.valueOf(t.lectures()))).append(',')
                    .append(cell(String.valueOf(t.registerSize()))).append(',').append(cell(rate(t.attendanceRate())))
                    .append(',').append(cell(String.valueOf(t.quizzes()))).append(',')
                    .append(cell(rate(t.participationRate()))).append("\r\n");
        }
        String name = "classquiz-trends-" + groupBy + "-" + first + "-to-" + last + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Every cell quoted, and neutralised against spreadsheet formulas. */
    static String cell(String value) {
        return "\"" + CellSafe.text(value).replace("\"", "\"\"") + "\"";
    }

    private static String rate(Double value) {
        return value == null ? "" : String.format(Locale.ROOT, "%.3f", value);
    }

    private static Instant start(LocalDate day) {
        return day.atStartOfDay().toInstant(ZoneOffset.UTC);
    }

    private static LocalDate date(String value, LocalDate fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("validation_failed", "Dates use the form 2026-12-05.");
        }
    }
}
