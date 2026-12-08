package com.quiz.ai;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.ai.QuestionGenerator.Prompt;
import com.quiz.ai.QuestionGenerator.Unavailable;
import com.quiz.common.JwtService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B9 against MariaDB with the provider mocked: sources, drafts saved, retry, cap, errors and access. */
class AiApiTest extends MariaDbTestBase {

    @MockitoBean QuestionGenerator generator;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;

    long lecturerId;
    String lecturer;
    String otherLecturer;
    long quizId;
    String month;

    static final String REPLY = """
            {"questions":[
             {"text":"Kofi's shop faces rising costs. <script>alert(1)</script>What should he do?",
              "options":["Raise prices","Cut costs","Hold","Exit"],"correct":"B","explanation":"Margins.",
              "topic":"Pricing","lap":1},
             {"text":"Second","options":["a","b","c","d"],"correct":"A","explanation":"E","topic":"T","lap":2},
             {"text":"Third","options":["a","b","c","d"],"correct":"D","explanation":"E","topic":"T","lap":2}]}""";

    @BeforeEach
    void setUp() {
        reset(generator);
        when(generator.configured()).thenReturn(true);
        when(generator.provider()).thenReturn("gemini");
        when(generator.model()).thenReturn("gemini-test");
        lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b9"), "pw-123456789");
        lecturer = TestAuth.bearer(jwt, lecturerId, "LECTURER");
        otherLecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b9o"),
                "pw-123456789"), "LECTURER");
        String code = "AI" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("INSERT INTO courses (code, title, description, term, created_by) "
                + "VALUES (?, 'Retail Marketing', 'Pricing and promotion for small retailers.', '2026/27', ?)",
                code, lecturerId);
        TestAuth.teach(jdbc, code);
        long courseId = jdbc.queryForObject("SELECT id FROM courses WHERE code = ?", Long.class, code);
        jdbc.update("INSERT INTO quizzes (title, owner, course_id, status, updated_at) "
                + "VALUES ('Week 3', '', ?, 'draft', CURRENT_TIMESTAMP(3))", courseId);
        quizId = jdbc.queryForObject("SELECT MAX(id) FROM quizzes WHERE course_id = ?", Long.class, courseId);
        jdbc.update("INSERT INTO quiz_laps (quiz_id, lap) VALUES (?, 1)", quizId);
        jdbc.update("INSERT INTO questions (quiz_id, lap, position, text, options, correct_option, status) "
                + "VALUES (?, 1, 1, 'Existing', JSON_OBJECT('A','a','B','b','C','c','D','d'), 'A', 'approved')", quizId);
        month = YearMonth.now(ZoneOffset.UTC).toString();
    }

    private MockMultipartHttpServletRequestBuilder form(Map<String, String> fields) {
        MockMultipartHttpServletRequestBuilder req = multipart("/ai/questions");
        Map<String, String> base = new java.util.HashMap<>(Map.of("quizId", String.valueOf(quizId), "count", "3",
                "difficulty", "medium", "laps", "2", "seconds", "40"));
        base.putAll(fields);
        base.forEach((k, v) -> {
            if (v != null) {
                req.param(k, v);
            }
        });
        return req;
    }

    private ResultActions send(MockMultipartHttpServletRequestBuilder req, String bearer) throws Exception {
        return mvc.perform(req.header("Authorization", bearer));
    }

    private JsonNode json(ResultActions r) throws Exception {
        return mapper.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private int used() {
        return jdbc.query("SELECT used FROM ai_usage WHERE lecturer_id = ? AND month = ?", (rs, n) -> rs.getInt(1),
                lecturerId, month).stream().findFirst().orElse(0);
    }

    private int drafts() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE quiz_id = ? AND ai_generated", Integer.class,
                quizId);
    }

    @Test
    void savesSanitisedDraftsAfterTheExistingQuestionsAndCountsOneGeneration() throws Exception {
        when(generator.generate(any())).thenReturn("```json\n" + REPLY + "\n```");
        int version = jdbc.queryForObject("SELECT version FROM quizzes WHERE id = ?", Integer.class, quizId);

        JsonNode body = json(send(form(Map.of("topic", "Pricing under inflation")), lecturer)
                .andExpect(status().isCreated()));

        JsonNode questions = body.get("questions");
        assertThat(questions).hasSize(3);
        JsonNode first = questions.get(0);
        assertThat(first.get("text").asString()).isEqualTo("Kofi's shop faces rising costs. What should he do?");
        assertThat(first.get("status").asString()).isEqualTo("draft");
        assertThat(first.get("aiGenerated").asBoolean()).isTrue();
        // the options are shuffled on save; the correct letter still points at "Cut costs"
        assertThat(first.get("options").get("ABCD".indexOf(first.get("correct").asString())).asString())
                .isEqualTo("Cut costs");
        assertThat(first.get("seconds").asInt()).isEqualTo(40);
        // after the existing lap-1 question; lap 2 starts at 1
        assertThat(questions).extracting(q -> q.get("lap").asInt() + "/" + q.get("position").asInt())
                .containsExactly("1/2", "2/1", "2/2");
        assertThat(body.at("/usage/used").asInt()).isEqualTo(1);
        assertThat(body.at("/usage/cap").asInt()).isEqualTo(30);
        assertThat(body.at("/usage/remaining").asInt()).isEqualTo(29);
        assertThat(body.at("/usage/month").asString()).isEqualTo(month);

        assertThat(jdbc.queryForList("SELECT lap FROM quiz_laps WHERE quiz_id = ? ORDER BY lap", Integer.class, quizId))
                .containsExactly(1, 2);
        assertThat(jdbc.queryForObject("SELECT version FROM quizzes WHERE id = ?", Integer.class, quizId))
                .isGreaterThan(version);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE quiz_id = ? AND ai_generated "
                + "AND status = 'draft'", Integer.class, quizId)).isEqualTo(3);
        assertThat(jdbc.queryForMap("SELECT provider, model, source, requested, saved, outcome FROM ai_generations "
                + "WHERE lecturer_id = ?", lecturerId)).containsAllEntriesOf(Map.of("provider", "gemini",
                "model", "gemini-test", "source", "topic", "requested", 3, "saved", 3, "outcome", "ok"));

        // the prompt carries the course offering, the topic and the real-world framing (default on)
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(generator).generate(prompt.capture());
        assertThat(prompt.getValue().user()).contains("Retail Marketing")
                .contains("Pricing and promotion for small retailers.").contains("Topic: Pricing under inflation")
                .contains("real-world business situation");

        mvc.perform(get("/ai/usage").header("Authorization", lecturer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.used").value(1)).andExpect(jsonPath("$.remaining").value(29));
    }

    @Test
    void twentyDraftsAreSavedWithShuffledOptionsAndTheRightAnswer() throws Exception {
        StringBuilder reply = new StringBuilder("{\"questions\":[");
        for (int i = 0; i < 20; i++) {
            reply.append(i == 0 ? "" : ",").append("{\"text\":\"Question ").append(i)
                    .append("\",\"options\":[\"right ").append(i)
                    .append("\",\"wrong a\",\"wrong b\",\"wrong c\"],\"correct\":\"A\",\"lap\":1}");
        }
        when(generator.generate(any())).thenReturn(reply.append("]}").toString());

        send(form(Map.of("topic", "Costs", "count", "20", "laps", "1")), lecturer).andExpect(status().isCreated());

        var rows = jdbc.queryForList("SELECT text, correct_option, JSON_UNQUOTE(JSON_EXTRACT(options, "
                + "CONCAT('$.', correct_option))) AS answer, JSON_UNQUOTE(JSON_EXTRACT(options, '$.A')) AS first "
                + "FROM questions WHERE quiz_id = ? AND ai_generated", quizId);
        assertThat(rows).hasSize(20);
        for (var row : rows) {
            String n = ((String) row.get("text")).substring("Question ".length());
            assertThat(row.get("answer")).isEqualTo("right " + n);
        }
        // the model put every answer first; after the shuffle they don't all stay there
        assertThat(rows.stream().filter(r -> "A".equals(r.get("correct_option")))).hasSizeLessThan(20);
        assertThat(rows.stream().filter(r -> ((String) r.get("first")).startsWith("right"))).hasSizeLessThan(20);
    }

    private int attemptsToday() {
        return jdbc.query("SELECT attempts FROM ai_daily_attempts WHERE lecturer_id = ? AND day = UTC_DATE()",
                (rs, n) -> rs.getInt(1), lecturerId).stream().findFirst().orElse(0);
    }

    @Test
    void failedAttemptsCountForTheDayAndTheTwentyFirstIsRefusedBeforeTheProvider() throws Exception {
        when(generator.generate(any())).thenReturn("not questions");
        send(form(Map.of("topic", "Branding")), lecturer).andExpect(status().isBadGateway());
        // the failure gave the monthly generation back but still used a daily attempt
        assertThat(used()).isZero();
        assertThat(attemptsToday()).isEqualTo(1);

        jdbc.update("UPDATE ai_daily_attempts SET attempts = 20 WHERE lecturer_id = ? AND day = UTC_DATE()",
                lecturerId);
        reset(generator);
        when(generator.configured()).thenReturn(true);
        JsonNode error = json(send(form(Map.of("topic", "Branding")), lecturer)
                .andExpect(status().isTooManyRequests()));
        assertThat(error.get("code").asString()).isEqualTo("ai_daily_limit");
        assertThat(error.at("/details/attempts").asInt()).isEqualTo(20);
        assertThat(error.at("/details/limit").asInt()).isEqualTo(20);
        assertThat(error.at("/details/resetsAt").asString()).endsWith("T00:00:00Z");
        verify(generator, never()).generate(any());
        assertThat(attemptsToday()).isEqualTo(20);
    }

    @Test
    void anInvalidReplyIsRetriedOnceThenFailsWithNothingSavedOrCounted() throws Exception {
        when(generator.generate(any())).thenReturn("Sure! Here are some questions.", REPLY);
        send(form(Map.of("topic", "Branding", "realWorld", "false")), lecturer).andExpect(status().isCreated());
        verify(generator, times(2)).generate(any());
        assertThat(used()).isEqualTo(1);

        reset(generator);

        when(generator.configured()).thenReturn(true);
        when(generator.provider()).thenReturn("gemini");
        when(generator.model()).thenReturn("gemini-test");
        when(generator.generate(any())).thenReturn("not json", "{\"questions\":[{\"text\":\"x\"}]}");
        send(form(Map.of("topic", "Branding")), lecturer).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("ai_bad_output"));
        verify(generator, times(2)).generate(any());
        assertThat(drafts()).isEqualTo(3);   // only the first call's
        assertThat(used()).isEqualTo(1);     // the failed one was given back
        assertThat(jdbc.queryForList("SELECT outcome FROM ai_generations WHERE lecturer_id = ? ORDER BY id",
                String.class, lecturerId)).containsExactly("ok", "bad_output");
    }

    @Test
    void noKeyIsNotConfiguredAtOnceWithoutAnAttempt() throws Exception {
        when(generator.configured()).thenReturn(false);
        send(form(Map.of("topic", "Pricing")), lecturer)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ai_not_configured"));
        verify(generator, times(0)).generate(any());
        assertThat(used()).isZero();
        assertThat(attemptsToday()).isZero();
    }

    @Test
    void aRefusedKeyIsNotConfiguredAndNotCounted() throws Exception {
        when(generator.generate(any())).thenThrow(new QuestionGenerator.NotConfigured("bad key", null));
        send(form(Map.of("topic", "Pricing")), lecturer)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ai_not_configured"));
        assertThat(used()).isZero();
        assertThat(drafts()).isZero();
    }

    @Test
    void theProvidersOwnLimitHasItsOwnCodeAndIsNotCounted() throws Exception {
        when(generator.generate(any())).thenThrow(new QuestionGenerator.ProviderLimit("429", null));
        send(form(Map.of("notes", "Notes about pricing strategy for retailers in Kumasi.")), lecturer)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ai_provider_limit"));
        assertThat(used()).isZero();
        assertThat(drafts()).isZero();
    }

    @Test
    void anUnavailableProviderIsA503AndNotCounted() throws Exception {
        when(generator.generate(any())).thenThrow(new Unavailable("down", null));
        send(form(Map.of("notes", "Notes about pricing strategy for retailers in Kumasi.")), lecturer)
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("ai_unavailable"));
        verify(generator, times(1)).generate(any());
        assertThat(used()).isZero();
        assertThat(drafts()).isZero();
    }

    @Test
    void theMonthlyCapStopsGenerationWithDetails() throws Exception {
        jdbc.update("INSERT INTO ai_usage (lecturer_id, month, used) VALUES (?, ?, 30)", lecturerId, month);
        String resetsAt = YearMonth.parse(month).plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
                .toString();
        send(form(Map.of("topic", "Pricing")), lecturer).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("ai_cap_reached"))
                .andExpect(jsonPath("$.details.used").value(30)).andExpect(jsonPath("$.details.cap").value(30))
                .andExpect(jsonPath("$.details.resetsAt").value(resetsAt));
        verify(generator, never()).generate(any());
        assertThat(used()).isEqualTo(30);
        mvc.perform(get("/ai/usage").header("Authorization", lecturer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.remaining").value(0)).andExpect(jsonPath("$.resetsAt").value(resetsAt));
    }

    @Test
    void generationIsRateLimitedPerLecturer() throws Exception {
        // new questions each time: a reply that only repeats the quiz is refused (B20)
        java.util.concurrent.atomic.AtomicInteger call = new java.util.concurrent.atomic.AtomicInteger();
        when(generator.generate(any())).thenAnswer(inv -> REPLY.replace("Second", "Second " + call.get())
                .replace("Third", "Third " + call.get()).replace("What should he do?", "What now " + call.getAndIncrement()));
        for (int i = 0; i < 3; i++) {
            send(form(Map.of("topic", "Pricing")), lecturer).andExpect(status().isCreated());
        }
        send(form(Map.of("topic", "Pricing")), lecturer).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate_limited"));
        // the limit comes before the file is read: a non-PDF gets 429, not 415
        send(form(Map.of()).file(new MockMultipartFile("file", "x.pdf", "application/pdf", "not a pdf".getBytes())),
                lecturer).andExpect(status().isTooManyRequests());
        assertThat(used()).isEqualTo(3);
    }

    @Test
    void exactlyOneValidSourceIsRequired() throws Exception {
        send(form(Map.of()), lecturer).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_source"));
        send(form(Map.of("topic", "Pricing", "notes", "Notes about pricing strategy for retailers.")), lecturer)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_source"));
        send(form(Map.of("topic", "Pricing", "count", "21")), lecturer).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        send(form(Map.of("topic", "Pricing", "difficulty", "extreme")), lecturer).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        send(form(Map.of("notes", "too short")), lecturer).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        verify(generator, never()).generate(any());
        assertThat(used()).isZero();
    }

    @Test
    void onlyTheQuizzesLecturerOrAnAdminMayGenerate() throws Exception {
        when(generator.generate(any())).thenReturn(REPLY);
        send(form(Map.of("topic", "Pricing")), otherLecturer).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("quiz_not_found"));
        send(form(Map.of("topic", "Pricing", "quizId", "999999999")), lecturer).andExpect(status().isNotFound());
        send(form(Map.of("topic", "Pricing")), TestAuth.studentBearer(jwt)).andExpect(status().isForbidden());
        mvc.perform(form(Map.of("topic", "Pricing"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/ai/usage").header("Authorization", TestAuth.studentBearer(jwt)))
                .andExpect(status().isForbidden());
        send(form(Map.of("topic", "Pricing")), TestAuth.adminBearer(jwt, jdbc)).andExpect(status().isCreated());
        verify(generator, times(1)).generate(any());
    }

    // ── PDF ──

    static byte[] pdf(String text) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            if (text != null) {
                try (PDPageContentStream content = new PDPageContentStream(doc, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    content.newLineAtOffset(50, 700);
                    content.showText(text);
                    content.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void aPdfIsTypeCheckedAndItsTextGoesIntoThePrompt() throws Exception {
        when(generator.generate(any())).thenReturn(REPLY);
        byte[] lecture = pdf("Synthetic notes: a kiosk in Kejetia sets prices by cost plus a margin.");
        send(form(Map.of()).file(new MockMultipartFile("file", "week3.pdf", "application/pdf", lecture)), lecturer)
                .andExpect(status().isCreated());
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(generator).generate(prompt.capture());
        assertThat(prompt.getValue().user()).contains("Text from the lecturer's PDF")
                .contains("a kiosk in Kejetia sets prices by cost plus a margin.");
        assertThat(jdbc.queryForObject("SELECT source FROM ai_generations WHERE lecturer_id = ?", String.class,
                lecturerId)).isEqualTo("pdf");

        // a text file that claims to be a PDF
        send(form(Map.of()).file(new MockMultipartFile("file", "notes.pdf", "application/pdf",
                "just some text, not a pdf".getBytes())), lecturer)
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("unsupported_file_type"));
        // a PDF with no text (e.g. a scan)
        send(form(Map.of()).file(new MockMultipartFile("file", "scan.pdf", "application/pdf", pdf(null))), lecturer)
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("pdf_no_text"));
        // a file plus a topic is two sources
        send(form(Map.of("topic", "Pricing")).file(new MockMultipartFile("file", "w.pdf", "application/pdf", lecture)),
                lecturer).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_source"));
        verify(generator, times(1)).generate(any());
        assertThat(used()).isEqualTo(1);
    }

    @Test
    void theApiReturnsTheSavedDraftsInTheQuiz() throws Exception {
        when(generator.generate(any())).thenReturn(REPLY);
        send(form(Map.of("topic", "Pricing", "laps", "1", "count", "2")), lecturer).andExpect(status().isCreated())
                .andExpect(jsonPath("$.questions.length()").value(2))
                .andExpect(jsonPath("$.questions[1].lap").value(1));   // lap 2 is outside 1..1: spread into lap 1
        assertThat(jdbc.queryForList("SELECT lap FROM quiz_laps WHERE quiz_id = ?", Integer.class, quizId))
                .containsExactly(1);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT position FROM questions WHERE quiz_id = ? "
                + "ORDER BY position", quizId);
        assertThat(rows).extracting(r -> r.get("position")).containsExactly(1, 2, 3);
    }

    // ── B20: quality, no repeats, more control, rewriting one draft ──

    private static String reply(String... texts) {
        StringBuilder r = new StringBuilder("{\"questions\":[");
        for (int i = 0; i < texts.length; i++) {
            r.append(i == 0 ? "" : ",").append("{\"text\":\"").append(texts[i])
                    .append("\",\"options\":[\"p\",\"q\",\"r\",\"s\"],\"correct\":\"B\",\"explanation\":\"E\",")
                    .append("\"topic\":\"T\",\"lap\":1}");
        }
        return r.append("]}").toString();
    }

    @Test
    void perLapGivesEveryLapExactlyThatManyAndAsksForAFewExtra() throws Exception {
        when(generator.generate(any())).thenReturn(reply("One", "Two", "Three", "Four", "Five", "Six", "Seven"));
        JsonNode body = json(send(form(Map.of("topic", "Costs", "laps", "3", "perLap", "2", "count", "1",
                "style", "scenario")), lecturer).andExpect(status().isCreated()));
        assertThat(body.get("questions")).extracting(q -> q.get("lap").asInt()).containsExactly(1, 1, 2, 2, 3, 3);
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(generator).generate(prompt.capture());
        // 6 wanted, 2 extra asked for; the style and the quiz's existing question are in the prompt
        assertThat(prompt.getValue().user()).contains("Write 8 questions").contains("Write 2 for each of laps 1 to 3")
                .contains("Style: every question is a short scenario").contains("<existing>\n- Existing\n");
        assertThat(jdbc.queryForObject("SELECT requested FROM ai_generations WHERE lecturer_id = ?", Integer.class,
                lecturerId)).isEqualTo(6);
    }

    @Test
    void tooManyPerLapIsRefusedBeforeAnythingIsCounted() throws Exception {
        send(form(Map.of("topic", "Costs", "laps", "3", "perLap", "7")), lecturer)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        send(form(Map.of("topic", "Costs", "style", "trick")), lecturer)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        verify(generator, never()).generate(any());
        assertThat(attemptsToday()).isZero();
    }

    @Test
    void draftsThatRepeatTheQuizOrGiveTheAnswerAwayAreDropped() throws Exception {
        when(generator.generate(any())).thenReturn("""
                {"questions":[
                 {"text":"Existing","options":["a","b","c","d"],"correct":"A","lap":1},
                 {"text":"Which costs are fixed?","options":["Rent","Flour","All of the above","Eggs"],"correct":"C","lap":1},
                 {"text":"Which cost rises with output?","options":["Rent","Flour","Rates","Licence"],"correct":"B","lap":1},
                 {"text":"Which cost rises with output?","options":["Rent","Flour","Rates","Fees"],"correct":"B","lap":1}]}""");
        JsonNode body = json(send(form(Map.of("topic", "Costs", "count", "3")), lecturer)
                .andExpect(status().isCreated()));
        assertThat(body.get("questions")).extracting(q -> q.get("text").asString())
                .containsExactly("Which cost rises with output?");
        assertThat(used()).isEqualTo(1);
    }

    @Test
    void aReplyWithNothingUsableIsRetriedOnceThenNothingIsCounted() throws Exception {
        when(generator.generate(any())).thenReturn(reply("Existing"));
        send(form(Map.of("topic", "Costs")), lecturer).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("ai_bad_output"));
        verify(generator, times(2)).generate(any());
        assertThat(used()).isZero();
        assertThat(drafts()).isZero();
    }

    private long aDraft() throws Exception {
        when(generator.generate(any())).thenReturn(reply("What makes a cost fixed for a Kumasi bakery?"));
        JsonNode body = json(send(form(Map.of("topic", "Costs", "count", "1", "laps", "1")), lecturer)
                .andExpect(status().isCreated()));
        reset(generator);
        when(generator.configured()).thenReturn(true);
        when(generator.provider()).thenReturn("gemini");
        when(generator.model()).thenReturn("gemini-test");
        return body.at("/questions/0/id").asLong();
    }

    private ResultActions rewrite(Object id, String mode, String bearer) throws Exception {
        return mvc.perform(post("/ai/questions/" + id + "/rewrite").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"" + mode + "\"}"));
    }

    @Test
    void aDraftIsRewrittenInPlaceAndCountsOneGeneration() throws Exception {
        long id = aDraft();
        Map<String, Object> before = jdbc.queryForMap("SELECT lap, position, seconds FROM questions WHERE id = ?", id);
        int version = jdbc.queryForObject("SELECT version FROM quizzes WHERE id = ?", Integer.class, quizId);
        when(generator.generate(any())).thenReturn("""
                {"questions":[{"text":"Ama's bakery pays GH₵ 900 rent a month. Which cost stays the same when she bakes more?",
                 "options":["Rent","Flour","Gas","Packaging"],"correct":"A","explanation":"Rent doesn't change.",
                 "topic":"Fixed costs","lap":3}]}""");

        JsonNode body = json(rewrite(id, "harder", lecturer).andExpect(status().isOk()));

        JsonNode q = body.get("question");
        assertThat(q.get("id").asString()).isEqualTo(String.valueOf(id));
        assertThat(q.get("text").asString()).startsWith("Ama's bakery");
        assertThat(q.get("status").asString()).isEqualTo("draft");
        assertThat(q.get("aiGenerated").asBoolean()).isTrue();
        assertThat(q.get("options").get("ABCD".indexOf(q.get("correct").asString())).asString()).isEqualTo("Rent");
        assertThat(q.get("lap").asInt()).isEqualTo(before.get("lap"));          // its own lap, not the model's 3
        assertThat(q.get("position").asInt()).isEqualTo(before.get("position"));
        assertThat(q.get("seconds").asInt()).isEqualTo(before.get("seconds"));
        assertThat(body.at("/usage/used").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT version FROM quizzes WHERE id = ?", Integer.class, quizId))
                .isGreaterThan(version);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_generations WHERE lecturer_id = ? AND source = "
                + "'rewrite' AND outcome = 'ok'", Integer.class, lecturerId)).isEqualTo(1);
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(generator).generate(prompt.capture());
        assertThat(prompt.getValue().user()).contains("What makes a cost fixed for a Kumasi bakery?")
                .contains("Write 1 harder question").contains("- Existing").contains("Retail Marketing");
    }

    @Test
    void approvedQuestionsCantBeRewrittenAndNothingIsCounted() throws Exception {
        long approved = jdbc.queryForObject("SELECT id FROM questions WHERE quiz_id = ? AND status = 'approved'",
                Long.class, quizId);
        rewrite(approved, "rewrite", lecturer).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("question_not_draft"));
        verify(generator, never()).generate(any());
        assertThat(attemptsToday()).isZero();
        assertThat(used()).isZero();
    }

    @Test
    void onlyTheQuizzesLecturersOrAnAdminRewriteAndUnknownQuestionsAre404() throws Exception {
        long id = aDraft();
        rewrite(id, "easier", otherLecturer).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("question_not_found"));
        rewrite(999_999_999L, "easier", lecturer).andExpect(status().isNotFound());
        rewrite("abc", "easier", lecturer).andExpect(status().isNotFound());
        rewrite(id, "sideways", lecturer).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        rewrite(id, "easier", TestAuth.studentBearer(jwt)).andExpect(status().isForbidden());
        mvc.perform(post("/ai/questions/" + id + "/rewrite").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mode\":\"easier\"}")).andExpect(status().isUnauthorized());
        verify(generator, never()).generate(any());
        when(generator.generate(any())).thenReturn(reply("An easier question about fixed and variable costs?"));
        rewrite(id, "easier", TestAuth.adminBearer(jwt, jdbc)).andExpect(status().isOk());
    }

    @Test
    void aFailedRewriteChangesNothingAndIsNotCounted() throws Exception {
        long id = aDraft();
        String text = jdbc.queryForObject("SELECT text FROM questions WHERE id = ?", String.class, id);
        when(generator.generate(any())).thenThrow(new Unavailable("down", null));
        rewrite(id, "rewrite", lecturer).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ai_unavailable"));
        assertThat(jdbc.queryForObject("SELECT text FROM questions WHERE id = ?", String.class, id)).isEqualTo(text);
        assertThat(used()).isEqualTo(1);   // only the first generation
        when(generator.configured()).thenReturn(false);
        rewrite(id, "rewrite", lecturer).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ai_not_configured"));
    }
}
