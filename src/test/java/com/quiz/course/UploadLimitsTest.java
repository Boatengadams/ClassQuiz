package com.quiz.course;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.ai.QuestionGenerator;
import com.quiz.common.RequestSizeFilter;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The request and upload limits over real HTTP (MockMvc applies neither): the request-size filter refuses a body
 * over 21 MB on {@code POST /ai/questions} and over 2 MB anywhere else before it is parsed; the multipart file limit
 * still names 20 MB for an AI PDF between 20 and 21 MB.
 */
class UploadLimitsTest extends MariaDbTestBase {

    @MockitoBean QuestionGenerator generator;

    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @LocalServerPort int port;

    private final HttpClient http = HttpClient.newHttpClient();
    String lecturer;
    long courseId;
    long quizId;

    @BeforeEach
    void setUp() {
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("up"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        String code = "UP" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("INSERT INTO courses (code, title, term, created_by) VALUES (?, 'Uploads', '2026/27', ?)",
                code, lecturerId);
        TestAuth.teach(jdbc, code);
        courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
        jdbc.update("INSERT INTO quizzes (title, owner, course_id, status, updated_at) "
                + "VALUES ('Q', '', ?, 'draft', CURRENT_TIMESTAMP(3))", courseId);
        quizId = jdbc.queryForObject("SELECT MAX(id) FROM quizzes WHERE course_id = ?", Long.class, courseId);
    }

    /** A multipart body with text fields and one file part. */
    private HttpResponse<String> upload(String path, String[][] fields, String fileName, String type, byte[] file)
            throws Exception {
        String boundary = "----cq" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (String[] f : fields) {
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + f[0] + "\"\r\n\r\n" + f[1]
                    + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + fileName
                + "\"\r\nContent-Type: " + type + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(file);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api" + path))
                .header("Authorization", lecturer)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private byte[] pdfOf(int bytes) {
        byte[] pdf = new byte[bytes];
        Arrays.fill(pdf, (byte) ' ');
        System.arraycopy("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII), 0, pdf, 0, 9);
        return pdf;
    }

    private String[][] aiFields() {
        return new String[][]{{"quizId", String.valueOf(quizId)}, {"count", "3"}, {"difficulty", "easy"},
                {"laps", "1"}, {"seconds", "30"}};
    }

    @Test
    void a20AndAHalfMbPdfFitsTheRequestButNotTheFileLimit() throws Exception {
        HttpResponse<String> response = upload("/ai/questions", aiFields(), "big.pdf", "application/pdf",
                pdfOf(20 * 1024 * 1024 + 512 * 1024));
        assertThat(response.statusCode()).isEqualTo(413);
        JsonNode error = mapper.readTree(response.body());
        assertThat(error.get("code").asString()).isEqualTo("file_too_large");
        assertThat(error.at("/details/maxBytes").asLong()).isEqualTo(20L * 1024 * 1024);
        verify(generator, never()).generate(any());
    }

    private HttpResponse<String> putJson(HttpRequest.BodyPublisher body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/quizzes/" + quizId))
                .header("Authorization", lecturer).header("Content-Type", "application/json")
                .PUT(body).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] jsonOf(int bytes) {
        StringBuilder json = new StringBuilder("{\"title\":\"");
        while (json.length() < bytes) {
            json.append('x');
        }
        return json.append("\"}").toString().getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void aJsonBodyOver2MbIsRefusedBeforeItIsReadWithOrWithoutALength() throws Exception {
        byte[] big = jsonOf(3 * 1024 * 1024);
        HttpResponse<String> declared = putJson(HttpRequest.BodyPublishers.ofByteArray(big));
        assertThat(declared.statusCode()).isEqualTo(413);
        JsonNode error = mapper.readTree(declared.body());
        assertThat(error.get("code").asString()).isEqualTo("request_too_large");
        assertThat(error.at("/details/maxBytes").asLong()).isEqualTo(2L * 1024 * 1024);

        // no Content-Length: the body is streamed (chunked) and cut off at the limit
        HttpResponse<String> chunked = putJson(HttpRequest.BodyPublishers.ofInputStream(
                () -> new java.io.ByteArrayInputStream(big)));
        assertThat(chunked.statusCode()).isEqualTo(413);
        assertThat(mapper.readTree(chunked.body()).get("code").asString()).isEqualTo("request_too_large");

        // a small chunked body still reaches the controller (here: refused for a missing field, not for size)
        HttpResponse<String> small = putJson(HttpRequest.BodyPublishers.ofInputStream(
                () -> new java.io.ByteArrayInputStream("{\"title\":\"Q\"}".getBytes(StandardCharsets.UTF_8))));
        assertThat(small.statusCode()).isEqualTo(400);
        assertThat(mapper.readTree(small.body()).get("code").asString()).isEqualTo("validation_failed");
    }

    @Test
    void theLimitIs21MbOnlyForPostingAiQuestions() {
        assertThat(RequestSizeFilter.limitFor("POST", "/ai/questions")).isEqualTo(21L * 1024 * 1024);
        assertThat(RequestSizeFilter.limitFor("GET", "/ai/questions")).isEqualTo(2L * 1024 * 1024);
        assertThat(RequestSizeFilter.limitFor("POST", "/courses/1/students/import")).isEqualTo(2L * 1024 * 1024);
        assertThat(RequestSizeFilter.limitFor("PUT", "/quizzes/1")).isEqualTo(2L * 1024 * 1024);
    }

    @Test
    void a21MbPdfForAiIsRefusedByTheRequestLimitNaming20MbForThePdf() throws Exception {
        HttpResponse<String> response = upload("/ai/questions", aiFields(), "big.pdf", "application/pdf",
                pdfOf(21 * 1024 * 1024));
        assertThat(response.statusCode()).isEqualTo(413);
        JsonNode error = mapper.readTree(response.body());
        assertThat(error.get("code").asString()).isEqualTo("file_too_large");
        assertThat(error.get("message").asString()).contains("20 MB");
        assertThat(error.at("/details/maxBytes").asLong()).isEqualTo(21L * 1024 * 1024);
        verify(generator, never()).generate(any());
    }

    @Test
    void a3MbRegisterCsvIsRefusedNaming2Mb() throws Exception {
        StringBuilder csv = new StringBuilder("name,refId,indexNumber\n");
        int i = 0;
        while (csv.length() < 3 * 1024 * 1024) {
            csv.append("Student ").append(i).append(",R").append(i).append(",I").append(i).append('\n');
            i++;
        }
        HttpResponse<String> response = upload("/courses/" + courseId + "/students/import", new String[0][],
                "register.csv", "text/csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).isEqualTo(413);
        JsonNode error = mapper.readTree(response.body());
        assertThat(error.get("code").asString()).isEqualTo("file_too_large");
        assertThat(error.get("message").asString()).contains("2 MB");
        assertThat(error.at("/details/maxBytes").asLong()).isEqualTo(2L * 1024 * 1024);
    }

    @Test
    void theAdviceNamesEachRoutesLimit() {
        assertThat(UploadLimitAdvice.forPath("/ai/questions").details()).containsEntry("maxBytes", 20L * 1024 * 1024);
        assertThat(UploadLimitAdvice.forPath("/courses/1/students/import").details())
                .containsEntry("maxBytes", 2L * 1024 * 1024);
    }
}
