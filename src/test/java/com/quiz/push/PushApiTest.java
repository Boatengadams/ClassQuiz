package com.quiz.push;

import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import com.quiz.push.PushTestKeys.Browser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B40 routes against MariaDB, with push on: the public key, saving and removing a device, and their rules. */
class PushApiTest extends PushTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ApplicationContext context;

    long ama;
    long kofi;

    @BeforeEach
    void setUp() {
        ama = linkedStudent();
        kofi = linkedStudent();
    }

    private long linkedStudent() {
        String index = "P" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        jdbc.update("INSERT INTO students (index_number, google_sub, display_name) VALUES (?, ?, 'Ama Mensah')", index,
                "sub-" + index);
        return jdbc.queryForObject("SELECT id FROM students WHERE index_number = ?", Long.class, index);
    }

    private String student(long id) {
        return "Bearer " + jwt.issue(String.valueOf(id), "STUDENT", "STUDENT", false).value();
    }

    private static String body(String endpoint, Browser b) {
        return "{\"endpoint\":\"" + endpoint + "\",\"keys\":{\"p256dh\":\"" + b.p256dh() + "\",\"auth\":\""
                + b.authB64() + "\"}}";
    }

    private ResultActions subscribe(String bearer, String json) throws Exception {
        return mvc.perform(post("/push/subscriptions").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions unsubscribe(String bearer, String endpoint) throws Exception {
        return mvc.perform(delete("/push/subscriptions").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"endpoint\":\"" + endpoint + "\"}"));
    }

    private List<Map<String, Object>> rows(String endpoint) {
        return jdbc.queryForList("SELECT * FROM push_subscriptions WHERE endpoint = ?", endpoint);
    }

    private int count(String role, long id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM push_subscriptions WHERE owner_role = ? AND owner_id = ?",
                Integer.class, role, id);
    }

    @Test
    void thePublicKeyIsPublicAndIsTheConfiguredOne() throws Exception {
        mvc.perform(get("/push/public-key")).andExpect(status().isOk())
                .andExpect(jsonPath("$.publicKey").value(VAPID[0]));
        // the private key is never served
        String text = mvc.perform(get("/push/public-key")).andReturn().getResponse().getContentAsString();
        assertThat(text).doesNotContain(VAPID[1]);
    }

    @Test
    void eachRoleSavesItsOwnDeviceAndOnlyTheseColumnsAreStored() throws Exception {
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b40"), "pw-123456789");
        long adminId = TestAuth.adminId(jdbc);
        String s = endpoint("student");
        String l = endpoint("lecturer");
        String a = endpoint("admin");
        Browser b = Browser.create();

        subscribe(student(ama), body(s, b)).andExpect(status().isNoContent());
        subscribe(TestAuth.bearer(jwt, lecturerId, "LECTURER"), body(l, b)).andExpect(status().isNoContent());
        subscribe(TestAuth.adminBearer(jwt, jdbc), body(a, b)).andExpect(status().isNoContent());

        Map<String, Object> row = rows(s).getFirst();
        assertThat(row.keySet()).containsExactlyInAnyOrder("id", "owner_role", "owner_id", "endpoint", "p256dh", "auth",
                "created_at", "last_success_at");
        assertThat(row.get("owner_role")).isEqualTo("STUDENT");
        assertThat(((Number) row.get("owner_id")).longValue()).isEqualTo(ama);
        assertThat(row.get("p256dh")).isEqualTo(b.p256dh());
        assertThat(row.get("auth")).isEqualTo(b.authB64());
        assertThat(row.get("created_at")).isNotNull();
        assertThat(row.get("last_success_at")).isNull();
        assertThat(rows(l).getFirst().get("owner_role")).isEqualTo("LECTURER");
        assertThat(((Number) rows(l).getFirst().get("owner_id")).longValue()).isEqualTo(lecturerId);
        assertThat(rows(a).getFirst().get("owner_role")).isEqualTo("ADMIN");
        assertThat(((Number) rows(a).getFirst().get("owner_id")).longValue()).isEqualTo(adminId);
        // saving doesn't send anything
        assertThat(transport.to(s)).isEmpty();
    }

    @Test
    void savingTwiceIsIdempotentAndUpdatesTheKeys() throws Exception {
        String e = endpoint("twice");
        subscribe(student(ama), body(e, Browser.create())).andExpect(status().isNoContent());
        Object created = rows(e).getFirst().get("created_at");
        Browser renewed = Browser.create();
        subscribe(student(ama), body(e, renewed)).andExpect(status().isNoContent());
        assertThat(rows(e)).hasSize(1);
        assertThat(rows(e).getFirst().get("p256dh")).isEqualTo(renewed.p256dh());
        assertThat(rows(e).getFirst().get("created_at")).isEqualTo(created);
        assertThat(count("STUDENT", ama)).isEqualTo(1);
    }

    @Test
    void anEndpointSavedByAnotherUserMovesToTheCaller() throws Exception {
        String e = endpoint("shared-laptop");
        subscribe(student(ama), body(e, Browser.create())).andExpect(status().isNoContent());
        jdbc.update("UPDATE push_subscriptions SET last_success_at = ?, created_at = ? WHERE endpoint = ?",
                Timestamp.from(Instant.now().minusSeconds(60)), Timestamp.from(Instant.now().minusSeconds(3600)), e);

        subscribe(student(kofi), body(e, Browser.create())).andExpect(status().isNoContent());
        assertThat(rows(e)).hasSize(1);
        assertThat(((Number) rows(e).getFirst().get("owner_id")).longValue()).isEqualTo(kofi);
        assertThat(rows(e).getFirst().get("last_success_at")).isNull();
        assertThat(((Timestamp) rows(e).getFirst().get("created_at")).toInstant())
                .isAfter(Instant.now().minusSeconds(600));
        assertThat(count("STUDENT", ama)).isZero();

        // a lecturer with the same numeric id as a student is a different owner
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b40-move"), "pw-123456789");
        subscribe(TestAuth.bearer(jwt, lecturerId, "LECTURER"), body(e, Browser.create()))
                .andExpect(status().isNoContent());
        assertThat(rows(e).getFirst().get("owner_role")).isEqualTo("LECTURER");
        assertThat(count("STUDENT", kofi)).isZero();
    }

    @Test
    void atMostFiveDevicesPerUser() throws Exception {
        String[] mine = new String[5];
        for (int i = 0; i < 5; i++) {
            mine[i] = endpoint("five-" + i);
            subscribe(student(ama), body(mine[i], Browser.create())).andExpect(status().isNoContent());
        }
        subscribe(student(ama), body(endpoint("sixth"), Browser.create())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("too_many_subscriptions"));
        assertThat(count("STUDENT", ama)).isEqualTo(5);
        // renewing one of the five still works
        subscribe(student(ama), body(mine[2], Browser.create())).andExpect(status().isNoContent());
        // moving another user's endpoint in counts too
        String kofis = endpoint("kofi");
        subscribe(student(kofi), body(kofis, Browser.create())).andExpect(status().isNoContent());
        subscribe(student(ama), body(kofis, Browser.create())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("too_many_subscriptions"));
        assertThat(((Number) rows(kofis).getFirst().get("owner_id")).longValue()).isEqualTo(kofi);
        // after removing one there is room again
        unsubscribe(student(ama), mine[0]).andExpect(status().isNoContent());
        subscribe(student(ama), body(endpoint("sixth"), Browser.create())).andExpect(status().isNoContent());
        assertThat(count("STUDENT", ama)).isEqualTo(5);
    }

    @Test
    void removingTouchesOnlyTheCallersOwnAndAlwaysAnswers204() throws Exception {
        String e = endpoint("remove");
        subscribe(student(ama), body(e, Browser.create())).andExpect(status().isNoContent());

        unsubscribe(student(kofi), e).andExpect(status().isNoContent());
        assertThat(rows(e)).hasSize(1);
        long lecturerId = TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b40-rm"), "pw-123456789");
        jdbc.update("UPDATE push_subscriptions SET owner_id = ? WHERE endpoint = ?", lecturerId, e);
        unsubscribe(TestAuth.bearer(jwt, lecturerId, "LECTURER"), e).andExpect(status().isNoContent());
        assertThat(rows(e)).as("a lecturer can't remove a student's device with the same id").hasSize(1);
        jdbc.update("UPDATE push_subscriptions SET owner_id = ? WHERE endpoint = ?", ama, e);

        unsubscribe(student(ama), endpoint("never-saved")).andExpect(status().isNoContent());
        unsubscribe(student(ama), e).andExpect(status().isNoContent());
        assertThat(rows(e)).isEmpty();
        unsubscribe(student(ama), e).andExpect(status().isNoContent());

        // an unlinked student can still clean up their device
        String u = endpoint("unlinked");
        subscribe(student(kofi), body(u, Browser.create())).andExpect(status().isNoContent());
        jdbc.update("UPDATE students SET google_sub = NULL WHERE id = ?", kofi);
        unsubscribe(student(kofi), u).andExpect(status().isNoContent());
        assertThat(rows(u)).isEmpty();
    }

    @Test
    void signInIsRequiredAndAnUnlinkedStudentCannotSave() throws Exception {
        String e = endpoint("anon");
        mvc.perform(post("/push/subscriptions").contentType(MediaType.APPLICATION_JSON).content(body(e,
                Browser.create()))).andExpect(status().isUnauthorized());
        mvc.perform(delete("/push/subscriptions").contentType(MediaType.APPLICATION_JSON)
                .content("{\"endpoint\":\"" + e + "\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/push/subscriptions").header("Authorization", "Bearer not.a.jwt")
                .contentType(MediaType.APPLICATION_JSON).content(body(e, Browser.create())))
                .andExpect(status().isUnauthorized());

        jdbc.update("UPDATE students SET google_sub = NULL WHERE id = ?", kofi);
        subscribe(student(kofi), body(e, Browser.create())).andExpect(status().isUnauthorized());
        // a token for a lecturer who no longer exists
        subscribe(TestAuth.bearer(jwt, 987_654_321L, "LECTURER"), body(e, Browser.create()))
                .andExpect(status().isUnauthorized());
        assertThat(rows(e)).isEmpty();
    }

    @Test
    void invalidSubscriptionsAreRejected() throws Exception {
        Browser b = Browser.create();
        String ok = endpoint("valid");
        String[] notAPushService = {
                body("http://fcm.googleapis.com/fcm/send/x", b),
                body("https://evil.test/collect", b),                       // unknown host
                body("https://169.254.169.254/latest", b),                  // IP literals
                body("https://127.0.0.1/x", b),
                body("https://[::1]/x", b),
                body("https://fcm.googleapis.com.evil.test/x", b),
                body("https://notify.windows.com.evil.test/x", b),
                body("https://evilpush.apple.com/x", b),
                body("https://fcm.googleapis.com:8443/x", b),               // other port
                body("https://user@fcm.googleapis.com/x", b),               // userinfo
                body("https://user:pw@web.push.apple.com/x", b),
                body("ftp://fcm.googleapis.com/x", b),
                body("fcm.googleapis.com/x", b),
        };
        for (String json : notAPushService) {
            subscribe(student(ama), json).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("invalid_push_endpoint"));
        }
        String[] bad = {
                "{}",
                "{\"endpoint\":\"" + ok + "\"}",
                body("https://fcm.googleapis.com/" + "x".repeat(2048), b),
                body("https://fcm.googleapis.com/a b", b),
                "{\"endpoint\":\"" + ok + "\",\"keys\":{\"p256dh\":\"AAAA\",\"auth\":\"" + b.authB64() + "\"}}",
                "{\"endpoint\":\"" + ok + "\",\"keys\":{\"p256dh\":\"" + b.p256dh() + "\",\"auth\":\"AAAA\"}}",
                "{\"endpoint\":\"" + ok + "\",\"keys\":{\"p256dh\":\"" + b.p256dh() + "\",\"auth\":\"\"}}",
                "{\"endpoint\":\"" + ok + "\",\"keys\":{\"p256dh\":\"!!\",\"auth\":\"" + b.authB64() + "\"}}",
        };
        for (String json : bad) {
            subscribe(student(ama), json).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("validation_failed"));
        }
        assertThat(count("STUDENT", ama)).isZero();
        // every browser's push service is accepted
        for (String host : List.of("fcm.googleapis.com", "updates.push.services.mozilla.com", "web.push.apple.com",
                "wns2-par02p.notify.windows.com", "FCM.googleapis.com:443")) {
            subscribe(student(kofi), body("https://" + host + "/p/" + UUID.randomUUID(), Browser.create()))
                    .andExpect(status().isNoContent());
        }
    }

    @Test
    void savingIsRateLimitedPerUser() throws Exception {
        String e = endpoint("rate");
        Browser b = Browser.create();
        for (int i = 0; i < PushService.SUBSCRIPTIONS.capacity(); i++) {
            subscribe(student(ama), body(e, b)).andExpect(status().isNoContent());
        }
        subscribe(student(ama), body(e, b)).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("rate_limited"));
        unsubscribe(student(ama), e).andExpect(status().isTooManyRequests());
        // another student is not affected
        subscribe(student(kofi), body(endpoint("rate-kofi"), b)).andExpect(status().isNoContent());
    }

    @Test
    void unlinkingAStudentDeletesTheirDevices() throws Exception {
        String one = endpoint("unlink-1");
        String two = endpoint("unlink-2");
        String other = endpoint("unlink-other");
        subscribe(student(ama), body(one, Browser.create())).andExpect(status().isNoContent());
        subscribe(student(ama), body(two, Browser.create())).andExpect(status().isNoContent());
        subscribe(student(kofi), body(other, Browser.create())).andExpect(status().isNoContent());

        mvc.perform(post("/admin/students/" + ama + "/unlink").header("Authorization", TestAuth.adminBearer(jwt, jdbc))
                .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"" + TEST_ADMIN_PASSWORD + "\"}"))
                .andExpect(status().isOk());
        assertThat(count("STUDENT", ama)).isZero();
        assertThat(rows(other)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT details FROM audit_log WHERE action = 'student.unlink' AND target = ? "
                + "ORDER BY id DESC LIMIT 1", String.class, "student:" + ama)).contains("pushSubscriptionsRemoved");
    }

    @Test
    void theRetentionPurgeDeletesSubscriptionsUnusedFor400Days() throws Exception {
        String stale = endpoint("stale");
        String neverSent = endpoint("never-sent");
        String recent = endpoint("recent");
        String newOne = endpoint("new");
        for (String e : List.of(stale, neverSent, recent, newOne)) {
            subscribe(student(ama), body(e, Browser.create())).andExpect(status().isNoContent());
        }
        Instant old = Instant.now().minus(Duration.ofDays(401));
        jdbc.update("UPDATE push_subscriptions SET created_at = ?, last_success_at = ? WHERE endpoint = ?",
                Timestamp.from(old), Timestamp.from(old), stale);
        jdbc.update("UPDATE push_subscriptions SET created_at = ? WHERE endpoint = ?", Timestamp.from(old), neverSent);
        jdbc.update("UPDATE push_subscriptions SET created_at = ?, last_success_at = ? WHERE endpoint = ?",
                Timestamp.from(old), Timestamp.from(Instant.now().minus(Duration.ofDays(399))), recent);

        Object purge = context.getBean("retentionPurge");
        Method run = purge.getClass().getDeclaredMethod("purge");
        run.setAccessible(true);
        run.invoke(purge);

        assertThat(rows(stale)).isEmpty();
        assertThat(rows(neverSent)).isEmpty();
        assertThat(rows(recent)).hasSize(1);
        assertThat(rows(newOne)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = 'retention.purge_push'",
                Integer.class)).isPositive();
    }
}
