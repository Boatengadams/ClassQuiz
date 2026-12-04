package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A stranger guessing a lecturer's password, from one address or many, can't keep the lecturer out. */
class LoginLockoutApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired LoginThrottle throttle;

    private final List<Duration> waits = new CopyOnWriteArrayList<>();
    private LoginThrottle.Sleeper realSleeper;

    @BeforeEach
    void recordWaitsInsteadOfSleeping() {
        realSleeper = throttle.sleeper;
        throttle.sleeper = waits::add;
    }

    @AfterEach
    void restoreSleeper() {
        throttle.sleeper = realSleeper;
    }

    @Test
    void anAttackerFromOneAddressBlocksOnlyThemselves() throws Exception {
        String email = TestAuth.uniqueEmail("victim");
        TestAuth.createLecturer(jdbc, email, "correct-horse-1");
        for (int i = 0; i < 10; i++) {
            login(email, "wrong", "203.0.113.9").andExpect(status().isUnauthorized());
        }
        login(email, "correct-horse-1", "203.0.113.9").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("login_rate_limited"));
        login(email, "correct-horse-1", "198.51.100.7").andExpect(status().isOk());
        assertThat(waits).isEmpty();
    }

    @Test
    void manyAddressesSlowTheEmailDownAndRaiseAnAlertButTheRightPasswordStillWorks() throws Exception {
        String email = TestAuth.uniqueEmail("target");
        TestAuth.createLecturer(jdbc, email, "correct-horse-1");
        for (int i = 0; i < 22; i++) {
            login(email, "wrong", "203.0.113." + i).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("invalid_credentials"));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'login.alert' AND target = ?",
                Integer.class, "email:" + email)).isEqualTo(1);

        waits.clear();
        login(email, "correct-horse-1", "198.51.100.7").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(email));
        assertThat(waits).containsExactly(Duration.ofSeconds(4));   // 22 failures: 1 s → 2 s → 4 s
    }

    private ResultActions login(String email, String password, String address) throws Exception {
        return mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .with(r -> { r.setRemoteAddr(address); return r; })
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
    }
}
