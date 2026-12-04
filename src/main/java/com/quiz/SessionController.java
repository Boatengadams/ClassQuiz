package com.quiz;

import com.quiz.Dto.*;
import com.quiz.QuizRepository.Participant;
import com.quiz.QuizRepository.QuestionInfo;
import com.quiz.QuizRepository.Session;
import com.quiz.RankingService.Entry;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class SessionController {

    // PROTOTYPE: laps are served as plain JSON and keys are placeholders.
    // Real AES lap encryption comes in a later step.
    private static final String PROTOTYPE_KEY = "prototype-key";

    private final QuizRepository repo;
    private final RankingService ranking;
    private final LiveStreamService live;
    private final ObjectMapper mapper;

    public SessionController(QuizRepository repo, RankingService ranking,
                             LiveStreamService live, ObjectMapper mapper) {
        this.repo = repo;
        this.ranking = ranking;
        this.live = live;
        this.mapper = mapper;
    }

    // ================= Lecturer (auth comes later) =================

    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN')")
    @PostMapping("/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createSession(@RequestBody CreateSessionRequest req) {
        if (req.laps() < 1) throw bad("laps must be at least 1");
        Session s = repo.createSession(req.quizId(), req.laps());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pin", s.pin());
        m.put("unlockCode", s.unlockCode());
        m.put("fallbackCode", s.fallbackCode());
        m.put("laps", s.laps());
        m.put("status", s.status());
        return m;
    }

    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN')")
    @PostMapping("/sessions/{pin}/start")
    public Map<String, Object> start(@PathVariable String pin) {
        Session s = session(pin);
        repo.setStatus(s.id(), "running");
        return Map.of("status", "running");
    }

    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN')")
    @PostMapping("/sessions/{pin}/end")
    public Map<String, Object> end(@PathVariable String pin) {
        Session s = session(pin);
        repo.setStatus(s.id(), "ended");
        return Map.of("status", "ended");
    }

    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN')")
    @GetMapping(value = "/sessions/{pin}/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter liveStream(@PathVariable String pin) {
        session(pin);
        return live.subscribe(pin);
    }

    /** Same data as /live, as a normal request. Handy for testing. */
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN')")
    @GetMapping("/sessions/{pin}/snapshot")
    public Map<String, Object> snapshot(@PathVariable String pin) {
        session(pin);
        return live.snapshot(pin);
    }

    // ================= Student =================

    @PostMapping("/sessions/{pin}/join")
    public Map<String, Object> join(@PathVariable String pin, @RequestBody JoinRequest req) {
        Session s = session(pin);
        if (s.status().equals("ended")) throw new ResponseStatusException(HttpStatus.CONFLICT, "session_ended");
        if (blank(req.indexNumber()) || blank(req.name()) || blank(req.deviceId())) {
            throw bad("indexNumber, name and deviceId are required");
        }
        Participant p = repo.join(s.id(), req.indexNumber().trim(), req.name().trim(), req.deviceId());

        List<Map<String, Object>> laps = new ArrayList<>();
        for (Map<String, Object> row : repo.lapCounts(s.quizId())) {
            int lap = ((Number) row.get("lap")).intValue();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("lap", lap);
            m.put("url", "/api/sessions/" + pin + "/laps/" + lap);
            m.put("questionCount", ((Number) row.get("cnt")).intValue());
            laps.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", p.token());
        out.put("quizTitle", repo.quizTitle(s.quizId()));
        out.put("laps", laps);
        return out;
    }

    @GetMapping("/sessions/{pin}/laps/{n}")
    public Map<String, Object> lap(@PathVariable String pin, @PathVariable int n,
                                   @RequestHeader(value = "Authorization", required = false) String auth) {
        Session s = session(pin);
        authenticate(auth, s);
        List<Map<String, Object>> rows = repo.lapQuestions(s.quizId(), n);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no_such_lap");

        List<Map<String, Object>> questions = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("id", r.get("id"));
            q.put("position", r.get("position"));
            q.put("topic", r.get("topic"));
            q.put("text", r.get("text"));
            try {
                q.put("options", mapper.readTree((String) r.get("options")));
            } catch (JacksonException e) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "bad_options_json");
            }
            q.put("seconds", r.get("seconds"));
            questions.add(q);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("lap", n);
        out.put("questions", questions);
        return out;
    }

    @PostMapping("/sessions/{pin}/unlock")
    public KeyResponse unlock(@PathVariable String pin, @RequestBody UnlockRequest req,
                              @RequestHeader(value = "Authorization", required = false) String auth) {
        Session s = session(pin);
        authenticate(auth, s);
        if (!s.status().equals("running")) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "not_started");
        String code = req.code() == null ? "" : req.code().trim();
        if (!code.equalsIgnoreCase(s.unlockCode()) && !code.equalsIgnoreCase(s.fallbackCode())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "wrong_code");
        }
        return new KeyResponse(1, PROTOTYPE_KEY);
    }

    @PostMapping("/sessions/{pin}/answers")
    public Map<String, Object> answers(@PathVariable String pin, @RequestBody AnswerBatch batch,
                                       @RequestHeader(value = "Authorization", required = false) String auth) {
        Session s = session(pin);
        Participant p = authenticate(auth, s);

        boolean withinGrace = s.status().equals("ended") && s.endedAt() != null
                && Instant.now().isBefore(s.endedAt().toInstant().plusSeconds(s.graceSeconds()));
        if (!s.status().equals("running") && !withinGrace) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "session_closed");
        }

        List<Long> acknowledged = new ArrayList<>();
        int lastLap = 0;

        for (AnswerItem a : batch.answers() == null ? List.<AnswerItem>of() : batch.answers()) {
            QuestionInfo q = repo.findQuestion(a.questionId()).orElse(null);
            if (q == null || q.quizId() != s.quizId()) continue;   // unknown question: ignore

            int limit = q.seconds() * 1000;
            String chosen = a.option() == null ? null : a.option().trim().toUpperCase();
            if (chosen != null && !chosen.matches("[ABCD]")) chosen = null;

            boolean correct = chosen != null && chosen.equals(q.correct());
            int timeMs = chosen == null ? limit : Math.max(0, Math.min(a.timeMs(), limit));
            if (correct && timeMs < 300) correct = false;           // impossible time: not credited

            if (repo.insertAnswer(s.id(), p.id(), q.id(), chosen, timeMs, correct) > 0) {
                repo.addScore(s.id(), p.id(), correct, timeMs);
                ranking.add(s.id(), p.id(), p.name(), correct, timeMs);
            }
            acknowledged.add(q.id());                               // acknowledge retries too
            lastLap = Math.max(lastLap, q.lap());
        }

        List<Entry> ranked = ranking.ranking(s.id());
        Entry me = ranking.find(ranked, p.id());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("acknowledged", acknowledged);
        out.put("rank", me == null ? ranked.size() + 1 : me.rank());
        out.put("participants", repo.countParticipants(s.id()));
        out.put("correct", me == null ? 0 : me.correct());
        out.put("top10", ranking.top(ranked, 10));
        out.put("nextLapKey", lastLap > 0 && lastLap < s.laps() ? new KeyResponse(lastLap + 1, PROTOTYPE_KEY) : null);
        out.put("final", s.status().equals("ended"));
        return out;
    }

    // ================= helpers =================

    private Session session(String pin) {
        return repo.findSession(pin).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown_pin"));
    }

    private Participant authenticate(String header, Session s) {
        if (header == null || !header.startsWith("Bearer ")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "missing_token");
        }
        Participant p = repo.findByToken(header.substring(7).trim()).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "bad_token"));
        if (p.sessionId() != s.id()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "bad_token");
        return p;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }
}
