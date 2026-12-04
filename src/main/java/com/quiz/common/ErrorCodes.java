package com.quiz.common;

import org.springframework.http.HttpStatusCode;

import java.util.regex.Pattern;

/** Default codes and messages for errors that don't carry their own. */
public final class ErrorCodes {

    private static final Pattern CODE = Pattern.compile("^[a-z][a-z0-9_]*$");

    private ErrorCodes() {
    }

    /** True when the text is a lower_snake_case error code such as {@code unknown_pin}. */
    public static boolean isCode(String text) {
        return text != null && CODE.matcher(text).matches();
    }

    public static String codeFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> "validation_failed";
            case 401 -> "unauthenticated";
            case 403 -> "forbidden";
            case 404 -> "not_found";
            case 405 -> "method_not_allowed";
            case 409 -> "conflict";
            case 413 -> "file_too_large";
            case 415 -> "unsupported_media_type";
            case 422 -> "unprocessable";
            case 429 -> "rate_limited";
            default -> status.is5xxServerError() ? "internal_error" : "request_failed";
        };
    }

    public static String messageFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> "The request is not valid.";
            case 401 -> "Please sign in.";
            case 403 -> "You don't have access to this.";
            case 404 -> "Not found.";
            case 405 -> "This method is not allowed here.";
            case 409 -> "This conflicts with the current state.";
            case 413 -> "The upload is too large.";
            case 415 -> "This content type is not supported.";
            case 422 -> "The request could not be processed.";
            case 429 -> "Too many requests. Try again in a moment.";
            default -> status.is5xxServerError() ? "Something went wrong on our side." : "The request failed.";
        };
    }
}
