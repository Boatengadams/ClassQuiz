package com.quiz.course;

import com.quiz.common.ApiException;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.tika.Tika;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads a register CSV: checks size, real type (Tika), UTF-8 and the header, then validates every row on its
 * own. It knows nothing about the database; duplicates against the course are checked by the service.
 */
final class RegisterCsv {

    static final long MAX_BYTES = 2L * 1024 * 1024;
    static final int MAX_ROWS = 5000;

    private static final Set<String> ALLOWED_TYPES = Set.of("text/csv", "text/plain");
    private static final Pattern ID = Pattern.compile(CourseDtos.ID_PATTERN);
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    /** Canonical column names, keyed by their lower-case form. */
    private static final Map<String, String> COLUMNS = columns();
    private static final Tika TIKA = new Tika();

    /** One data row: its line in the file, its values (trimmed, may be empty) and its problem, if any. */
    record Line(int row, String name, String refId, String indexNumber, String problem) {

        @Override
        public String toString() {
            return "Line[row=" + row + ", indexNumber=" + indexNumber + ", problem=" + problem + "]";
        }
    }

    private RegisterCsv() {
    }

    private static Map<String, String> columns() {
        Map<String, String> map = new LinkedHashMap<>();
        for (String name : List.of("name", "refId", "indexNumber")) {
            map.put(name.toLowerCase(Locale.ROOT), name);
        }
        return map;
    }

    /** Checks the file and returns its rows in file order, each with a problem or none. */
    static List<Line> read(byte[] bytes, String filename) {
        if (bytes.length > MAX_BYTES) {
            throw UploadLimitAdvice.tooLarge();
        }
        String type = TIKA.detect(bytes, filename == null ? "register.csv" : filename);
        if (!ALLOWED_TYPES.contains(type)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_file_type",
                    "Upload a CSV file.");
        }
        String text = decode(bytes);
        if (!text.endsWith("\n")) {
            text = text + "\n";   // so the parser's line count is the record's line for the last row too
        }
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader()
                .setSkipHeaderRecord(true)
                .setIgnoreHeaderCase(true)
                .setIgnoreEmptyLines(true)
                .setTrim(true)
                .get();
        try (CSVParser parser = CSVParser.builder().setReader(new StringReader(text)).setFormat(format).get()) {
            Map<String, String> header = headerOf(parser);
            List<Line> lines = new ArrayList<>();
            for (CSVRecord record : parser) {
                if (lines.size() == MAX_ROWS) {
                    throw ApiException.badRequest("too_many_rows", "A register file can have at most 5,000 rows.");
                }
                int row = (int) parser.getCurrentLineNumber();
                lines.add(check(row, value(record, header.get("name")), value(record, header.get("refId")),
                        value(record, header.get("indexNumber"))));
            }
            return lines;
        } catch (IOException | UncheckedIOException | IllegalStateException e) {
            throw unreadable();
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("csv_header_invalid", "The header row has a repeated or empty column.");
        }
    }

    /** Maps each canonical column to the header name used in the file. Throws if any is missing. */
    private static Map<String, String> headerOf(CSVParser parser) {
        Map<String, String> found = new LinkedHashMap<>();
        for (String name : parser.getHeaderNames()) {
            String canonical = COLUMNS.get(name.trim().toLowerCase(Locale.ROOT));
            if (canonical != null) {
                found.put(canonical, name);
            }
        }
        List<String> missing = COLUMNS.values().stream().filter(c -> !found.containsKey(c)).toList();
        if (!missing.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "csv_header_invalid",
                    "The header row must have the columns name, refId and indexNumber.",
                    Map.of("missing", missing));
        }
        return found;
    }

    private static String value(CSVRecord record, String column) {
        return record.isSet(column) ? record.get(column).trim() : "";
    }

    /** Validates one row's values on their own (no duplicate checks). */
    static Line check(int row, String name, String refId, String indexNumber) {
        String problem = null;
        if (name.isEmpty() || refId.isEmpty() || indexNumber.isEmpty()) {
            problem = "missing_field";
        } else if (name.length() < 2 || name.length() > 120 || CONTROL.matcher(name).find()) {
            problem = "invalid_name";
        } else if (!validId(refId)) {
            problem = "invalid_ref";
        } else if (!validId(indexNumber)) {
            problem = "invalid_index";
        }
        return new Line(row, name, refId, indexNumber, problem);
    }

    private static boolean validId(String value) {
        return value.length() <= 30 && ID.matcher(value).matches();
    }

    /** Strict UTF-8 (a byte-order mark is dropped). Anything else is {@code csv_unreadable}. */
    private static String decode(byte[] bytes) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
            return text.startsWith("﻿") ? text.substring(1) : text;
        } catch (CharacterCodingException e) {
            throw unreadable();
        }
    }

    private static ApiException unreadable() {
        return ApiException.badRequest("csv_unreadable", "The file could not be read as a UTF-8 CSV.");
    }
}
