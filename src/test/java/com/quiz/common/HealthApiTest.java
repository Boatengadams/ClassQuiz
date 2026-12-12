package com.quiz.common;

import com.quiz.MariaDbTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HealthApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @MockitoSpyBean JdbcTemplate jdbc;

    @Test
    void healthIsPublicAndUp() throws Exception {
        mvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("up"))
                .andExpect(jsonPath("$.database").value("up"));
    }

    @Test
    void healthIsDownWhenTheDatabaseFails() throws Exception {
        reset(jdbc);
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("database unavailable"))
                .when(jdbc).execute(eq("SELECT 1"), any(org.springframework.jdbc.core.PreparedStatementCallback.class));

        mvc.perform(get("/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("down"))
                .andExpect(jsonPath("$.database").value("down"))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }
}
