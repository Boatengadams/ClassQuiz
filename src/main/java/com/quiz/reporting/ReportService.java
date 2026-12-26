package com.quiz.reporting;

import com.quiz.course.CourseAccess;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.reporting.AttendanceSheet.Session;
import com.quiz.reporting.AttendanceSheet.Student;
import com.quiz.reporting.ReportDtos.QuizReport;
import com.quiz.reporting.ReportRepository.CourseRef;
import com.quiz.reporting.ReportRepository.RunRef;
import com.quiz.reporting.ReportRepository.Served;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/**
 * The attendance export for the allowance office and the quiz report. A lecturer reaches only the courses they
 * teach and their runs, an admin any; anything else is a 404 that gives no hint it exists. Every export is audited.
 */
@Service
class ReportService {

    static final int MAX_RANGE_DAYS = 366;

    /** The caller: a lecturer or admin id from the access token. */
    record Staff(long id, boolean admin) {

        Actor actor() {
            return new Actor(admin ? "ADMIN" : "LECTURER", String.valueOf(id));
        }
    }

    record Export(String fileName, String contentType, byte[] body) {
    }

    static final String CSV = "text/csv";
    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ReportRepository repo;
    private final AuditService audit;
    private final CourseAccess access;

    ReportService(ReportRepository repo, AuditService audit, CourseAccess access) {
        this.repo = repo;
        this.audit = audit;
        this.access = access;
    }

    Export attendance(Staff me, String courseId, LocalDate from, LocalDate to, String format) {
        if (!"csv".equals(format) && !"xlsx".equals(format)) {
            throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "validation_failed",
                    "The format must be csv or xlsx.", Map.of("fields", Map.of("format", "must be csv or xlsx")));
        }
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            throw ApiException.badRequest("invalid_range",
                    "Choose an end date on or after the start date, at most " + MAX_RANGE_DAYS + " days later.");
        }
        CourseRef course = ownedCourse(me, courseId);
        // B65: a teaching assistant exports only when their lecturer has switched it on
        if (!me.admin() && repo.isAssistantWithoutExport(me.id())) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "export_not_allowed",
                    "Your lecturer hasn't let you download exports. Ask them to switch it on.");
        }
        List<Session> sessions = repo.sessions(course.id(), from.atStartOfDay().toInstant(ZoneOffset.UTC),
                to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        List<Student> students = repo.register(course.id());
        AttendanceSheet sheet = AttendanceSheet.build(sessions, students,
                repo.marks(sessions.stream().map(Session::id).toList()));

        String name = "attendance-" + safe(course.code()) + "-" + from + "-" + to + "." + format;
        byte[] body = "csv".equals(format) ? SheetWriter.csv(sheet)
                : SheetWriter.xlsx(sheet, "Attendance " + course.code() + ", " + from + " to " + to + " (UTC)");
        audit.record(me.actor(), "attendance.export", "course:" + course.id(), null,
                Map.of("from", from.toString(), "to", to.toString(), "format", format,
                        "sessions", sessions.size(), "students", students.size()));
        return new Export(name, "csv".equals(format) ? CSV : XLSX, body);
    }

    QuizReport quizReport(Staff me, String runId) {
        long id;
        try {
            id = Long.parseLong(runId);
        } catch (NumberFormatException | NullPointerException e) {
            throw runNotFound();
        }
        RunRef run = repo.run(id).orElseThrow(ReportService::runNotFound);
        if (!access.canManage(me.admin(), me.id(), run.courseId())) {
            throw runNotFound();
        }
        List<Served> served = repo.served(run.id());
        QuizReportBuilder.Figures f = QuizReportBuilder.build(served, repo.questions(run.id()),
                repo.participants(run.id(), run.courseId()));
        return new QuizReport(String.valueOf(run.id()), String.valueOf(run.lectureSessionId()), run.title(),
                run.courseCode(), run.endedAt() == null ? "live" : "ended", run.startedAt().toString(),
                run.endedAt() == null ? null : run.endedAt().toString(), repo.checkedIn(run.lectureSessionId()),
                f.participants(), f.averageAccuracy(), f.averageTimeMs(), f.ranking(), f.topics(), f.laps(),
                f.questions());
    }

    private CourseRef ownedCourse(Staff me, String courseId) {
        long id;
        try {
            id = Long.parseLong(courseId);
        } catch (NumberFormatException | NullPointerException e) {
            throw courseNotFound();
        }
        CourseRef course = repo.course(id).orElseThrow(ReportService::courseNotFound);
        if (!access.canManage(me.admin(), me.id(), course.id())) {
            throw courseNotFound();
        }
        return course;
    }

    /** A course code made safe for a file name: letters, digits, '-' and '_' only. */
    static String safe(String code) {
        String s = code == null ? "" : code.replaceAll("[^A-Za-z0-9_-]+", "_").replaceAll("^_+|_+$", "");
        return s.isEmpty() ? "course" : s;
    }

    private static ApiException courseNotFound() {
        return ApiException.notFound("course_not_found", "No such course.");
    }

    private static ApiException runNotFound() {
        return ApiException.notFound("run_not_found", "No such quiz run.");
    }
}
