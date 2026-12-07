package com.quiz.course;

import com.quiz.common.ApiException;
import com.quiz.course.ClassDtos.ClassCandidate;
import com.quiz.course.ClassDtos.ClassChangeReason;
import com.quiz.course.ClassDtos.ClassCourseSync;
import com.quiz.course.ClassDtos.ClassDetail;
import com.quiz.course.ClassDtos.ClassInput;
import com.quiz.course.ClassDtos.ClassMember;
import com.quiz.course.ClassDtos.ExistingStudents;
import com.quiz.course.ClassDtos.SchoolClass;
import com.quiz.course.CourseDtos.ImportReport;
import com.quiz.course.CourseDtos.RegisterRowInput;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Classes of students and their courses (B18, api/openapi.yaml). */
@RestController
@RequestMapping("/classes")
@PreAuthorize("hasAnyRole('LECTURER', 'ADMIN')")
public class ClassController {

    private final ClassService service;

    public ClassController(ClassService service) {
        this.service = service;
    }

    @GetMapping
    public List<SchoolClass> list(@AuthenticationPrincipal Jwt jwt) {
        return service.list(Caller.of(jwt));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SchoolClass create(@Valid @RequestBody ClassInput body, @AuthenticationPrincipal Jwt jwt) {
        return service.create(Caller.of(jwt), body.name());
    }

    @GetMapping("/{classId}")
    public ClassDetail get(@PathVariable String classId, @AuthenticationPrincipal Jwt jwt) {
        return service.get(Caller.of(jwt), classId);
    }

    @PatchMapping("/{classId}")
    public SchoolClass rename(@PathVariable String classId, @Valid @RequestBody ClassInput body,
                              @AuthenticationPrincipal Jwt jwt) {
        return service.rename(Caller.of(jwt), classId, body.name());
    }

    @DeleteMapping("/{classId}")
    public ResponseEntity<Void> delete(@PathVariable String classId,
                                       @Valid @RequestBody(required = false) ClassChangeReason body,
                                       @AuthenticationPrincipal Jwt jwt) {
        service.delete(Caller.of(jwt), classId, body == null ? null : body.reason());
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = "/{classId}/members", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ClassMember addMember(@PathVariable String classId, @Valid @RequestBody RegisterRowInput body,
                                 @AuthenticationPrincipal Jwt jwt) {
        return service.addMember(Caller.of(jwt), classId, body);
    }

    @PostMapping(path = "/{classId}/members/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport importCsv(@PathVariable String classId, @RequestPart("file") MultipartFile file,
                                  @AuthenticationPrincipal Jwt jwt) {
        Caller caller = Caller.of(jwt);
        if (file.isEmpty()) {
            throw ApiException.badRequest("validation_failed", "Choose a CSV file to import.");
        }
        if (file.getSize() > RegisterCsv.MAX_BYTES) {
            throw UploadLimitAdvice.tooLarge();
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("csv_unreadable", "The file could not be read.");
        }
        return service.importCsv(caller, classId, bytes, file.getOriginalFilename());
    }

    @PostMapping("/{classId}/members/existing")
    public ImportReport addExisting(@PathVariable String classId, @Valid @RequestBody ExistingStudents body,
                                    @AuthenticationPrincipal Jwt jwt) {
        return service.addExisting(Caller.of(jwt), classId, body.indexNumbers());
    }

    @GetMapping("/{classId}/candidates")
    public List<ClassCandidate> candidates(@PathVariable String classId, @RequestParam(required = false) String q,
                                           @AuthenticationPrincipal Jwt jwt) {
        return service.candidates(Caller.of(jwt), classId, q);
    }

    @DeleteMapping("/{classId}/members/{indexNumber}")
    public ResponseEntity<Void> removeMember(@PathVariable String classId, @PathVariable String indexNumber,
                                             @Valid @RequestBody(required = false) ClassChangeReason body,
                                             @AuthenticationPrincipal Jwt jwt) {
        service.removeMember(Caller.of(jwt), classId, indexNumber, body == null ? null : body.reason());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{classId}/courses/{courseId}")
    public ClassCourseSync assign(@PathVariable String classId, @PathVariable String courseId,
                                  @AuthenticationPrincipal Jwt jwt) {
        return service.assignCourse(Caller.of(jwt), classId, courseId);
    }

    @DeleteMapping("/{classId}/courses/{courseId}")
    public ClassCourseSync unassign(@PathVariable String classId, @PathVariable String courseId,
                                    @Valid @RequestBody(required = false) ClassChangeReason body,
                                    @AuthenticationPrincipal Jwt jwt) {
        return service.unassignCourse(Caller.of(jwt), classId, courseId, body == null ? null : body.reason());
    }
}
