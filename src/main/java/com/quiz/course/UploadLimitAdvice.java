package com.quiz.course;

import com.quiz.ai.AiController;
import com.quiz.common.ApiException;
import com.quiz.common.ErrorBody;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

/**
 * Uploads over the multipart limit (application.properties: 20 MB a file, 21 MB a request) are rejected before
 * any controller runs. The contract's 413 carries {@code details.maxBytes}, naming the limit of the route the
 * upload was for: 20 MB for an AI PDF, 2 MB for everything else (the register CSV, whose own 2 MB check in
 * RegisterCsv catches files between 2 and 20 MB). This answers before the general error handler.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class UploadLimitAdvice {

    static final long AI_MAX_BYTES = 20L * 1024 * 1024;

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ErrorBody> tooLarge(MaxUploadSizeExceededException e, HttpServletRequest request) {
        ApiException error = forPath(request.getServletPath());
        return ResponseEntity.status(error.status()).body(new ErrorBody(error.getMessage(), error.code(), error.details()));
    }

    /** The 413 for an upload to {@code path} (the servlet path, without the /api context). */
    static ApiException forPath(String path) {
        if (AiController.QUESTIONS_PATH.equals(path)) {
            return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", "The file is larger than 20 MB.",
                    Map.of("maxBytes", AI_MAX_BYTES));
        }
        return tooLarge();
    }

    static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", "The file is larger than 2 MB.",
                Map.of("maxBytes", RegisterCsv.MAX_BYTES));
    }
}
