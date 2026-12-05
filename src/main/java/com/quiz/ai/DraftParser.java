package com.quiz.ai;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads the model's reply into drafts, the same for every provider: optional Markdown code fences are stripped,
 * then every question must have text, 4 different non-empty options and a correct letter A–D. All text is cleaned
 * to plain text ({@link PlainText}) and held to the same limits as a lecturer's question. Any problem makes the
 * whole reply invalid ({@link BadOutput}); nothing is saved from it.
 */
final class DraftParser {

    record Draft(int lap, String topic, String text, List<String> options, String correct, String explanation) {
    }

    /** The reply is not valid questions. */
    static final class BadOutput extends RuntimeException {
        BadOutput(String message) {
            super(message);
        }
    }

    static final int MAX_TEXT = 2000;
    static final int MAX_OPTION = 500;
    static final int MAX_EXPLANATION = 2000;
    static final int MAX_TOPIC = 100;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private DraftParser() {
    }

    /** At most {@code count} drafts; laps outside 1..{@code laps} are spread evenly instead. */
    static List<Draft> parse(String reply, int count, int laps) {
        if (reply == null || reply.isBlank()) {
            throw new BadOutput("empty reply");
        }
        JsonNode root;
        try {
            root = JSON.readTree(stripFences(reply));
        } catch (JacksonException e) {
            throw new BadOutput("not JSON");
        }
        JsonNode list = root.isArray() ? root : root.path("questions");
        if (!list.isArray() || list.isEmpty()) {
            throw new BadOutput("no questions");
        }
        int n = Math.min(count, list.size());
        List<Draft> drafts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            drafts.add(draft(list.get(i), i, n, laps));
        }
        return drafts;
    }

    private static Draft draft(JsonNode q, int index, int total, int laps) {
        if (!q.isObject()) {
            throw new BadOutput("question " + (index + 1) + " is not an object");
        }
        String text = required(q, "text", MAX_TEXT, true, index);
        JsonNode opts = q.path("options");
        if (!opts.isArray() || opts.size() != 4) {
            throw new BadOutput("question " + (index + 1) + " does not have 4 options");
        }
        List<String> options = new ArrayList<>(4);
        Set<String> seen = new HashSet<>();
        for (JsonNode o : opts) {
            if (!o.isString()) {
                throw new BadOutput("question " + (index + 1) + " has an option that is not text");
            }
            String option = line(o.asString());
            if (option.isEmpty() || option.length() > MAX_OPTION) {
                throw new BadOutput("question " + (index + 1) + " has an empty or too long option");
            }
            if (!seen.add(option.toLowerCase(Locale.ROOT))) {
                throw new BadOutput("question " + (index + 1) + " repeats an option");
            }
            options.add(option);
        }
        String correct = q.path("correct").isString() ? q.path("correct").asString().strip().toUpperCase(Locale.ROOT) : "";
        if (!correct.matches("[ABCD]")) {
            throw new BadOutput("question " + (index + 1) + " has no correct letter");
        }
        String explanation = optional(q, "explanation", MAX_EXPLANATION, true);
        String topic = optional(q, "topic", MAX_TOPIC, false);
        if (topic != null && topic.length() > MAX_TOPIC) {
            topic = topic.substring(0, MAX_TOPIC).strip();
        }
        int lap = q.path("lap").canConvertToInt() ? q.path("lap").asInt() : 0;
        if (lap < 1 || lap > laps) {
            lap = spread(index, total, laps);
        }
        return new Draft(lap, topic, text, List.copyOf(options), correct, explanation);
    }

    /** Lap for the {@code index}-th of {@code total} questions spread evenly over {@code laps} laps, in order. */
    static int spread(int index, int total, int laps) {
        return Math.min(laps, (int) ((long) index * laps / Math.max(1, total)) + 1);
    }

    private static String required(JsonNode q, String field, int max, boolean block, int index) {
        String value = optional(q, field, max, block);
        if (value == null) {
            throw new BadOutput("question " + (index + 1) + " has no " + field);
        }
        return value;
    }

    /** The cleaned text, or null when missing or blank. Text longer than {@code max} (except topic) is invalid. */
    private static String optional(JsonNode q, String field, int max, boolean block) {
        JsonNode node = q.path(field);
        if (!node.isString()) {
            return null;
        }
        String value = block ? block(node.asString()) : line(node.asString());
        if (value.isEmpty()) {
            return null;
        }
        if (value.length() > max && !"topic".equals(field)) {
            throw new BadOutput(field + " is too long");
        }
        return value;
    }

    static String stripFences(String reply) {
        String s = reply.strip();
        if (s.startsWith("```")) {
            int firstLine = s.indexOf('\n');
            s = firstLine < 0 ? "" : s.substring(firstLine + 1);
            int end = s.lastIndexOf("```");
            if (end >= 0) {
                s = s.substring(0, end);
            }
        }
        return s.strip();
    }

    static String line(String value) {
        return PlainText.clean(value).replaceAll("\\p{Cntrl}", " ").strip().replaceAll(" {2,}", " ");
    }

    static String block(String value) {
        return PlainText.clean(value).replace("\r\n", "\n").replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").strip();
    }
}
