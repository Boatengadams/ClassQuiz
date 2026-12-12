package com.quiz.course;

import com.quiz.common.ApiException;
import com.quiz.common.Paging;
import com.quiz.course.CourseDtos.ImportReport;
import com.quiz.course.CourseDtos.RegisterPage;
import com.quiz.course.CourseDtos.RegisterRow;
import com.quiz.course.CourseDtos.RegisterRowInput;
import com.quiz.course.CourseDtos.RegisterRowRemoval;
import com.quiz.course.CourseDtos.RegisterRowUpdate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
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

import java.io.IOException;

@RestController
@RequestMapping("/courses/{courseId}/students")
@PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
public class RegisterController {

    private final RegisterService register;

    public RegisterController(RegisterService register) {
        this.register = register;
    }

    @GetMapping
    public RegisterPage list(@PathVariable String courseId,
                             @RequestParam(required = false) @Size(max = 100) String q,
                             @RequestParam(defaultValue = "" + Paging.DEFAULT_LIMIT)
                             @Min(1) @Max(Paging.MAX_LIMIT) int limit,
                             @RequestParam(required = false) @Size(max = 200) String cursor,
                             @AuthenticationPrincipal Jwt jwt) {
        return register.list(Caller.of(jwt), courseId, q, limit, cursor);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterRow add(@PathVariable String courseId, @Valid @RequestBody RegisterRowInput body,
                           @AuthenticationPrincipal Jwt jwt) {
        return register.add(Caller.of(jwt), courseId, body);
    }

    @PostMapping(path = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportReport importCsv(@PathVariable String courseId, @RequestPart("file") MultipartFile file,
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
        return register.importCsv(caller, courseId, bytes, file.getOriginalFilename());
    }

    @PutMapping("/{rowId}")
    public RegisterRow update(@PathVariable String courseId, @PathVariable String rowId,
                              @Valid @RequestBody RegisterRowUpdate body, @AuthenticationPrincipal Jwt jwt) {
        return register.update(Caller.of(jwt), courseId, rowId, body);
    }

    @DeleteMapping("/{rowId}")
    public ResponseEntity<Void> remove(@PathVariable String courseId, @PathVariable String rowId,
                                       @Valid @RequestBody(required = false) RegisterRowRemoval body,
                                       @AuthenticationPrincipal Jwt jwt) {
        register.remove(Caller.of(jwt), courseId, rowId, body == null ? null : body.reason());
        return ResponseEntity.noContent().build();
    }
}
