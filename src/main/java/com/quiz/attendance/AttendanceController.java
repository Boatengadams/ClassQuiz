package com.quiz.attendance;

import com.quiz.attendance.AttendanceDtos.AttendanceOverride;
import com.quiz.attendance.AttendanceDtos.CheckIn;
import com.quiz.attendance.AttendanceDtos.CheckInRequest;
import com.quiz.attendance.AttendanceDtos.CheckInResult;
import com.quiz.attendance.AttendanceDtos.CheckInVenue;
import com.quiz.attendance.AttendanceDtos.LectureSession;
import com.quiz.attendance.AttendanceDtos.ManualAttendanceRequest;
import com.quiz.attendance.AttendanceDtos.OpenLectureSessionRequest;
import com.quiz.attendance.AttendanceDtos.RegisterLookup;
import com.quiz.attendance.AttendanceDtos.StreamTicket;
import com.quiz.attendance.AttendanceDtos.StreamTicketRequest;
import com.quiz.common.ApiException;
import com.quiz.common.Paging;
import com.quiz.common.Paging.Page;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Lecture sessions, check-in, manual attendance, stream tickets and the live view (api/openapi.yaml). */
@RestController
public class AttendanceController {

    private final LectureSessionService sessions;
    private final CheckInService checkIns;
    private final StreamTickets tickets;
    private final LectureLiveService live;

    public AttendanceController(LectureSessionService sessions, CheckInService checkIns, StreamTickets tickets,
                                LectureLiveService live) {
        this.sessions = sessions;
        this.checkIns = checkIns;
        this.tickets = tickets;
        this.live = live;
    }

    @GetMapping("/lecture-sessions")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public Page<LectureSession> list(@RequestParam(required = false) String courseId,
                                     @RequestParam(required = false) String status,
                                     @RequestParam(required = false) String from,
                                     @RequestParam(required = false) String to,
                                     @RequestParam(required = false) Integer limit,
                                     @RequestParam(required = false) String cursor,
                                     @AuthenticationPrincipal Jwt jwt) {
        if (status != null && !status.isBlank() && !"open".equals(status) && !"closed".equals(status)) {
            throw ApiException.badRequest("validation_failed", "status is open or closed.");
        }
        return sessions.list(Who.of(jwt), courseId, status, from, to, limit(limit), cursor);
    }

    @PostMapping("/lecture-sessions")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public LectureSession open(@Valid @RequestBody OpenLectureSessionRequest body, @AuthenticationPrincipal Jwt jwt) {
        return sessions.open(Who.of(jwt), body);
    }

    @GetMapping("/lecture-sessions/{lectureSessionId}")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public LectureSession get(@PathVariable String lectureSessionId, @AuthenticationPrincipal Jwt jwt) {
        return sessions.get(Who.of(jwt), lectureSessionId);
    }

    @PostMapping("/lecture-sessions/{lectureSessionId}/close")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public LectureSession close(@PathVariable String lectureSessionId, @AuthenticationPrincipal Jwt jwt) {
        return sessions.close(Who.of(jwt), lectureSessionId);
    }

    @GetMapping("/lecture-sessions/{lectureSessionId}/check-ins")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public Page<CheckIn> checkIns(@PathVariable String lectureSessionId,
                                  @RequestParam(defaultValue = "false") boolean flagged,
                                  @RequestParam(required = false) Integer limit,
                                  @RequestParam(required = false) String cursor,
                                  @AuthenticationPrincipal Jwt jwt) {
        return checkIns.list(Who.of(jwt), lectureSessionId, flagged, limit(limit), cursor);
    }

    @GetMapping("/lecture-sessions/{lectureSessionId}/register-lookup")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public RegisterLookup registerLookup(@PathVariable String lectureSessionId, @RequestParam String indexNumber,
                                         @AuthenticationPrincipal Jwt jwt) {
        return checkIns.lookUpRegisterStudent(Who.of(jwt), lectureSessionId, indexNumber);
    }

    @PostMapping("/lecture-sessions/{lectureSessionId}/check-ins/manual")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public CheckIn markManually(@PathVariable String lectureSessionId,
                                @Valid @RequestBody ManualAttendanceRequest body, @AuthenticationPrincipal Jwt jwt) {
        return checkIns.markManually(Who.of(jwt), lectureSessionId, body);
    }

    @PutMapping("/lecture-sessions/{lectureSessionId}/check-ins/{studentId}")
    @PreAuthorize("hasAnyRole('LECTURER', 'ADMIN', 'TA')")
    public CheckIn override(@PathVariable String lectureSessionId, @PathVariable String studentId,
                            @Valid @RequestBody AttendanceOverride body, @AuthenticationPrincipal Jwt jwt) {
        return checkIns.override(Who.of(jwt), lectureSessionId, studentId, body);
    }

    /** Ticket only (no bearer): see {@link StreamSecurity}. */
    @GetMapping(path = "/lecture-sessions/{lectureSessionId}/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter live(@PathVariable String lectureSessionId, @RequestParam(required = false) String ticket) {
        StreamTickets.Ticket t = tickets.redeem(ticket, "lecture");
        long id = LectureSessionService.id(lectureSessionId, "lecture_session_not_found", "No such lecture session.");
        tickets.checkLecture(t.owner(), id);
        if (t.id() != id) {
            throw ApiException.forbidden("forbidden", "This ticket is for another stream.");
        }
        return live.watch(id);
    }

    @GetMapping("/checkin/venue")
    @PreAuthorize("hasRole('STUDENT')")
    public CheckInVenue checkInVenue(@RequestParam(required = false) String code, @AuthenticationPrincipal Jwt jwt) {
        return checkIns.venue(Who.of(jwt), code);
    }

    @PostMapping("/checkin")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('STUDENT')")
    public CheckInResult checkIn(@Valid @RequestBody CheckInRequest body, @AuthenticationPrincipal Jwt jwt,
                                 HttpServletRequest req) {
        return checkIns.checkIn(Who.of(jwt), body, req.getRemoteAddr());
    }

    @PostMapping("/stream-tickets")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('STUDENT', 'LECTURER', 'ADMIN', 'TA')")
    public StreamTicket streamTicket(@Valid @RequestBody StreamTicketRequest body, @AuthenticationPrincipal Jwt jwt) {
        return tickets.issue(Who.of(jwt), body);
    }

    private static int limit(Integer limit) {
        if (limit == null) {
            return Paging.DEFAULT_LIMIT;
        }
        if (limit < 1 || limit > Paging.MAX_LIMIT) {
            throw ApiException.badRequest("validation_failed", "limit is between 1 and 200.");
        }
        return limit;
    }
}
