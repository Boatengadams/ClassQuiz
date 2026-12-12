package com.quiz.push;

import com.quiz.MariaDbTestBase;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Push switched on with throwaway VAPID keys made for this test run, and a recording transport in place of the
 * real push services. Every class extending this shares one application context.
 */
@Import(PushTestBase.Transport.class)
abstract class PushTestBase extends MariaDbTestBase {

    static final String[] VAPID = PushTestKeys.vapid();

    @DynamicPropertySource
    static void push(DynamicPropertyRegistry registry) {
        registry.add("app.push.vapid-public-key", () -> VAPID[0]);
        registry.add("app.push.vapid-private-key", () -> VAPID[1]);
        registry.add("app.push.vapid-subject", () -> "mailto:ops@classquiz.test");
        registry.add("app.push.retry-delay", () -> "20ms");
    }

    /** One request a push service received. */
    record Sent(URI endpoint, Map<String, String> headers, byte[] body) {
    }

    /** Records every message; answers 201 unless a test sets a status per endpoint. */
    static class RecordingTransport implements PushTransport {
        final List<Sent> sent = new CopyOnWriteArrayList<>();
        final Map<String, Integer> statusByEndpoint = new ConcurrentHashMap<>();
        volatile Function<URI, Integer> fallback = u -> 201;

        @Override
        public int post(URI endpoint, Map<String, String> headers, byte[] body) {
            sent.add(new Sent(endpoint, Map.copyOf(headers), body));
            Integer status = statusByEndpoint.get(endpoint.toString());
            return status != null ? status : fallback.apply(endpoint);
        }

        List<Sent> to(String endpoint) {
            List<Sent> out = new ArrayList<>();
            for (Sent s : sent) {
                if (s.endpoint().toString().equals(endpoint)) {
                    out.add(s);
                }
            }
            return out;
        }
    }

    /** Resolves every host to a public address unless a test maps it to another one. */
    static class FakeResolver extends HostResolver {
        final Map<String, String> byHost = new ConcurrentHashMap<>();

        @Override
        InetAddress[] resolve(String host) throws UnknownHostException {
            return new InetAddress[]{InetAddress.getByName(byHost.getOrDefault(host, "142.250.180.10"))};
        }
    }

    @TestConfiguration
    static class Transport {
        @Bean
        @Primary
        RecordingTransport recordingTransport() {
            return new RecordingTransport();
        }

        @Bean
        @Primary
        FakeResolver fakeResolver() {
            return new FakeResolver();
        }
    }

    @Autowired RecordingTransport transport;
    @Autowired FakeResolver resolver;
    @Autowired PushNotifier notifier;

    /** Waits until every event and send started so far has finished. */
    void settle() throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        while (notifier.busy() > 0 && System.currentTimeMillis() < until) {
            Thread.sleep(10);
        }
        assertThat(notifier.busy()).as("push work still running").isZero();
    }

    static String endpoint(String tag) {
        return "https://fcm.googleapis.com/fcm/send/" + tag + "-" + java.util.UUID.randomUUID();
    }
}
