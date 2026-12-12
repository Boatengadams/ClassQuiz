package com.quiz.push;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

/**
 * RFC 8292 VAPID: identifies this server to push services with an ES256-signed JWT ({@code aud} the push
 * service's origin, {@code exp} 12 hours on, {@code sub} from {@code VAPID_SUBJECT}). Tokens are reused per
 * origin for an hour.
 */
final class Vapid {

    static final Duration TOKEN_LIFETIME = Duration.ofHours(12);
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private final ECPrivateKey privateKey;
    private final String publicKey;
    private final String subject;
    private final Clock clock;
    private final Cache<String, String> tokens = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(1))
            .maximumSize(100)
            .build();

    private Vapid(ECPrivateKey privateKey, String publicKey, String subject, Clock clock) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
        this.subject = subject;
        this.clock = clock;
    }

    /**
     * The sender, or empty when any of the three values is missing or they aren't a valid matching key pair and
     * a {@code mailto:} or {@code https:} subject. Never logs or echoes the keys.
     */
    static Optional<Vapid> of(String publicKey, String privateKey, String subject, Clock clock) {
        if (blank(publicKey) || blank(privateKey) || blank(subject)) {
            return Optional.empty();
        }
        String sub = subject.strip();
        if (!sub.startsWith("mailto:") && !sub.startsWith("https://")) {
            return Optional.empty();
        }
        try {
            Base64.Decoder dec = Base64.getUrlDecoder();
            ECPublicKey pub = EcKeys.publicKey(dec.decode(publicKey.strip()));
            ECPrivateKey priv = EcKeys.privateKey(dec.decode(privateKey.strip()));
            if (!EcKeys.matches(pub, priv)) {
                return Optional.empty();
            }
            return Optional.of(new Vapid(priv, B64.encodeToString(EcKeys.raw(pub)), sub, clock));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** The public key, URL-safe base64 without padding, as browsers need it for {@code applicationServerKey}. */
    String publicKey() {
        return publicKey;
    }

    /** The {@code Authorization} header value for a request to {@code endpoint}. */
    String authorization(URI endpoint) {
        String token = tokens.get(audience(endpoint), this::sign);
        return "vapid t=" + token + ", k=" + publicKey;
    }

    static String audience(URI endpoint) {
        int port = endpoint.getPort();
        return endpoint.getScheme() + "://" + endpoint.getHost() + (port == -1 || port == 443 ? "" : ":" + port);
    }

    private String sign(String audience) {
        long exp = clock.instant().plus(TOKEN_LIFETIME).getEpochSecond();
        String header = B64.encodeToString("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
        String claims = B64.encodeToString(("{\"aud\":" + json(audience) + ",\"exp\":" + exp + ",\"sub\":"
                + json(subject) + "}").getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + claims;
        try {
            Signature es256 = Signature.getInstance("SHA256withECDSAinP1363Format");
            es256.initSign(privateKey);
            es256.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + B64.encodeToString(es256.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("VAPID signing failed", e);
        }
    }

    /** A JSON string literal; the values are an origin and the configured subject, so escaping is minimal. */
    private static String json(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
