package com.quiz.push;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/** RFC 8292 VAPID: an ES256 JWT for the push service's origin, signed with our key, plus that public key. */
class VapidTest {

    static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    @Test
    void theAuthorizationHeaderCarriesAnEs256JwtForThePushServiceOrigin() throws Exception {
        String[] keys = PushTestKeys.vapid();
        Vapid vapid = Vapid.of(keys[0], keys[1], "mailto:ops@classquiz.test", Clock.fixed(NOW, ZoneOffset.UTC))
                .orElseThrow();
        String header = vapid.authorization(URI.create("https://fcm.googleapis.com:443/fcm/send/abc?x=1"));

        assertThat(header).startsWith("vapid t=").contains(", k=" + keys[0]);
        String jwt = header.substring("vapid t=".length(), header.indexOf(','));
        String[] parts = jwt.split("\\.");
        assertThat(parts).hasSize(3);
        Base64.Decoder dec = Base64.getUrlDecoder();
        JsonNode head = JsonMapper.builder().build().readTree(dec.decode(parts[0]));
        JsonNode claims = JsonMapper.builder().build().readTree(dec.decode(parts[1]));
        assertThat(head.get("alg").asString()).isEqualTo("ES256");
        assertThat(head.get("typ").asString()).isEqualTo("JWT");
        assertThat(claims.get("aud").asString()).isEqualTo("https://fcm.googleapis.com");
        assertThat(claims.get("sub").asString()).isEqualTo("mailto:ops@classquiz.test");
        long exp = claims.get("exp").asLong();
        assertThat(exp).isGreaterThan(NOW.getEpochSecond()).isLessThanOrEqualTo(NOW.getEpochSecond() + 24 * 3600);
        assertThat(claims.size()).isEqualTo(3);

        Signature verify = Signature.getInstance("SHA256withECDSAinP1363Format");
        verify.initVerify(EcKeys.publicKey(dec.decode(keys[0])));
        verify.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        byte[] sig = dec.decode(parts[2]);
        assertThat(sig).hasSize(64);
        assertThat(verify.verify(sig)).isTrue();
    }

    @Test
    void theAudienceKeepsANonDefaultPort() {
        assertThat(Vapid.audience(URI.create("https://push.example.test:8443/p/1"))).isEqualTo(
                "https://push.example.test:8443");
        assertThat(Vapid.audience(URI.create("https://updates.push.services.mozilla.com/wpush/v2/x")))
                .isEqualTo("https://updates.push.services.mozilla.com");
    }

    @Test
    void pushIsOffWhenAnyVariableIsMissingOrTheKeysAreBad() {
        String[] keys = PushTestKeys.vapid();
        String[] other = PushTestKeys.vapid();
        Clock clock = Clock.systemUTC();
        assertThat(Vapid.of(keys[0], keys[1], "mailto:a@b.test", clock)).isPresent();
        assertThat(Vapid.of(keys[0], keys[1], "https://classquiz.test", clock)).isPresent();
        assertThat(Vapid.of(null, null, null, clock)).isEmpty();
        assertThat(Vapid.of("", "", "", clock)).isEmpty();
        assertThat(Vapid.of(keys[0], keys[1], " ", clock)).isEmpty();
        assertThat(Vapid.of(keys[0], null, "mailto:a@b.test", clock)).isEmpty();
        assertThat(Vapid.of(keys[0], other[1], "mailto:a@b.test", clock)).isEmpty();   // not a pair
        assertThat(Vapid.of("not-a-key", keys[1], "mailto:a@b.test", clock)).isEmpty();
        assertThat(Vapid.of(keys[0], keys[1], "ops@classquiz.test", clock)).isEmpty();  // needs mailto: or https:
    }
}
