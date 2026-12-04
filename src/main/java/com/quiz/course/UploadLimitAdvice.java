package com.quiz.course;

import com.quiz.common.ApiException;
import com.quiz.common.ErrorBody;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

/**
 * Uploads over the multipart limit (2 MB, application.properties) are rejected before any controller runs.
 * The contract's 413 carries {@code details.maxBytes}, so this answers before the general error handler.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class UploadLimitAdvice {

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ErrorBody> tooLarge(MaxUploadSizeExceededException e) {
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(new ErrorBody(MESSAGE, "file_too_large", Map.of("maxBytes", RegisterCsv.MAX_BYTES)));
    }

    private static final String MESSAGE = "The file is larger than 2 MB.";

    static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", MESSAGE,
                Map.of("maxBytes", RegisterCsv.MAX_BYTES));
    }
}
