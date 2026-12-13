package com.quiz.analytics;

import com.quiz.common.ApiException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.Set;

/** B41: an analytics batch may hold only the contract's fields; anything else is a 400 {@code validation_failed}. */
final class StrictFields {

    static final Set<String> BATCH = Set.of("sessionId", "device", "appVersion", "events");
    static final Set<String> DEVICE = Set.of("class", "os", "osMajor", "browser", "browserMajor", "installed");
    static final Set<String> EVENT = Set.of("name", "at", "screen", "code", "durationMs", "courseId",
            "lectureSessionId");

    private StrictFields() {
    }

    static void check(JsonNode batch) {
        only(batch, BATCH, "");
        if (batch.has("device")) {
            only(batch.get("device"), DEVICE, "device.");
        }
        JsonNode events = batch.get("events");
        if (events != null && events.isArray()) {
            for (int i = 0; i < events.size(); i++) {
                only(events.get(i), EVENT, "events[" + i + "].");
            }
        }
    }

    private static void only(JsonNode node, Set<String> allowed, String prefix) {
        if (node == null || !node.isObject()) {
            throw invalid(prefix.isEmpty() ? "body" : prefix.substring(0, prefix.length() - 1), "must be an object");
        }
        for (String field : node.propertyNames()) {
            if (!allowed.contains(field)) {
                throw invalid(prefix + field, "is not allowed");
            }
        }
    }

    private static ApiException invalid(String field, String problem) {
        return new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "Some fields are invalid.",
                Map.of("fields", Map.of(field.length() > 60 ? field.substring(0, 60) : field, problem)));
    }
}
