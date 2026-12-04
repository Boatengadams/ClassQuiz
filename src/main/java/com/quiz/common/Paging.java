package com.quiz.common;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/**
 * Cursor paging: {@code limit} (default 50, max 200) and an opaque {@code cursor} that encodes the last id of
 * the previous page. Lists are ordered by id, so the next page is "ids beyond the cursor".
 */
public final class Paging {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    private static final String PREFIX = "id:";

    /** One page of results. {@code nextCursor} is null on the last page. */
    public record Page<T>(List<T> items, String nextCursor) {
    }

    private Paging() {
    }

    public static String encode(long lastId) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((PREFIX + lastId).getBytes(StandardCharsets.UTF_8));
    }

    /** The id inside a cursor, or null for the first page. Throws 400 {@code invalid_cursor}. */
    public static Long decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String text = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            if (!text.startsWith(PREFIX)) {
                throw new IllegalArgumentException();
            }
            long id = Long.parseLong(text.substring(PREFIX.length()));
            if (id < 1) {
                throw new IllegalArgumentException();
            }
            return id;
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid_cursor", "The page cursor is not valid.");
        }
    }

    /**
     * Builds a page from {@code rows} fetched with {@code limit + 1}: the extra row only shows there is more.
     */
    public static <T> Page<T> page(List<T> rows, int limit, java.util.function.ToLongFunction<T> id) {
        if (rows.size() <= limit) {
            return new Page<>(rows, null);
        }
        List<T> items = rows.subList(0, limit);
        return new Page<>(List.copyOf(items), encode(id.applyAsLong(items.getLast())));
    }
}
