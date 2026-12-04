package com.quiz.common;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/** The one error shape of the API: {@code {message, code, details?}}. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorBody(String message, String code, Map<String, Object> details) {

    public static ErrorBody of(String code, String message) {
        return new ErrorBody(message, code, null);
    }
}
