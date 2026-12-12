package com.quiz.push;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import com.quiz.push.PushTestKeys.Browser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * B40 with no VAPID variables (as every other test runs): the app starts, the key is null, saving a device is a
 * clear 409, and the events send nothing.
 */
class PushOffApiTest extends MariaDbTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired PushNotifier notifier;
    @Autowired LectureSummaryWatch watch;

    @Test
    void withoutVapidKeysPushIsOffAndEverythingElseWorks() throws Exception {
        mvc.perform(get("/push/public-key")).andExpect(status().isOk());
        assertThat(mvc.perform(get("/push/public-key")).andReturn().getResponse().getContentAsString())
                .isEqualTo("{\"publicKey\":null}");

        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b40-off"), "pw-123456789");
        Browser b = Browser.create();
        String endpoint = "https://fcm.googleapis.com/fcm/send/off-" + lecturerId;
        mvc.perform(post("/push/subscriptions").header("Authorization", TestAuth.bearer(jwt, lecturerId, "LECTURER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"" + endpoint
                        + "\",\"keys\":{\"p256dh\":\"" + b.p256dh() + "\",\"auth\":\"" + b.authB64() + "\"}}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("push_not_configured"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM push_subscriptions WHERE endpoint = ?", Integer.class,
                endpoint)).isZero();
        // removing still answers 204, so a device can always clean up
        mvc.perform(delete("/push/subscriptions").header("Authorization", TestAuth.bearer(jwt, lecturerId, "LECTURER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"" + endpoint + "\"}"))
                .andExpect(status().isNoContent());

        // the events do nothing at all
        notifier.checkInOpened(1);
        notifier.lapOpened(1, 2);
        notifier.resultsReady(1);
        assertThat(notifier.busy()).isZero();
        assertThat(notifier.enabled()).isFalse();
        assertThat(watch.scan(java.time.Instant.now())).isZero();

        // other routes are unaffected
        mvc.perform(get("/health")).andExpect(status().isOk());
    }
}
