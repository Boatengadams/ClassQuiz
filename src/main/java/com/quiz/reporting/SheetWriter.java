package com.quiz.reporting;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.QuoteMode;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Writes an {@link AttendanceSheet} as CSV (every cell quoted, UTF-8 with a BOM for Excel) or XLSX. */
final class SheetWriter {

    private SheetWriter() {
    }

    static byte[] csv(AttendanceSheet sheet) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
             CSVPrinter csv = new CSVPrinter(writer, CSVFormat.DEFAULT.builder().setQuoteMode(QuoteMode.ALL)
                     .setRecordSeparator("\r\n").get())) {
            writer.write('﻿');
            csv.printRecord(sheet.header().stream().map(CellSafe::text).toList());
            for (AttendanceSheet.Row r : sheet.rows()) {
                List<String> cells = new ArrayList<>();
                cells.add(CellSafe.text(r.indexNumber()));
                cells.add(CellSafe.text(r.name()));
                r.marks().forEach(m -> cells.add(CellSafe.text(m)));
                cells.add(String.valueOf(r.attended()));
                cells.add(String.valueOf(r.absent()));
                cells.add(String.valueOf(r.excused()));
                cells.add(r.percent() == null ? "" : r.percent().toPlainString());
                csv.printRecord(cells);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    static byte[] xlsx(AttendanceSheet sheet, String title) {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = book.createSheet("Attendance");
            Font bold = book.createFont();
            bold.setBold(true);
            CellStyle head = book.createCellStyle();
            head.setFont(bold);

            Row titleRow = s.createRow(0);
            titleRow.createCell(0).setCellValue(CellSafe.text(title));
            titleRow.getCell(0).setCellStyle(head);

            Row header = s.createRow(2);
            for (int i = 0; i < sheet.header().size(); i++) {
                Cell c = header.createCell(i);
                c.setCellValue(CellSafe.text(sheet.header().get(i)));
                c.setCellStyle(head);
            }
            int n = 3;
            for (AttendanceSheet.Row r : sheet.rows()) {
                Row row = s.createRow(n++);
                int col = 0;
                row.createCell(col++).setCellValue(CellSafe.text(r.indexNumber()));
                row.createCell(col++).setCellValue(CellSafe.text(r.name()));
                for (String m : r.marks()) {
                    row.createCell(col++).setCellValue(CellSafe.text(m));
                }
                row.createCell(col++).setCellValue(r.attended());
                row.createCell(col++).setCellValue(r.absent());
                row.createCell(col++).setCellValue(r.excused());
                Cell pct = row.createCell(col);
                if (r.percent() != null) {
                    pct.setCellValue(r.percent().doubleValue());
                }
            }
            s.createFreezePane(2, 3);
            // fixed widths: auto-sizing needs fonts on the server
            s.setColumnWidth(0, 16 * 256);
            s.setColumnWidth(1, 28 * 256);
            for (int i = 2; i < sheet.header().size(); i++) {
                s.setColumnWidth(i, 20 * 256);
            }
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
