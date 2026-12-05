package com.quiz.reporting;

import com.quiz.reporting.AttendanceSheet.Key;
import com.quiz.reporting.AttendanceSheet.Mark;
import com.quiz.reporting.AttendanceSheet.Session;
import com.quiz.reporting.AttendanceSheet.Student;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** The attendance table, its cells and totals, and the CSV and XLSX files (formula injection neutralised). */
class SheetTest {

    static final List<Session> SESSIONS = List.of(new Session(1, Instant.parse("2026-12-01T09:00:00Z")),
            new Session(2, Instant.parse("2026-12-03T09:00:00Z")), new Session(3, Instant.parse("2026-12-05T09:00:00Z")),
            new Session(4, Instant.parse("2026-12-08T09:00:00Z")));

    static final List<Student> STUDENTS = List.of(new Student(1, "=SUM(1)", "Ama Mensah", 10L),
            new Student(2, "+233", "@Kofi Boateng", 11L), new Student(3, "NEVER", "-Never Signed In", null));

    static final Map<Key, Mark> MARKS = Map.of(
            new Key(1, 10), new Mark("present", "checkin", Set.of()),
            new Key(2, 10), new Mark("present", "checkin", Set.of("low_accuracy")),
            new Key(3, 10), new Mark("excused", "manual", Set.of()),
            new Key(4, 10), new Mark("present", "manual", Set.of("last_minute")),
            new Key(1, 11), new Mark("absent", "manual", Set.of()));

    @Test
    void cellsTotalsAndPercentageLeaveExcusedSessionsOut() {
        AttendanceSheet sheet = AttendanceSheet.build(SESSIONS, STUDENTS, MARKS);
        assertThat(sheet.header()).containsExactly("Index number", "Name", "2026-12-01 09:00 UTC",
                "2026-12-03 09:00 UTC", "2026-12-05 09:00 UTC", "2026-12-08 09:00 UTC", "Attended", "Absent",
                "Excused", "Attendance %");

        AttendanceSheet.Row ama = sheet.rows().get(0);
        assertThat(ama.marks()).containsExactly("present", "flagged", "excused (manual)", "present (manual)");
        assertThat(ama.attended()).isEqualTo(3);
        assertThat(ama.excused()).isEqualTo(1);
        assertThat(ama.percent()).isEqualByComparingTo(new BigDecimal("100.0"));

        AttendanceSheet.Row kofi = sheet.rows().get(1);
        assertThat(kofi.marks()).containsExactly("absent (manual)", "absent", "absent", "absent");
        assertThat(kofi.percent()).isEqualByComparingTo(BigDecimal.ZERO);

        // a register row nobody has signed in for is absent everywhere
        assertThat(sheet.rows().get(2).absent()).isEqualTo(4);
    }

    @Test
    void aSheetWithNoSessionsHasNoPercentage() {
        AttendanceSheet sheet = AttendanceSheet.build(List.of(), STUDENTS, Map.of());
        assertThat(sheet.rows().get(0).percent()).isNull();
    }

    @Test
    void theCsvQuotesEveryCellAndNeutralisesFormulas() {
        String csv = new String(SheetWriter.csv(AttendanceSheet.build(SESSIONS, STUDENTS, MARKS)),
                StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿\"Index number\",\"Name\",");
        assertThat(csv).contains("\"'=SUM(1)\",\"Ama Mensah\",\"present\",\"flagged\",\"excused (manual)\","
                + "\"present (manual)\",\"3\",\"0\",\"1\",\"100.0\"\r\n");
        assertThat(csv).contains("\"'+233\",\"'@Kofi Boateng\",");
        assertThat(csv).contains("\"NEVER\",\"'-Never Signed In\",");
    }

    @Test
    void theXlsxShowsFormulasAsTextAndTotalsAsNumbers() throws Exception {
        byte[] file = SheetWriter.xlsx(AttendanceSheet.build(SESSIONS, STUDENTS, MARKS), "=Attendance BUS101");
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            Sheet s = book.getSheet("Attendance");
            assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEqualTo("'=Attendance BUS101");
            assertThat(s.getRow(2).getCell(0).getStringCellValue()).isEqualTo("Index number");
            var ama = s.getRow(3);
            assertThat(ama.getCell(0).getCellType()).isEqualTo(CellType.STRING);
            assertThat(ama.getCell(0).getStringCellValue()).isEqualTo("'=SUM(1)");
            assertThat(ama.getCell(3).getStringCellValue()).isEqualTo("flagged");
            assertThat(ama.getCell(6).getNumericCellValue()).isEqualTo(3);
            assertThat(ama.getCell(9).getNumericCellValue()).isEqualTo(100.0);
            assertThat(s.getRow(4).getCell(1).getStringCellValue()).isEqualTo("'@Kofi Boateng");
            // no cell anywhere is a formula
            for (var row : s) {
                for (var cell : row) {
                    assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);
                }
            }
        }
    }

    @Test
    void cellSafePrefixesEveryFormulaStart() {
        for (String start : List.of("=", "+", "-", "@", "\t", "\r")) {
            assertThat(CellSafe.text(start + "x")).isEqualTo("'" + start + "x");
        }
        assertThat(CellSafe.text("Ama")).isEqualTo("Ama");
        assertThat(CellSafe.text(null)).isEmpty();
        assertThat(ReportService.safe("F6 02007")).isEqualTo("F6_02007");
        assertThat(ReportService.safe("../x")).isEqualTo("x");
    }
}
