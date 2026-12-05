package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.test.context.TestPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B11: behind Caddy the failed-login limit (10 failures per email and client address) must key on the real client
 * address from X-Forwarded-For, and only when the request comes from the proxy. Real HTTP, so Tomcat's
 * RemoteIpValve runs; the test client connects from 127.0.0.1.
 */
@TestPropertySource(properties = "server.forward-headers-strategy=native")
class ForwardedForTest extends MariaDbTestBase {

    static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    static int failedLogin(int port, String email, String forwardedFor) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-For", forwardedFor)
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"email\":\"" + email + "\",\"password\":\"not-the-password-1\"}"))
                .build();
        return HTTP.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    static String email() {
        return "xff-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    }

    @Test
    void theProdProfileTrustsForwardedHeaders() throws Exception {
        var prod = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-prod.properties"));
        assertThat(prod.getProperty("server.forward-headers-strategy")).isEqualTo("native");
    }

    @Test
    void fromTheProxyTheLimitIsPerForwardedClient() throws Exception {
        String email = email();
        for (int i = 0; i < LoginThrottle.PAIR_LIMIT; i++) {
            assertThat(failedLogin(port, email, "203.0.113.5")).isEqualTo(401);
        }
        assertThat(failedLogin(port, email, "203.0.113.5")).isEqualTo(429);
        // another client behind the same proxy is not blocked
        assertThat(failedLogin(port, email, "203.0.113.6")).isEqualTo(401);
    }

    /** 127.0.0.1 is not a trusted proxy here, so X-Forwarded-For is ignored and the limit keys on 127.0.0.1. */
    @Nested
    @TestPropertySource(properties = "server.tomcat.remoteip.internal-proxies=192\\\\.0\\\\.2\\\\.1")
    class NotFromTheProxy {

        @LocalServerPort
        int port;

        @Test
        void aForgedHeaderDoesNotDodgeTheLimit() throws Exception {
            String email = email();
            for (int i = 0; i < LoginThrottle.PAIR_LIMIT; i++) {
                assertThat(failedLogin(port, email, "198.51.100." + i)).isEqualTo(401);
            }
            assertThat(failedLogin(port, email, "198.51.100.99")).isEqualTo(429);
        }
    }
}
