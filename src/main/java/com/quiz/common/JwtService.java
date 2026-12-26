package com.quiz.common;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Issues and checks the 15-minute access JWTs (HS256, signed with JWT_SECRET).
 * Claims: {@code sub} = account id, {@code typ} = LECTURER (lecturers table, incl. admins) or STUDENT,
 * {@code role} = STUDENT/LECTURER/ADMIN, {@code pkv} = passkey verified (students, B5).
 */
@Component
public class JwtService {

    public static final Duration ACCESS_TTL = Duration.ofMinutes(15);

    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private final String issuer;
    private final Clock clock;

    public JwtService(@Value("${app.jwt.secret}") String secret,
                      @Value("${app.jwt.issuer:classquiz}") String issuer, Clock clock) {
        SecretKey key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        NimbusJwtDecoder d = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        d.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        this.decoder = d;
        this.issuer = issuer;
        this.clock = clock;
    }

    public record AccessToken(String value, Instant expiresAt) {
    }

    public AccessToken issue(String subject, String ownerType, String role, boolean passkeyVerified) {
        return issue(subject, ownerType, role, passkeyVerified, null);
    }

    /** B52: {@code family} names the sign-in (refresh family) the token belongs to, so check-in can see it ended. */
    public AccessToken issue(String subject, String ownerType, String role, boolean passkeyVerified, String family) {
        Instant now = clock.instant();
        Instant exp = now.plus(ACCESS_TTL);
        JwtClaimsSet.Builder builder = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(subject)
                .issuedAt(now)
                .expiresAt(exp)
                .claim("typ", ownerType)
                .claim("role", role)
                .claim("pkv", passkeyVerified);
        if (family != null) {
            builder.claim("fam", family);
        }
        JwtClaimsSet claims = builder.build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return new AccessToken(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), exp);
    }

    public JwtDecoder decoder() {
        return decoder;
    }
}
