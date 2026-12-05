package com.quiz.ai;

import com.quiz.common.ApiException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The PDF source's page cap, time limit and unreadable files. */
class PdfTextTest {

    static byte[] pages(int count) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 1; i <= count; i++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    content.newLineAtOffset(50, 700);
                    content.showText("Page " + i + ": a market trader works out the margin on each sale.");
                    content.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static ApiException error(Runnable call) {
        try {
            call.run();
        } catch (ApiException e) {
            return e;
        }
        throw new AssertionError("expected an ApiException");
    }

    @Test
    void twoHundredPagesAreReadAndTwoHundredAndOneAreRefused() throws Exception {
        assertThat(PdfText.extract(pages(200))).contains("Page 1:").contains("Page 200:");

        ApiException e = error(() -> {
            try {
                PdfText.extract(pages(201));
            } catch (ApiException api) {
                throw api;
            } catch (Exception other) {
                throw new RuntimeException(other);
            }
        });
        assertThat(e.code()).isEqualTo("ai_source_too_large");
        assertThat(e.status().value()).isEqualTo(422);
        assertThat(e.details()).isEqualTo(Map.of("maxPages", 200));
    }

    @Test
    void aPdfThatTakesTooLongIsAbandonedAsUnreadable() throws Exception {
        byte[] big = pages(150);
        ApiException e = error(() -> PdfText.extract(big, Duration.ofMillis(1), PdfText.MAX_PAGES));
        assertThat(e.code()).isEqualTo("ai_source_unreadable");
        assertThat(e.getMessage()).contains("too long");
    }

    @Test
    void aDamagedPdfIsUnreadableAndAPdfWithoutTextHasNoText() throws Exception {
        byte[] damaged = "%PDF-1.7\nthis is not really a PDF body".getBytes(StandardCharsets.US_ASCII);
        assertThat(error(() -> PdfText.extract(damaged)).code()).isEqualTo("ai_source_unreadable");

        byte[] blank;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            blank = out.toByteArray();
        }
        assertThat(error(() -> PdfText.extract(blank)).code()).isEqualTo("pdf_no_text");
    }

    @Test
    void theLimitsAreTheContractsValues() {
        assertThat(PdfText.MAX_PAGES).isEqualTo(200);
        assertThat(PdfText.TIME_LIMIT).isEqualTo(Duration.ofSeconds(20));
        assertThatThrownBy(() -> PdfText.extract("plain text, not a pdf".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo("unsupported_file_type");
    }
}
