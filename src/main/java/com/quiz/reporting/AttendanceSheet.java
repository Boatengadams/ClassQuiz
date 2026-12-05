package com.quiz.reporting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The allowance office's table: one row per student on the course register, one column per lecture session in the
 * range, then totals. A cell is {@code present}, {@code absent}, {@code flagged} (present, with a check-in flag) or
 * {@code excused}; a manual mark or override has {@code " (manual)"} after it. "Attended" counts present and
 * flagged; excused sessions are left out of the percentage.
 */
record AttendanceSheet(List<String> header, List<Row> rows) {

    static final DateTimeFormatter SESSION_LABEL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'")
            .withZone(ZoneOffset.UTC);

    /** A row: the student's index and name, a mark per session, then attended, absent, excused and the share. */
    record Row(String indexNumber, String name, List<String> marks, int attended, int absent, int excused,
               BigDecimal percent) {
    }

    record Session(long id, Instant opensAt) {
    }

    record Student(long rowId, String indexNumber, String name, Long studentId) {
    }

    /** An attendance row: its status (present, absent, excused), source (checkin, manual) and flags. */
    record Mark(String status, String source, Set<String> flags) {
    }

    record Key(long sessionId, long studentId) {
    }

    static AttendanceSheet build(List<Session> sessions, List<Student> students, Map<Key, Mark> marks) {
        List<String> header = new ArrayList<>(List.of("Index number", "Name"));
        sessions.forEach(s -> header.add(SESSION_LABEL.format(s.opensAt())));
        header.addAll(List.of("Attended", "Absent", "Excused", "Attendance %"));

        List<Row> rows = new ArrayList<>(students.size());
        for (Student st : students) {
            List<String> cells = new ArrayList<>(sessions.size());
            int attended = 0;
            int absent = 0;
            int excused = 0;
            for (Session s : sessions) {
                Mark m = st.studentId() == null ? null : marks.get(new Key(s.id(), st.studentId()));
                String cell = cell(m);
                cells.add(cell);
                if (cell.startsWith("present") || cell.startsWith("flagged")) {
                    attended++;
                } else if (cell.startsWith("excused")) {
                    excused++;
                } else {
                    absent++;
                }
            }
            int counted = sessions.size() - excused;
            BigDecimal percent = counted == 0 ? null : BigDecimal.valueOf(attended * 100L)
                    .divide(BigDecimal.valueOf(counted), 1, RoundingMode.HALF_UP);
            rows.add(new Row(st.indexNumber(), st.name(), List.copyOf(cells), attended, absent, excused, percent));
        }
        return new AttendanceSheet(List.copyOf(header), List.copyOf(rows));
    }

    static String cell(Mark m) {
        if (m == null) {
            return "absent";
        }
        boolean manual = "manual".equals(m.source());
        String base = switch (m.status()) {
            case "present" -> !manual && !m.flags().isEmpty() ? "flagged" : "present";
            case "excused" -> "excused";
            default -> "absent";
        };
        return manual ? base + " (manual)" : base;
    }
}
