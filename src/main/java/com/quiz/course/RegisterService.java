package com.quiz.course;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.Paging;
import com.quiz.course.CourseDtos.ImportReport;
import com.quiz.course.CourseDtos.ImportRow;
import com.quiz.course.CourseDtos.RegisterPage;
import com.quiz.course.CourseDtos.RegisterRow;
import com.quiz.course.CourseDtos.RegisterRowInput;
import com.quiz.course.CourseDtos.RegisterRowUpdate;
import com.quiz.course.RegisterRepository.NewRow;
import com.quiz.course.RegisterRepository.Row;
import com.quiz.common.RateLimiter;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A course's register. Only the course's lecturer or an admin may see or change it. Duplicates are checked
 * against this course only, and nothing about other courses is revealed. The ref ID is never returned.
 */
@Service
public class RegisterService {

    /**
     * A wrong ref for a linked index is an answer to "is this the ref they linked with?", so those attempts are
     * limited per caller and audited even though the request fails.
     */
    static final RateLimiter.Limit REF_MISMATCH = new RateLimiter.Limit("register-ref-mismatch", 10,
            Duration.ofHours(1));

    private final CourseService courses;
    private final RegisterRepository rows;
    private final StudentLinks links;
    private final AuditService audit;
    private final RateLimiter rateLimiter;
    private final TransactionTemplate separateTransaction;

    public RegisterService(CourseService courses, RegisterRepository rows, StudentLinks links, AuditService audit,
                           RateLimiter rateLimiter, PlatformTransactionManager transactions) {
        this.courses = courses;
        this.rows = rows;
        this.links = links;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.separateTransaction = new TransactionTemplate(transactions);
        this.separateTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public RegisterPage list(Caller caller, String courseId, String q, int limit, String cursor) {
        long course = courseOf(caller, courseId);
        String filter = q == null || q.isBlank() ? null : q.trim();
        Long afterId = Paging.decode(cursor);
        String afterName = null;
        if (afterId != null) {
            afterName = rows.nameOf(course, afterId).orElseThrow(
                    () -> ApiException.badRequest("invalid_cursor", "The page cursor is not valid."));
        }
        Paging.Page<Row> page = Paging.page(rows.page(course, filter, afterName, afterId, limit + 1), limit, Row::id);
        Set<String> linked = links.linked(page.items().stream().map(Row::indexNumber).toList());
        List<RegisterRow> items = page.items().stream().map(r -> view(r, linked)).toList();
        return new RegisterPage(items, page.nextCursor(), rows.count(course, filter));
    }

    @Transactional
    public RegisterRow add(Caller caller, String courseId, RegisterRowInput in) {
        long course = courseOf(caller, courseId);
        rows.lockCourse(course);
        NewRow row = new NewRow(in.name().trim(), in.refId(), in.indexNumber());
        checkName(row.name());
        checkFree(course, row.indexNumber(), row.refId(), null);
        if (links.isLinked(row.indexNumber())) {
            useLinkedAttempt(caller, course, List.of(row.indexNumber()));
            if (!links.refMatches(row.indexNumber(), row.refId())) {
                throw rejectMismatch(caller, course, row.indexNumber());
            }
        }
        long id;
        try {
            id = rows.insert(course, row);
        } catch (DuplicateKeyException race) {
            throw duplicate(race);
        }
        rows.ensureStudents(List.of(row.indexNumber()));
        audit.record(caller.actor(), "register.add", "register_row:" + id, null,
                Map.of("courseId", String.valueOf(course), "indexNumber", row.indexNumber()));
        return view(rows.find(course, id).orElseThrow());
    }

    @Transactional
    public RegisterRow update(Caller caller, String courseId, String rowId, RegisterRowUpdate in) {
        long course = courseOf(caller, courseId);
        rows.lockCourse(course);
        Row old = rows.find(course, parseRowId(rowId)).orElseThrow(RegisterService::rowNotFound);
        String name = in.name().trim();
        checkName(name);
        String index = in.indexNumber();
        boolean indexChanged = !index.equals(old.indexNumber());
        boolean refChanged = in.refId() != null && !in.refId().equals(old.refId());
        String reason = in.reason() == null || in.reason().isBlank() ? null : in.reason().trim();
        if ((indexChanged || refChanged) && links.isLinked(old.indexNumber())) {
            if (!caller.admin()) {
                throw ApiException.forbidden("student_linked",
                        "This student has linked their account. Ask an admin to change their index or ref.");
            }
            if (reason == null) {
                throw ApiException.badRequest("reason_required",
                        "Give a reason for changing a linked student's index or ref.");
            }
        }
        String ref = refChanged ? in.refId() : old.refId();
        checkFree(course, index, ref, old.id());
        // Moving a row onto a linked student's index needs their linked ref. Only an admin with a reason may
        // correct a linked student's own row (same index) to another ref.
        boolean adminCorrectingOwnRow = caller.admin() && reason != null && !indexChanged;
        if ((indexChanged || refChanged) && !adminCorrectingOwnRow && links.isLinked(index)) {
            useLinkedAttempt(caller, course, List.of(index));
            if (!links.refMatches(index, ref)) {
                throw rejectMismatch(caller, course, index);
            }
        }
        try {
            rows.update(old.id(), name, ref, index);
        } catch (DuplicateKeyException race) {
            throw duplicate(race);
        }
        if (indexChanged) {
            rows.ensureStudents(List.of(index));
        }
        Map<String, Object> details = new HashMap<>();
        details.put("courseId", String.valueOf(course));
        details.put("previousName", old.name());
        details.put("name", name);
        details.put("previousIndexNumber", old.indexNumber());
        details.put("indexNumber", index);
        details.put("refChanged", refChanged);
        audit.record(caller.actor(), "register.update", "register_row:" + old.id(), reason, details);
        return view(rows.find(course, old.id()).orElseThrow());
    }

    @Transactional
    public void remove(Caller caller, String courseId, String rowId, String reasonText) {
        long course = courseOf(caller, courseId);
        rows.lockCourse(course);
        Row old = rows.find(course, parseRowId(rowId)).orElseThrow(RegisterService::rowNotFound);
        String reason = reasonText == null || reasonText.isBlank() ? null : reasonText.trim();
        if (links.isLinked(old.indexNumber())) {
            if (!caller.admin()) {
                throw ApiException.forbidden("student_linked",
                        "This student has linked their account. Ask an admin to remove them.");
            }
            if (reason == null) {
                throw ApiException.badRequest("reason_required", "Give a reason for removing a linked student.");
            }
        }
        rows.delete(old.id());
        audit.record(caller.actor(), "register.remove", "register_row:" + old.id(), reason,
                Map.of("courseId", String.valueOf(course), "indexNumber", old.indexNumber()));
    }

    /** Imports the good rows of a CSV and reports every row. Bad and duplicate rows are skipped. */
    @Transactional
    public ImportReport importCsv(Caller caller, String courseId, byte[] file, String filename) {
        long course = courseOf(caller, courseId);
        List<RegisterCsv.Line> lines = RegisterCsv.read(file, filename);
        rows.lockCourse(course);
        Set<String> courseIndexes = rows.indexNumbers(course);
        Set<String> courseRefs = rows.refIds(course);
        Set<String> fileIndexes = new HashSet<>();
        Set<String> fileRefs = new HashSet<>();
        List<NewRow> accepted = new ArrayList<>();
        List<ImportRow> report = new ArrayList<>();
        List<String> mismatched = new ArrayList<>();
        boolean attemptUsed = false;
        Set<String> linkedIndexes = links.linked(lines.stream()
                .filter(l -> l.problem() == null).map(RegisterCsv.Line::indexNumber).toList());
        for (RegisterCsv.Line line : lines) {
            String problem = line.problem();
            String index = line.indexNumber().toLowerCase(Locale.ROOT);
            String ref = line.refId().toLowerCase(Locale.ROOT);
            if (problem == null) {
                if (fileIndexes.contains(index) || fileRefs.contains(ref)) {
                    problem = "duplicate_in_file";
                } else if (courseIndexes.contains(index)) {
                    problem = "duplicate_index";
                } else if (courseRefs.contains(ref)) {
                    problem = "duplicate_ref";
                } else if (linkedIndexes.contains(index)) {
                    // B50: one attempt for the whole import, before its first ref is checked, then one per wrong ref
                    if (!attemptUsed) {
                        useLinkedAttempt(caller, course, List.of(line.indexNumber()));
                        attemptUsed = true;
                    }
                    if (!links.refMatches(line.indexNumber(), line.refId())) {
                        mismatched.add(line.indexNumber());
                        useLinkedAttempt(caller, course, mismatched);
                        problem = "ref_mismatch_linked";
                    }
                }
            }
            if (!line.indexNumber().isEmpty()) {
                fileIndexes.add(index);
            }
            if (!line.refId().isEmpty()) {
                fileRefs.add(ref);
            }
            String shownIndex = line.indexNumber().isEmpty() ? null : line.indexNumber();
            if (problem == null) {
                accepted.add(new NewRow(line.name(), line.refId(), line.indexNumber()));
                report.add(new ImportRow(line.row(), shownIndex, "imported", null));
            } else {
                report.add(new ImportRow(line.row(), shownIndex, "skipped", problem));
            }
        }
        if (!accepted.isEmpty()) {
            rows.insertAll(course, accepted);
            rows.ensureStudents(accepted.stream().map(NewRow::indexNumber).toList());
        }
        int skipped = report.size() - accepted.size();
        audit.record(caller.actor(), "register.import", "course:" + course, null,
                Map.of("imported", accepted.size(), "skipped", skipped, "rows", report.size(),
                        "refMismatchIndexNumbers", mismatched));
        return new ImportReport(accepted.size(), skipped, report);
    }

    private long courseOf(Caller caller, String courseId) {
        return Long.parseLong(courses.get(caller, courseId).id());
    }

    private void checkFree(long course, String index, String ref, Long exceptRowId) {
        if (rows.indexTaken(course, index, exceptRowId)) {
            throw duplicateIndex();
        }
        if (rows.refTaken(course, ref, exceptRowId)) {
            throw duplicateRef();
        }
    }

    /** Names are trimmed by the service, so a name of spaces around one letter is still too short. */
    private static void checkName(String name) {
        if (name.length() < 2 || name.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.badRequest("validation_failed", "Enter the student's name (2 to 120 characters).");
        }
    }

    private RegisterRow view(Row row) {
        return new RegisterRow(String.valueOf(row.id()), String.valueOf(row.courseId()), row.name(),
                row.indexNumber(), true, links.isLinked(row.indexNumber()));
    }

    private static RegisterRow view(Row row, Set<String> linked) {
        return new RegisterRow(String.valueOf(row.id()), String.valueOf(row.courseId()), row.name(),
                row.indexNumber(), true, linked.contains(row.indexNumber().toLowerCase(Locale.ROOT)));
    }

    private static long parseRowId(String rowId) {
        try {
            long id = Long.parseLong(rowId);
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException e) {
            // fall through
        }
        throw rowNotFound();
    }

    private static ApiException rowNotFound() {
        return ApiException.notFound("row_not_found", "No such student on this course's register.");
    }

    /**
     * Every attempt on a linked index uses one call of the per-caller limit, right ref or wrong, so a spent
     * limit answers 429 either way and can't be used to test refs. An import is one attempt, plus one for each
     * wrong ref in it, so right refs are free but guesses never are. When the limit is spent, the attempts are
     * audited in their own transaction (the request's is rolled back) before the 429.
     */
    private void useLinkedAttempt(Caller caller, long course, List<String> indexNumbers) {
        try {
            rateLimiter.check(REF_MISMATCH, caller.actor().type() + ":" + caller.id());
        } catch (ApiException limited) {
            auditSeparately(caller, course, Map.of("indexNumbers", indexNumbers, "rateLimited", true));
            throw limited;
        }
    }

    /** Audits a wrong ref in its own transaction (the request's is rolled back) and returns the 409. */
    private ApiException rejectMismatch(Caller caller, long course, String indexNumber) {
        auditSeparately(caller, course, Map.of("indexNumbers", List.of(indexNumber), "rateLimited", false));
        return refMismatch();
    }

    private void auditSeparately(Caller caller, long course, Map<String, Object> details) {
        separateTransaction.executeWithoutResult(status -> audit.record(caller.actor(), "register.ref_mismatch",
                "course:" + course, null, details));
    }

    private static ApiException refMismatch() {
        return ApiException.conflict("ref_mismatch_linked",
                "This index number belongs to a linked student, and the ref doesn't match. Ask an admin.");
    }

    private static ApiException duplicateIndex() {
        return ApiException.conflict("duplicate_index", "This index number is already on this course's register.");
    }

    private static ApiException duplicateRef() {
        return ApiException.conflict("duplicate_ref", "This ref ID is already on this course's register.");
    }

    private static ApiException duplicate(DuplicateKeyException race) {
        String message = String.valueOf(race.getMostSpecificCause().getMessage());
        return message.contains("uq_register_ref") ? duplicateRef() : duplicateIndex();
    }
}
