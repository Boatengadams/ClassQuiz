package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B22 against MariaDB: a student's own vibration setting, on their profile and changed only by them. */
class StudentSettingsApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;

    long mine;
    long theirs;

    @BeforeEach
    void setUp() {
        mine = linkedStudent();
        theirs = linkedStudent();
    }

    private long linkedStudent() {
        String index = "H" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        jdbc.update("INSERT INTO students (index_number, google_sub, display_name) VALUES (?, ?, 'Ama Mensah')", index,
                "sub-" + index);
        return jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private String bearer(long studentId, boolean passkey) {
        return "Bearer " + jwt.issue(String.valueOf(studentId), "STUDENT", "STUDENT", passkey).value();
    }

    private ResultActions set(String bearer, String body) throws Exception {
        return mvc.perform(put("/students/me/settings").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private boolean stored(long studentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT haptics FROM students WHERE id = ?", Boolean.class,
                studentId));
    }

    @Test
    void aStudentsProfileHasHapticsOnUntilTheySwitchItOff() throws Exception {
        mvc.perform(get("/auth/me").header("Authorization", bearer(mine, true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.haptics").value(true));

        set(bearer(mine, true), "{\"haptics\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.haptics").value(false)).andExpect(jsonPath("$.role").value("STUDENT"))
                .andExpect(jsonPath("$.id").value(String.valueOf(mine)))
                .andExpect(jsonPath("$.passkeyVerified").value(true));
        mvc.perform(get("/auth/me").header("Authorization", bearer(mine, true)))
                .andExpect(jsonPath("$.haptics").value(false));

        set(bearer(mine, true), "{\"haptics\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.haptics").value(true));
        assertThat(stored(mine)).isTrue();
    }

    @Test
    void anotherStudentCanOnlyChangeTheirOwn() throws Exception {
        // there is no student ID to pass; one in the body or the query is ignored
        set(bearer(theirs, true), "{\"haptics\":false,\"id\":\"" + mine + "\",\"studentId\":\"" + mine + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(String.valueOf(theirs)));
        mvc.perform(put("/students/me/settings").param("studentId", String.valueOf(mine))
                .header("Authorization", bearer(theirs, true)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"haptics\":false}")).andExpect(status().isOk());
        assertThat(stored(theirs)).isFalse();
        assertThat(stored(mine)).isTrue();
        mvc.perform(get("/auth/me").header("Authorization", bearer(mine, true)))
                .andExpect(jsonPath("$.haptics").value(true));
    }

    @Test
    void onlySignedInLinkedStudentsHaveTheSetting() throws Exception {
        mvc.perform(put("/students/me/settings").contentType(MediaType.APPLICATION_JSON).content("{\"haptics\":false}"))
                .andExpect(status().isUnauthorized());
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b22"), "pw-123456789");
        set(TestAuth.bearer(jwt, lecturerId, "LECTURER"), "{\"haptics\":false}").andExpect(status().isForbidden());
        set(TestAuth.adminBearer(jwt, jdbc), "{\"haptics\":false}").andExpect(status().isForbidden());
        // a lecturer's profile has no haptics field
        mvc.perform(get("/auth/me").header("Authorization", TestAuth.bearer(jwt, lecturerId, "LECTURER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.haptics").doesNotExist());

        // it isn't a check-in: a Google-only sign-in (no passkey yet) may change it
        set(bearer(mine, false), "{\"haptics\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.passkeyVerified").value(false));

        // an unlinked student has no session to change it with
        jdbc.update("UPDATE students SET google_sub = NULL WHERE id = ?", theirs);
        set(bearer(theirs, true), "{\"haptics\":false}").andExpect(status().isUnauthorized());
        assertThat(stored(theirs)).isTrue();
    }

    @Test
    void theBodyMustSayOnOrOff() throws Exception {
        set(bearer(mine, true), "{}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        set(bearer(mine, true), "{\"haptics\":null}").andExpect(status().isBadRequest());
        set(bearer(mine, true), "{\"haptics\":\"loud\"}").andExpect(status().isBadRequest());
        assertThat(stored(mine)).isTrue();
    }

    @Test
    void b58SoundIsOnUntilTheStudentSwitchesItOffAndEachSettingChangesAlone() throws Exception {
        mvc.perform(get("/auth/me").header("Authorization", bearer(mine, true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sound").value(true));
        set(bearer(mine, true), "{\"sound\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.sound").value(false)).andExpect(jsonPath("$.haptics").value(true));
        set(bearer(mine, true), "{\"haptics\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.sound").value(false)).andExpect(jsonPath("$.haptics").value(false));
        set(bearer(mine, true), "{}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("validation_failed"));
        mvc.perform(get("/auth/me").header("Authorization", TestAuth.bearer(jwt,
                TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b58"), "pw-123456789"), "LECTURER")))
                .andExpect(jsonPath("$.sound").doesNotExist());
    }
}
