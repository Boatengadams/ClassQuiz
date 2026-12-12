package com.quiz.push;

import com.quiz.push.PushRepository.Subscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Sends one message to one device: encrypts it (RFC 8291), signs for the push service (VAPID), and handles the
 * answer. 2xx records the success; 404/410 means the subscription is gone, so it is deleted; 429, 5xx or a network
 * error is retried once; anything else is logged. Logs never hold the endpoint or anything about the person.
 */
@Component
class PushSender {

    /** What happened to one message. */
    enum Outcome { SENT, GONE, FAILED }

    static final String TTL_SECONDS = "3600";
    private static final Logger log = LoggerFactory.getLogger(PushSender.class);

    private final PushKeys keys;
    private final PushTransport transport;
    private final PushRepository repo;
    private final HostResolver resolver;
    private final Clock clock;
    private final Duration retryDelay;

    PushSender(PushKeys keys, PushTransport transport, PushRepository repo, HostResolver resolver, Clock clock,
               @Value("${app.push.retry-delay:2s}") Duration retryDelay) {
        this.resolver = resolver;
        this.keys = keys;
        this.transport = transport;
        this.repo = repo;
        this.clock = clock;
        this.retryDelay = retryDelay;
    }

    Outcome send(Subscription sub, byte[] payload, String kind, boolean urgent) {
        Vapid vapid = keys.vapid().orElse(null);
        if (vapid == null) {
            return Outcome.FAILED;
        }
        URI endpoint;
        byte[] p256dh = PushService.decode(sub.p256dh());
        byte[] auth = PushService.decode(sub.auth());
        if (!PushEndpoints.allowed(sub.endpoint())) {
            log.warn("push {} not sent: not a known push service", kind);
            return Outcome.FAILED;
        }
        endpoint = URI.create(sub.endpoint());
        String problem = "";
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0 && !pause()) {
                return Outcome.FAILED;
            }
            try {
                // SSRF: every address the host resolves to must be public (checked before each try)
                for (InetAddress address : resolver.resolve(endpoint.getHost())) {
                    if (!PushEndpoints.isPublic(address)) {
                        log.warn("push {} not sent: the push service resolved to a non-public address", kind);
                        return Outcome.FAILED;
                    }
                }
                byte[] body = WebPushCrypto.encrypt(payload, p256dh, auth);
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Authorization", vapid.authorization(endpoint));
                headers.put("TTL", TTL_SECONDS);
                headers.put("Urgency", urgent ? "high" : "normal");
                headers.put("Content-Encoding", "aes128gcm");
                headers.put("Content-Type", "application/octet-stream");
                int status = transport.post(endpoint, headers, body);
                if (status >= 200 && status < 300) {
                    repo.markSuccess(sub.id(), clock.instant());
                    return Outcome.SENT;
                }
                if (status == 404 || status == 410) {
                    repo.delete(sub.id());
                    return Outcome.GONE;
                }
                problem = "HTTP " + status;
                if (status != 429 && status < 500) {
                    break;   // the push service refused this message; sending it again won't help
                }
            } catch (IOException e) {
                problem = e.getClass().getSimpleName();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Outcome.FAILED;
            } catch (IllegalArgumentException e) {
                problem = "invalid subscription keys";
                break;
            }
        }
        log.warn("push {} not delivered: {}", kind, problem);
        return Outcome.FAILED;
    }

    private boolean pause() {
        try {
            Thread.sleep(retryDelay);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
