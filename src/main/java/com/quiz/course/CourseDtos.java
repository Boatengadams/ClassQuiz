package com.quiz.course;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** Request and response records for courses and registers, as in api/openapi.yaml. */
public final class CourseDtos {

    private CourseDtos() {
    }

    /** Index numbers and ref IDs: letters, digits, "/" and "-". */
    static final String ID_PATTERN = "^[A-Za-z0-9/-]+$";

    public record CourseInput(
            @NotBlank @Size(min = 2, max = 20) String code,
            @NotBlank @Size(min = 2, max = 200) String title,
            @Size(max = 5000) String description,
            @NotBlank @Size(min = 2, max = 30) String term,
            @Size(max = 20) String venueId) {
    }

    public record LecturerRef(String id, String name) {
    }

    public record Course(String id, String code, String title, String description, String term,
                         List<LecturerRef> lecturers, String venueId, String venueName, int studentCount,
                         Instant createdAt) {
    }

    public record CourseLecturers(@NotNull @Size(max = 20) List<@NotBlank @Size(max = 20) String> lecturerIds) {
    }

    public record RegisterRowInput(
            @NotBlank @Size(min = 2, max = 120) String name,
            @NotNull @Size(min = 1, max = 30) @Pattern(regexp = ID_PATTERN) String refId,
            @NotNull @Size(min = 1, max = 30) @Pattern(regexp = ID_PATTERN) String indexNumber) {

        @Override
        public String toString() {
            return "RegisterRowInput[name=" + name + ", refId=***, indexNumber=" + indexNumber + "]";
        }
    }

    public record RegisterRowUpdate(
            @NotBlank @Size(min = 2, max = 120) String name,
            @Size(min = 1, max = 30) @Pattern(regexp = ID_PATTERN) String refId,
            @NotNull @Size(min = 1, max = 30) @Pattern(regexp = ID_PATTERN) String indexNumber,
            @Size(min = 5, max = 500) String reason) {

        @Override
        public String toString() {
            return "RegisterRowUpdate[name=" + name + ", refId=" + (refId == null ? "unchanged" : "***")
                    + ", indexNumber=" + indexNumber + "]";
        }
    }

    /** One register row. The ref ID is never returned: {@code refSet} is always true. */
    public record RegisterRow(String id, String courseId, String name, String indexNumber, boolean refSet,
                              boolean linked) {
    }

    public record RegisterRowRemoval(@Size(min = 5, max = 500) String reason) {
    }

    public record RegisterPage(List<RegisterRow> items, String nextCursor, int total) {
    }

    public record ImportRow(int row, String indexNumber, String status, String reason) {
    }

    public record ImportReport(int imported, int skipped, List<ImportRow> rows) {
    }
}
