package com.quiz.ai;

import com.quiz.common.ApiException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.tika.Tika;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * A lecturer's PDF for AI generation: at most 20 MB, checked to really be a PDF by its content (Tika, not the
 * file name or the declared type), at most 200 pages, and read within 20 seconds. Its text is extracted and capped
 * so the prompt stays under budget.
 */
final class PdfText {

    static final long MAX_BYTES = 20L * 1024 * 1024;
    static final String TOO_LARGE_MESSAGE = "The file is larger than 20 MB.";
    static final int MAX_PAGES = 200;
    static final Duration TIME_LIMIT = Duration.ofSeconds(20);

    private static final Tika TIKA = new Tika();
    /** Reading runs on its own virtual thread so a slow PDF can be abandoned at the time limit. */
    private static final ExecutorService READERS = Executors.newVirtualThreadPerTaskExecutor();

    private PdfText() {
    }

    static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", TOO_LARGE_MESSAGE,
                Map.of("maxBytes", MAX_BYTES));
    }

    static String extract(byte[] bytes) {
        return extract(bytes, TIME_LIMIT, MAX_PAGES);
    }

    static String extract(byte[] bytes, Duration timeLimit, int maxPages) {
        if (bytes.length > MAX_BYTES) {
            throw tooLarge();
        }
        if (!"application/pdf".equals(TIKA.detect(bytes))) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported_file_type",
                    "Upload a PDF file.");
        }
        Future<String> reading = READERS.submit(() -> read(bytes, maxPages));
        String text;
        try {
            text = reading.get(timeLimit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // the parser may not stop at once; the interrupt asks it to, and the request goes on without it
            reading.cancel(true);
            throw unreadable("This PDF took too long to read. Paste the notes, or upload a shorter PDF.");
        } catch (InterruptedException e) {
            reading.cancel(true);
            Thread.currentThread().interrupt();
            throw unreadable("This PDF couldn't be read. Paste the notes instead.");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ApiException api) {
                throw api;
            }
            throw unreadable("This PDF is damaged or protected and couldn't be read. Paste the notes instead.");
        }
        if (text == null || text.strip().length() < 20) {
            throw noText();
        }
        return text.strip();
    }

    private static String read(byte[] bytes, int maxPages) throws IOException, TikaException {
        int pages;
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            pages = doc.getNumberOfPages();
        }
        if (pages > maxPages) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "ai_source_too_large",
                    "This PDF has " + pages + " pages; the most is " + maxPages + ". Upload the part you need.",
                    Map.of("maxPages", maxPages));
        }
        return TIKA.parseToString(new ByteArrayInputStream(bytes), new Metadata(), PromptBuilder.MAX_SOURCE_CHARS + 1_000);
    }

    private static ApiException unreadable(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "ai_source_unreadable", message);
    }

    private static ApiException noText() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "pdf_no_text",
                "This PDF has no text we can read (it may be scanned or protected). Paste the notes instead.");
    }
}
