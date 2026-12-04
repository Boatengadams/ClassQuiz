package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code POST /dev/test-login} under the dev profile (its absence elsewhere is in PasskeyAndAdminApiTest). */
@ActiveProfiles("dev")
class DevTestLoginTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    private org.springframework.test.web.servlet.ResultActions login(String json) throws Exception {
        return mvc.perform(post("/dev/test-login").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void signsInSeededStudentsAndAdmins() throws Exception {
        String index = "4" + (System.nanoTime() % 1_000_000_000L);
        jdbc.update("INSERT INTO students (index_number, google_sub, display_name, linked_at) VALUES (?, ?, 'Yaw', NOW())",
                index, "google-" + UUID.randomUUID());
        login("{\"role\":\"STUDENT\",\"indexNumber\":\"" + index + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("STUDENT"))
                .andExpect(jsonPath("$.user.passkeyVerified").value(true));
        login("{\"role\":\"STUDENT\",\"indexNumber\":\"" + index + "\",\"passkeyVerified\":false}")
                .andExpect(jsonPath("$.user.passkeyVerified").value(false));
        login("{\"role\":\"ADMIN\",\"email\":\"" + TEST_ADMIN_EMAIL + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.role").value("ADMIN"));
        login("{\"role\":\"LECTURER\",\"email\":\"" + TEST_ADMIN_EMAIL + "\"}")
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("user_not_found"));
        login("{\"role\":\"STUDENT\",\"indexNumber\":\"nobody\"}")
                .andExpect(status().isNotFound());
        login("{\"role\":\"ROOT\"}").andExpect(status().isBadRequest());
    }
}
