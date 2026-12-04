package com.quiz.common;

import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import jakarta.servlet.ServletException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns every error into {@code {message, code, details}}. Never returns stack traces or internal messages.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ErrorBody> api(ApiException e) {
        ResponseEntity.BodyBuilder res = ResponseEntity.status(e.status());
        if (e.details() != null && e.details().get("retryAfterSeconds") instanceof Number n) {
            res.header(HttpHeaders.RETRY_AFTER, String.valueOf(n.longValue()));
        }
        return res.body(new ErrorBody(e.getMessage(), e.code(), e.details()));
    }

    /** Errors thrown by the B1 controller as {@code new ResponseStatusException(status, "unknown_pin")}. */
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ErrorBody> status(ResponseStatusException e) {
        HttpStatusCode status = e.getStatusCode();
        String reason = e.getReason();
        String code = ErrorCodes.isCode(reason) ? reason : ErrorCodes.codeFor(status);
        return ResponseEntity.status(status).body(ErrorBody.of(code, ErrorCodes.messageFor(status)));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorBody> invalidBody(MethodArgumentNotValidException e) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (FieldError f : e.getBindingResult().getFieldErrors()) {
            fields.putIfAbsent(f.getField(), f.getDefaultMessage());
        }
        return validation(fields);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ErrorBody> invalidParameters(HandlerMethodValidationException e) {
        Map<String, Object> fields = new LinkedHashMap<>();
        e.getParameterValidationResults().forEach(r -> fields.putIfAbsent(
                r.getMethodParameter().getParameterName(),
                r.getResolvableErrors().isEmpty() ? "is not valid" : r.getResolvableErrors().getFirst().getDefaultMessage()));
        return validation(fields);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ErrorBody> constraint(ConstraintViolationException e) {
        Map<String, Object> fields = new LinkedHashMap<>();
        e.getConstraintViolations().forEach(v -> fields.putIfAbsent(v.getPropertyPath().toString(), v.getMessage()));
        return validation(fields);
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorBody> badParameter(Exception e) {
        String name = e instanceof MissingServletRequestParameterException m ? m.getParameterName()
                : ((MethodArgumentTypeMismatchException) e).getName();
        return validation(Map.of(name, "is missing or not valid"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorBody> unreadable(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(ErrorBody.of("validation_failed", "The request body is not valid JSON."));
    }

    @ExceptionHandler(MissingRequestCookieException.class)
    ResponseEntity<ErrorBody> missingCookie(MissingRequestCookieException e) {
        return simple(HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorBody> method(HttpRequestMethodNotSupportedException e) {
        return simple(HttpStatus.METHOD_NOT_ALLOWED);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorBody> mediaType(HttpMediaTypeNotSupportedException e) {
        return simple(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorBody> noRoute(NoResourceFoundException e) {
        return simple(HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ErrorBody> tooLarge(MaxUploadSizeExceededException e) {
        return simple(HttpStatus.CONTENT_TOO_LARGE);
    }

    /** {@code @PreAuthorize} failures: 401 when nobody is signed in, 403 for a signed-in user with the wrong role. */
    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ErrorBody> denied(AccessDeniedException e) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean anonymous = auth == null || auth instanceof AnonymousAuthenticationToken || !auth.isAuthenticated();
        return simple(anonymous ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN);
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ErrorBody> unauthenticated(AuthenticationException e) {
        return simple(HttpStatus.UNAUTHORIZED);
    }

    /** The client went away (for example closed an SSE stream): nothing to answer, nothing to alarm about. */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    void clientGone(AsyncRequestNotUsableException e) {
        log.debug("Client disconnected: {}", e.getMessage());
    }

    /** Other Spring MVC errors that carry their own status (406, 400 for a missing header, …). */
    @ExceptionHandler(ErrorResponseException.class)
    ResponseEntity<ErrorBody> springStatus(ErrorResponseException e) {
        return simple(e.getStatusCode());
    }

    @ExceptionHandler(ServletException.class)
    ResponseEntity<ErrorBody> servlet(ServletException e) {
        if (e instanceof ErrorResponse r && !r.getStatusCode().is5xxServerError()) {
            return simple(r.getStatusCode());
        }
        return unexpected(e);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> unexpected(Exception e) {
        log.error("Unhandled error", e);
        return simple(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private static ResponseEntity<ErrorBody> validation(Map<String, Object> fields) {
        return ResponseEntity.badRequest().body(new ErrorBody("Some fields are invalid.", "validation_failed",
                Map.of("fields", fields)));
    }

    private static ResponseEntity<ErrorBody> simple(HttpStatusCode status) {
        return ResponseEntity.status(status).body(ErrorBody.of(ErrorCodes.codeFor(status), ErrorCodes.messageFor(status)));
    }
}
