package com.quiz.ai;

import com.quiz.common.ApiException;
import org.apache.tika.Tika;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;

/**
 * A lecturer's PDF for AI generation: at most 20 MB, checked to really be a PDF by its content (Tika, not the
 * file name or the declared type), and its text extracted, capped so the prompt stays under budget.
 */
final class PdfText {

    static final long MAX_BYTES = 20L * 1024 * 1024;
    static final String TOO_LARGE_MESSAGE = "The file is larger than 20 MB.";

    private static final Tika TIKA = new Tika();

    private PdfText() {
    }

    static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", TOO_LARGE_MESSAGE,
                Map.of("maxBytes", MAX_BYTES));
    }

    static String extract(byte[] bytes) {
        if (bytes.length > MAX_BYTES) {
            throw tooLarge();
        }
        if (!"application/pdf".equals(TIKA.detect(bytes))) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_file_type",
                    "Upload a PDF file.");
        }
        String text;
        try {
            text = TIKA.parseToString(new ByteArrayInputStream(bytes), new Metadata(),
                    PromptBuilder.MAX_SOURCE_CHARS + 1_000);
        } catch (IOException | TikaException e) {
            throw noText();
        }
        if (text == null || text.strip().length() < 20) {
            throw noText();
        }
        return text.strip();
    }

    private static ApiException noText() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "pdf_no_text",
                "This PDF has no text we can read (it may be scanned or protected). Paste the notes instead.");
    }
}
