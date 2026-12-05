package com.quiz.course;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.ai.QuestionGenerator;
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
 * The upload limits over real HTTP (MockMvc doesn't apply the multipart limits): each route's 413 names its own
 * limit, 20 MB for an AI PDF and 2 MB for a register CSV.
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
        jdbc.update("INSERT INTO courses (code, title, term, lecturer_id) VALUES (?, 'Uploads', '2026/27', ?)",
                code, lecturerId);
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

    @Test
    void a21MbPdfForAiIsRefusedNaming20Mb() throws Exception {
        byte[] pdf = new byte[21 * 1024 * 1024];
        Arrays.fill(pdf, (byte) ' ');
        System.arraycopy("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII), 0, pdf, 0, 9);
        HttpResponse<String> response = upload("/ai/questions", new String[][]{{"quizId", String.valueOf(quizId)},
                {"count", "3"}, {"difficulty", "easy"}, {"laps", "1"}, {"seconds", "30"}}, "big.pdf",
                "application/pdf", pdf);
        assertThat(response.statusCode()).isEqualTo(413);
        JsonNode error = mapper.readTree(response.body());
        assertThat(error.get("code").asString()).isEqualTo("file_too_large");
        assertThat(error.get("message").asString()).contains("20 MB");
        assertThat(error.at("/details/maxBytes").asLong()).isEqualTo(20L * 1024 * 1024);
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
