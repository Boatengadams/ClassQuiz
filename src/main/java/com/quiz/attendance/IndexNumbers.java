package com.quiz.attendance;

import com.quiz.common.ApiException;
import org.springframework.http.HttpStatus;

import java.text.Normalizer;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The index as the register stores it: the same rule as linking ({@code LinkService.canonicalIndex}, which is
 * package-private to identity): NFKC, trimmed, and only letters, digits, {@code /} and {@code -} (1 to 30).
 * A test compares the two so they cannot drift apart.
 */
final class IndexNumbers {

    private static final Pattern INDEX = Pattern.compile("^[A-Za-z0-9/-]{1,30}$");

    private IndexNumbers() {
    }

    static String canonical(String value) {
        String index = value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC).strip();
        if (!INDEX.matcher(index).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "Some fields are invalid.",
                    Map.of("fields", Map.of("indexNumber", "only letters, digits, / and -")));
        }
        return index;
    }
}
