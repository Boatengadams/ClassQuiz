package com.quiz.course;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.RateLimiter;
import com.quiz.course.ClassDtos.ClassCandidate;
import com.quiz.course.ClassDtos.ClassCourseRef;
import com.quiz.course.ClassDtos.ClassCourseSync;
import com.quiz.course.ClassDtos.ClassDetail;
import com.quiz.course.ClassDtos.ClassMember;
import com.quiz.course.ClassDtos.SchoolClass;
import com.quiz.course.ClassRepository.ClassRow;
import com.quiz.course.ClassRepository.MemberRow;
import com.quiz.course.ClassRepository.OtherClass;
import com.quiz.course.ClassRepository.Source;
import com.quiz.course.CourseDtos.ImportReport;
import com.quiz.course.CourseDtos.ImportRow;
import com.quiz.course.CourseDtos.RegisterRowInput;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Classes (B18): a group of students whose assigned courses have them on their registers. A student is in at most
 * one class. The register rows a class adds carry its id, and only those are removed again.
 *
 * <p>Who may do what: anyone signed in as staff creates a class and sees the list; the creator or an admin renames
 * and deletes it and changes its members; assigning a course needs the course and the class; unassigning needs the
 * course. Members are shown to those who manage the class or teach one of its courses. A linked student keeps the
 * register's protections: their linked ref to be added, an admin with a reason to be removed.
 */
@Service
public class ClassService {

    static final int MAX_CANDIDATES = 20;

    private final ClassRepository classes;
    private final RegisterRepository rows;
    private final CourseService courses;
    private final CourseAccess access;
    private final StudentLinks links;
    private final AuditService audit;
    private final RateLimiter rateLimiter;
    private final TransactionTemplate separateTransaction;

    public ClassService(ClassRepository classes, RegisterRepository rows, CourseService courses, CourseAccess access,
                        StudentLinks links, AuditService audit, RateLimiter rateLimiter,
                        PlatformTransactionManager transactions) {
        this.classes = classes;
        this.rows = rows;
        this.courses = courses;
        this.access = access;
        this.links = links;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.separateTransaction = new TransactionTemplate(transactions);
        this.separateTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ── reading ──

    public List<SchoolClass> list(Caller caller) {
        List<ClassRow> all = classes.list();
        Map<Long, List<ClassCourseRef>> courseMap = classes.courses(all.stream().map(ClassRow::id).toList());
        return all.stream().map(c -> summary(caller, c, courseMap.getOrDefault(c.id(), List.of()))).toList();
    }

    public ClassDetail get(Caller caller, String classId) {
        ClassRow c = find(classId);
        SchoolClass s = summary(caller, c, classes.courses(List.of(c.id())).getOrDefault(c.id(), List.of()));
        List<ClassMember> members = List.of();
        if (s.canSeeMembers()) {
            List<MemberRow> rowsOf = classes.members(c.id());
            Set<String> linked = links.linked(rowsOf.stream().map(MemberRow::indexNumber).toList());
            members = rowsOf.stream().map(m -> new ClassMember(m.indexNumber(), m.name(),
                    linked.contains(m.indexNumber().toLowerCase(Locale.ROOT)), m.addedAt())).toList();
        }
        return new ClassDetail(s.id(), s.name(), s.studentCount(), s.courses(), s.createdBy(), s.canManage(),
                s.canSeeMembers(), members);
    }

    public List<ClassCandidate> candidates(Caller caller, String classId, String q) {
        ClassRow c = find(classId);
        requireManage(caller, c);
        String query = q == null ? "" : q.trim();
        if (query.length() < 2 || query.length() > 60) {
            throw ApiException.badRequest("validation_failed", "Search with 2 to 60 characters.");
        }
        return classes.candidates(query, caller.admin() ? null : caller.id(), MAX_CANDIDATES).stream()
                .map(k -> new ClassCandidate(k.indexNumber(), k.name(),
                        k.classId() != null && canSeeMembers(caller, k.classId()) ? k.className()
                                : k.classId() != null ? "another class" : null))
                .toList();
    }

    // ── the class itself ──

    @Transactional
    public SchoolClass create(Caller caller, String rawName) {
        String name = cleanName(rawName);
        if (classes.nameTaken(name, null)) {
            throw nameTaken();
        }
        long id;
        try {
            id = classes.insert(name, caller.id());
        } catch (DuplicateKeyException race) {
            throw nameTaken();
        }
        audit.record(caller.actor(), "class.create", "class:" + id, null, Map.of("name", name));
        return summary(caller, classes.find(id).orElseThrow(), List.of());
    }

    @Transactional
    public SchoolClass rename(Caller caller, String classId, String rawName) {
        ClassRow c = find(classId);
        requireManage(caller, c);
        String name = cleanName(rawName);
        if (classes.nameTaken(name, c.id())) {
            throw nameTaken();
        }
        try {
            classes.rename(c.id(), name);
        } catch (DuplicateKeyException race) {
            throw nameTaken();
        }
        audit.record(caller.actor(), "class.rename", "class:" + c.id(), null,
                Map.of("previousName", c.name(), "name", name));
        ClassRow now = classes.find(c.id()).orElseThrow();
        return summary(caller, now, classes.courses(List.of(c.id())).getOrDefault(c.id(), List.of()));
    }

    @Transactional
    public void delete(Caller caller, String classId, String reasonText) {
        ClassRow c = find(classId);
        requireManage(caller, c);
        classes.lock(c.id());
        String reason = reason(reasonText);
        guardLinked(caller, classes.addedIndexes(c.id(), null, null), reason);
        int removed = classes.removeRows(c.id(), null, null);
        classes.delete(c.id());
        audit.record(caller.actor(), "class.delete", "class:" + c.id(), reason,
                Map.of("name", c.name(), "registerRowsRemoved", removed));
    }

    // ── members ──

    @Transactional
    public ClassMember addMember(Caller caller, String classId, RegisterRowInput in) {
        ClassRow c = find(classId);
        requireManage(caller, c);
        classes.lock(c.id());
        String name = in.name().trim();
        checkName(name);
        String index = in.indexNumber();
        if (classes.member(c.id(), index).isPresent()) {
            throw ApiException.conflict("duplicate_index", "This index number is already in this class.");
        }
        if (classes.refInClass(c.id(), in.refId())) {
            throw ApiException.conflict("duplicate_ref", "This ref ID is already in this class.");
        }
        Optional<OtherClass> other = classes.classOf(index);
        if (other.isPresent()) {
            throw inOtherClass(caller, other.get());
        }
        if (links.isLinked(index)) {
            useLinkedAttempt(caller, c.id(), List.of(index));
            if (!links.refMatches(index, in.refId())) {
                auditSeparately(caller, c.id(), Map.of("indexNumbers", List.of(index), "rateLimited", false));
                throw ApiException.conflict("ref_mismatch_linked",
                        "This index number belongs to a linked student, and the ref doesn't match. Ask an admin.");
            }
        }
        insertMember(caller, c, name, in.refId(), index);
        int added = classes.addRowsForMember(c.id(), name, in.refId(), index, classes.courseIds(c.id()));
        rows.ensureStudents(List.of(index));
        audit.record(caller.actor(), "class.member_add", "class:" + c.id(), null,
                Map.of("indexNumber", index, "registerRowsAdded", added));
        return memberView(classes.member(c.id(), index).orElseThrow());
    }

    @Transactional
    public void removeMember(Caller caller, String classId, String indexNumber, String reasonText) {
        ClassRow c = find(classId);
        requireManage(caller, c);
        classes.lock(c.id());
        MemberRow m = classes.member(c.id(), indexNumber).orElseThrow(
                () -> ApiException.notFound("member_not_found", "This student isn't in this class."));
        String reason = reason(reasonText);
        guardLinked(caller, List.of(m.indexNumber()), reason);
        int removed = classes.removeRows(c.id(), null, m.indexNumber());
        classes.deleteMember(c.id(), m.indexNumber());
        audit.record(caller.actor(), "class.member_remove", "class:" + c.id(), reason,
                Map.of("indexNumber", m.indexNumber(), "registerRowsRemoved", removed));
    }

    /** Imports the good rows of a class list CSV and reports every row (the register's file rules). */
    @Transactional
    public ImportReport importCsv(Caller caller, String classId, byte[] file, String filename) {
        ClassRow c = find(classId);
        requireManage(caller, c);
        List<RegisterCsv.Line> lines = RegisterCsv.read(file, filename);
        classes.lock(c.id());
        Set<String> fileIndexes = new HashSet<>();
        Set<String> fileRefs = new HashSet<>();
        List<ImportRow> report = new ArrayList<>();
        List<String> mismatched = new ArrayList<>();
        boolean attemptUsed = false;
        Set<String> linkedIndexes = links.linked(lines.stream()
                .filter(l -> l.problem() == null).map(RegisterCsv.Line::indexNumber).toList());
        List<Long> courseIds = classes.courseIds(c.id());
        int imported = 0;
        int rowsAdded = 0;
        for (RegisterCsv.Line line : lines) {
            String problem = line.problem();
            String index = line.indexNumber().toLowerCase(Locale.ROOT);
            String ref = line.refId().toLowerCase(Locale.ROOT);
            if (problem == null) {
                if (fileIndexes.contains(index) || fileRefs.contains(ref)) {
                    problem = "duplicate_in_file";
                } else if (classes.member(c.id(), line.indexNumber()).isPresent()) {
                    problem = "duplicate_index";
                } else if (classes.refInClass(c.id(), line.refId())) {
                    problem = "duplicate_ref";
                } else if (classes.classOf(line.indexNumber()).isPresent()) {
                    problem = "student_in_other_class";
                } else if (linkedIndexes.contains(index)) {
                    // B50: one attempt for the whole import, before its first ref is checked, then one per wrong ref
                    if (!attemptUsed) {
                        useLinkedAttempt(caller, c.id(), List.of(line.indexNumber()));
                        attemptUsed = true;
                    }
                    if (!links.refMatches(line.indexNumber(), line.refId())) {
                        mismatched.add(line.indexNumber());
                        useLinkedAttempt(caller, c.id(), mismatched);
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
            String shown = line.indexNumber().isEmpty() ? null : line.indexNumber();
            if (problem == null) {
                classes.insertMember(c.id(), line.name(), line.refId(), line.indexNumber());
                rowsAdded += classes.addRowsForMember(c.id(), line.name(), line.refId(), line.indexNumber(), courseIds);
                rows.ensureStudents(List.of(line.indexNumber()));
                imported++;
                report.add(new ImportRow(line.row(), shown, "imported", null));
            } else {
                report.add(new ImportRow(line.row(), shown, "skipped", problem));
            }
        }
        int skipped = report.size() - imported;
        audit.record(caller.actor(), "class.import", "class:" + c.id(), null,
                Map.of("imported", imported, "skipped", skipped, "rows", report.size(),
                        "registerRowsAdded", rowsAdded, "refMismatchIndexNumbers", mismatched));
        return new ImportReport(imported, skipped, report);
    }

    /** Adds students already on a register the caller can see; the server copies their name and ref. */
    @Transactional
    public ImportReport addExisting(Caller caller, String classId, List<String> indexNumbers) {
        ClassRow c = find(classId);
        requireManage(caller, c);
        classes.lock(c.id());
        List<Long> courseIds = classes.courseIds(c.id());
        Long scope = caller.admin() ? null : caller.id();
        Set<String> seen = new HashSet<>();
        List<ImportRow> report = new ArrayList<>();
        int imported = 0;
        int rowsAdded = 0;
        int position = 0;
        for (String raw : new LinkedHashSet<>(indexNumbers)) {
            position++;
            String index = raw.trim();
            String problem = null;
            Optional<Source> source = classes.source(index, scope);
            if (!seen.add(index.toLowerCase(Locale.ROOT))) {
                problem = "duplicate_in_file";
            } else if (source.isEmpty()) {
                problem = "not_found";
            } else if (classes.member(c.id(), index).isPresent()) {
                problem = "duplicate_index";
            } else if (classes.refInClass(c.id(), source.get().refId())) {
                problem = "duplicate_ref";
            } else if (classes.classOf(index).isPresent()) {
                problem = "student_in_other_class";
            }
            if (problem == null) {
                Source s = source.get();
                classes.insertMember(c.id(), s.name(), s.refId(), index);
                rowsAdded += classes.addRowsForMember(c.id(), s.name(), s.refId(), index, courseIds);
                imported++;
                report.add(new ImportRow(position, index, "imported", null));
            } else {
                report.add(new ImportRow(position, index, "skipped", problem));
            }
        }
        int skipped = report.size() - imported;
        audit.record(caller.actor(), "class.add_existing", "class:" + c.id(), null,
                Map.of("imported", imported, "skipped", skipped, "registerRowsAdded", rowsAdded));
        return new ImportReport(imported, skipped, report);
    }

    // ── courses ──

    @Transactional
    public ClassCourseSync assignCourse(Caller caller, String classId, String courseId) {
        ClassRow c = find(classId);
        long course = Long.parseLong(courses.get(caller, courseId).id());   // 404 unless the caller manages it
        requireManage(caller, c);                                          // and the class (security review)
        classes.lock(c.id());
        rows.lockCourse(course);
        if (!classes.assign(c.id(), course)) {
            return new ClassCourseSync(0, 0, 0);
        }
        int added = classes.addRowsForCourse(c.id(), course);
        int kept = classes.memberCount(c.id()) - added;
        audit.record(caller.actor(), "class.course_assign", "class:" + c.id(), null,
                Map.of("courseId", String.valueOf(course), "registerRowsAdded", added, "kept", kept));
        return new ClassCourseSync(added, kept, 0);
    }

    @Transactional
    public ClassCourseSync unassignCourse(Caller caller, String classId, String courseId, String reasonText) {
        ClassRow c = find(classId);
        long course = Long.parseLong(courses.get(caller, courseId).id());
        classes.lock(c.id());
        rows.lockCourse(course);
        if (!classes.assigned(c.id(), course)) {
            throw ApiException.notFound("class_course_not_found", "This course isn't assigned to this class.");
        }
        String reason = reason(reasonText);
        guardLinked(caller, classes.addedIndexes(c.id(), course, null), reason);
        int removed = classes.removeRows(c.id(), course, null);
        classes.unassign(c.id(), course);
        audit.record(caller.actor(), "class.course_unassign", "class:" + c.id(), reason,
                Map.of("courseId", String.valueOf(course), "registerRowsRemoved", removed));
        return new ClassCourseSync(0, 0, removed);
    }

    // ── helpers ──

    private SchoolClass summary(Caller caller, ClassRow c, List<ClassCourseRef> courseRefs) {
        boolean manage = manages(caller, c);
        boolean see = manage || classes.teachesAnyCourse(c.id(), caller.id());
        return new SchoolClass(String.valueOf(c.id()), c.name(), c.studentCount(), courseRefs, c.createdByName(),
                manage, see);
    }

    private static boolean manages(Caller caller, ClassRow c) {
        return caller.admin() || c.createdBy() == caller.id();
    }

    private boolean canSeeMembers(Caller caller, long classId) {
        return classes.find(classId).map(c -> manages(caller, c) || classes.teachesAnyCourse(classId, caller.id()))
                .orElse(false);
    }

    private static void requireManage(Caller caller, ClassRow c) {
        if (!manages(caller, c)) {
            throw ApiException.forbidden("forbidden", "Only the class's creator or an admin can change it.");
        }
    }

    private ClassRow find(String classId) {
        long id;
        try {
            id = Long.parseLong(classId);
        } catch (NumberFormatException e) {
            throw classNotFound();
        }
        return classes.find(id).orElseThrow(ClassService::classNotFound);
    }

    private void insertMember(Caller caller, ClassRow c, String name, String refId, String index) {
        try {
            classes.insertMember(c.id(), name, refId, index);
        } catch (DuplicateKeyException race) {
            Optional<OtherClass> other = classes.classOf(index);
            if (other.isPresent() && other.get().id() != c.id()) {
                throw inOtherClass(caller, other.get());
            }
            throw ApiException.conflict("duplicate_index", "This index number is already in this class.");
        }
    }

    /** Removing a linked student's rows needs an admin with a reason, as on a course register. */
    private void guardLinked(Caller caller, List<String> indexNumbers, String reason) {
        if (indexNumbers.isEmpty() || links.linked(indexNumbers).isEmpty()) {
            return;
        }
        if (!caller.admin()) {
            throw ApiException.forbidden("student_linked",
                    "This would remove a student who has linked their account. Ask an admin.");
        }
        if (reason == null) {
            throw ApiException.badRequest("reason_required", "Give a reason for removing a linked student.");
        }
    }

    private ApiException inOtherClass(Caller caller, OtherClass other) {
        if (canSeeMembers(caller, other.id())) {
            return new ApiException(org.springframework.http.HttpStatus.CONFLICT, "student_in_other_class",
                    "This student is already in " + other.name() + ".", Map.of("className", other.name()));
        }
        return ApiException.conflict("student_in_other_class", "This student is already in another class.");
    }

    private void useLinkedAttempt(Caller caller, long classId, List<String> indexNumbers) {
        try {
            rateLimiter.check(RegisterService.REF_MISMATCH, caller.actor().type() + ":" + caller.id());
        } catch (ApiException limited) {
            auditSeparately(caller, classId, Map.of("indexNumbers", indexNumbers, "rateLimited", true));
            throw limited;
        }
    }

    private void auditSeparately(Caller caller, long classId, Map<String, Object> details) {
        separateTransaction.executeWithoutResult(status -> audit.record(caller.actor(), "class.ref_mismatch",
                "class:" + classId, null, details));
    }

    private ClassMember memberView(MemberRow m) {
        return new ClassMember(m.indexNumber(), m.name(), links.isLinked(m.indexNumber()), m.addedAt());
    }

    private static String cleanName(String raw) {
        String name = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (name.length() < 2 || name.length() > 60 || name.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.badRequest("validation_failed", "Name the class with 2 to 60 characters.");
        }
        return name;
    }

    private static void checkName(String name) {
        if (name.length() < 2 || name.chars().anyMatch(Character::isISOControl)) {
            throw ApiException.badRequest("validation_failed", "Enter the student's name (2 to 120 characters).");
        }
    }

    private static String reason(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static ApiException nameTaken() {
        return ApiException.conflict("class_name_taken", "There is already a class with this name.");
    }

    private static ApiException classNotFound() {
        return ApiException.notFound("class_not_found", "No such class.");
    }
}
