package com.quiz.attendance;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Lecture session, check-in and stream ticket bodies (api/openapi.yaml). */
public final class AttendanceDtos {

    private AttendanceDtos() {
    }

    public record OpenLectureSessionRequest(@NotBlank @Size(max = 20) String courseId,
                                            @NotBlank @Size(max = 20) String venueId,
                                            @Size(max = 20) String quizId,
                                            @Min(2) @Max(60) Integer windowMinutes,
                                            @Min(30) @Max(300) Integer codeRotateSeconds,
                                            Boolean fixedCode) {
    }

    public record LectureSession(String id, String courseId, String courseCode, String courseTitle, String venueId,
                                 String venueName, String quizId, String quizTitle, String runId, String code,
                                 Integer codeRotateSeconds, String codeChangesAt,
                                 String opensAt, String closesAt, String status, int registerSize, int checkedIn,
                                 int flagged) {
    }

    public record CheckInRequest(@NotBlank @Size(min = 6, max = 6) String code,
                                 @NotBlank @Size(max = 30) String indexNumber,
                                 @NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
                                 @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng,
                                 @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("100000")
                                 Double accuracy) {

        @Override
        public String toString() {
            return "CheckInRequest[code=" + code + ", indexNumber=" + indexNumber + "]";
        }
    }

    public record CheckInResult(String lectureSessionId, String courseCode, String courseTitle, String checkedInAt,
                                String runId) {
    }

    public record CheckIn(String studentId, String name, String indexNumber, String status, String source,
                          String checkedInAt, Double accuracyM, List<String> flags, String reason, String markedBy,
                          String markedAt) {
    }

    /** One register row of a lecture's course, with its record in that lecture (no ref number, ever). */
    public record RegisterLookup(String studentId, String name, String indexNumber, String status,
                                 String checkedInAt) {
    }

    public record ManualAttendanceRequest(@NotBlank @Size(max = 30) String indexNumber,
                                          @NotNull @Pattern(regexp = "present|absent|excused") String status,
                                          @NotBlank @Size(min = 5, max = 500) String reason) {
    }

    public record AttendanceOverride(@NotNull @Pattern(regexp = "present|absent|excused") String status,
                                     @NotBlank @Size(min = 5, max = 500) String reason) {
    }

    public record LectureLive(String lectureSessionId, String status, String code, String codeChangesAt,
                              String closesAt, int checkedIn,
                              int registerSize, int flagged, int refused, List<CheckIn> flags, Object quiz) {
    }

    /** The room of a lecture, for the student's check-in map (B15). */
    public record CheckInVenue(String venueName, com.quiz.venue.VenueDtos.GeoJsonPolygon area, int marginM) {
    }

    public record StreamTicketRequest(@NotNull @Pattern(regexp = "lecture|play") String stream,
                                      @NotBlank @Size(max = 20) String id) {
    }

    public record StreamTicket(String ticket, String expiresAt) {
    }
}
