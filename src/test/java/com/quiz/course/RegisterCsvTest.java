package com.quiz.course;

import com.quiz.common.ApiException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The CSV checks that need no database. */
class RegisterCsvTest {

    private static List<RegisterCsv.Line> read(String text) {
        return RegisterCsv.read(text.getBytes(StandardCharsets.UTF_8), "register.csv");
    }

    @Test
    void readsColumnsInAnyOrderAndCaseWithLineNumbers() {
        List<RegisterCsv.Line> lines = read("IndexNumber,NAME,refid\r\n1234567,Ama Mensah,REF-1\r\n\r\n7654321,Kofi Boateng,REF-2");
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).isEqualTo(new RegisterCsv.Line(2, "Ama Mensah", "REF-1", "1234567", null));
        assertThat(lines.get(1).row()).isEqualTo(4);
        assertThat(lines.get(1).name()).isEqualTo("Kofi Boateng");
    }

    @Test
    void dropsAByteOrderMark() {
        assertThat(read("﻿name,refId,indexNumber\nAma Mensah,R1,111\n")).hasSize(1);
    }

    @Test
    void reportsMissingColumns() {
        assertThatThrownBy(() -> read("name,index\nAma,1\n"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo("csv_header_invalid");
                    assertThat(e.details()).isEqualTo(Map.of("missing", List.of("refId", "indexNumber")));
                });
    }

    @Test
    void validatesEachRowOnItsOwn() {
        List<RegisterCsv.Line> lines = read("""
                name,refId,indexNumber
                ,R1,111
                A,R2,222
                Ama Mensah,R 3,333
                Ama Mensah,R4,44#4
                Ama Mensah,R5
                """);
        assertThat(lines).extracting(RegisterCsv.Line::problem)
                .containsExactly("missing_field", "invalid_name", "invalid_ref", "invalid_index", "missing_field");
    }

    @Test
    void rejectsInvalidUtf8() {
        byte[] latin1 = "name,refId,indexNumber\nAdéla,R1,1\n".getBytes(StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> RegisterCsv.read(latin1, "r.csv"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("csv_unreadable"));
    }

    @Test
    void rejectsFilesThatAreNotText() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
        assertThatThrownBy(() -> RegisterCsv.read(png, "register.csv"))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo("unsupported_file_type"));
    }

    @Test
    void rejectsMoreThan5000Rows() {
        StringBuilder text = new StringBuilder("name,refId,indexNumber\n");
        for (int i = 0; i <= RegisterCsv.MAX_ROWS; i++) {
            text.append("Student ").append(i).append(",R").append(i).append(',').append(i).append('\n');
        }
        assertThatThrownBy(() -> read(text.toString()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("too_many_rows"));
    }

    @Test
    void rejectsFilesOver2Mb() {
        byte[] big = new byte[(int) RegisterCsv.MAX_BYTES + 1];
        assertThatThrownBy(() -> RegisterCsv.read(big, "r.csv"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo("file_too_large");
                    assertThat(e.details()).containsEntry("maxBytes", RegisterCsv.MAX_BYTES);
                });
    }

    @Test
    void rejectsAnUnclosedQuote() {
        assertThatThrownBy(() -> read("name,refId,indexNumber\n\"Ama,R1,1\n"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo("csv_unreadable"));
    }
}
