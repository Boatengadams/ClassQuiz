package com.quiz.reporting;

import com.quiz.common.ApiException;
import com.quiz.reporting.ReportDtos.QuizReport;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/** Reports (api/openapi.yaml, tag "Reports"): the attendance export and the quiz report. */
@RestController
@PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
public class ReportController {

    private final ReportService reports;

    public ReportController(ReportService reports) {
        this.reports = reports;
    }

    @GetMapping("/reports/attendance")
    public ResponseEntity<byte[]> attendance(@RequestParam String courseId,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                             @RequestParam String format, @AuthenticationPrincipal Jwt jwt) {
        ReportService.Export export = reports.attendance(staff(jwt), courseId, from, to, format);
        MediaType type = ReportService.CSV.equals(export.contentType())
                ? new MediaType("text", "csv", StandardCharsets.UTF_8) : MediaType.parseMediaType(export.contentType());
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(export.fileName()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(export.body());
    }

    @GetMapping("/quiz-runs/{runId}/report")
    public QuizReport quizReport(@PathVariable String runId, @AuthenticationPrincipal Jwt jwt) {
        return reports.quizReport(staff(jwt), runId);
    }

    private static ReportService.Staff staff(Jwt jwt) {
        if (!"LECTURER".equals(jwt.getClaimAsString("typ"))) {
            throw ApiException.forbidden("forbidden", "You don't have access to this.");
        }
        try {
            return new ReportService.Staff(Long.parseLong(jwt.getSubject()),
                    "ADMIN".equals(jwt.getClaimAsString("role")));
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized("unauthenticated", "Please sign in.");
        }
    }
}
