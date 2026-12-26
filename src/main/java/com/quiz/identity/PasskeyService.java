package com.quiz.identity;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.common.RateLimiter;
import com.quiz.identity.AuthService.Session;
import com.quiz.identity.PasskeyRepository.StoredPasskey;
import com.quiz.identity.StudentRepository.Student;
import com.webauthn4j.WebAuthnManager;
import com.webauthn4j.converter.AttestedCredentialDataConverter;
import com.webauthn4j.converter.exception.DataConversionException;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.credential.CredentialRecordImpl;
import com.webauthn4j.data.AuthenticationData;
import com.webauthn4j.data.AuthenticationParameters;
import com.webauthn4j.data.AuthenticatorTransport;
import com.webauthn4j.data.PublicKeyCredentialParameters;
import com.webauthn4j.data.PublicKeyCredentialType;
import com.webauthn4j.data.RegistrationData;
import com.webauthn4j.data.RegistrationParameters;
import com.webauthn4j.data.attestation.authenticator.AttestedCredentialData;
import com.webauthn4j.data.attestation.authenticator.AuthenticatorData;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;
import com.webauthn4j.data.attestation.statement.NoneAttestationStatement;
import com.webauthn4j.data.client.Origin;
import com.webauthn4j.data.client.challenge.DefaultChallenge;
import com.webauthn4j.server.ServerProperty;
import com.webauthn4j.verifier.exception.VerificationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Passkeys for students (WebAuthn, discoverable credentials, user verification required). A student has at most
 * {@link PasskeyCount#MAX} (one device); to move to a new phone they remove it, or an admin resets it. Each ceremony's challenge is kept for 5 minutes and used once.
 */
@Service
public class PasskeyService {

    static final Duration CEREMONY_TTL = Duration.ofMinutes(5);
    static final RateLimiter.Limit REGISTRATION_OPTIONS =
            new RateLimiter.Limit("passkey-registration-options", 20, Duration.ofHours(1));
    /** Signing in is public, and a whole campus can share one address: a high limit for everyone together. */
    static final RateLimiter.Limit AUTHENTICATION_OPTIONS =
            new RateLimiter.Limit("passkey-authentication-options", 3000, Duration.ofMinutes(1));
    static final RateLimiter.Limit PASSKEY_REMOVAL =
            new RateLimiter.Limit("passkey-removal", 10, Duration.ofHours(1));

    private static final List<PublicKeyCredentialParameters> ALGORITHMS = List.of(
            new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.ES256),
            new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.EdDSA),
            new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.RS256));
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    // ── options sent to the browser (WebAuthn JSON) ──

    public record RelyingParty(String id, String name) {
    }

    public record UserEntity(String id, String name, String displayName) {
    }

    public record CredentialParameter(String type, long alg) {
    }

    public record CredentialDescriptor(String type, String id) {
    }

    public record AuthenticatorSelection(String residentKey, boolean requireResidentKey, String userVerification) {
    }

    public record CreationOptions(String challenge, RelyingParty rp, UserEntity user,
                                  List<CredentialParameter> pubKeyCredParams, long timeout, String attestation,
                                  AuthenticatorSelection authenticatorSelection,
                                  List<CredentialDescriptor> excludeCredentials) {
    }

    public record RequestOptions(String challenge, String rpId, long timeout, String userVerification,
                                 List<CredentialDescriptor> allowCredentials) {
    }

    public record RegistrationOptions(String ceremonyId, CreationOptions publicKey) {
    }

    public record AuthenticationOptions(String ceremonyId, RequestOptions publicKey) {
    }

    public record Passkey(String id, String label, String createdAt, String lastUsedAt) {
    }

    private enum Kind { REGISTRATION, AUTHENTICATION }

    private record Ceremony(Kind kind, byte[] challenge, Long studentId) {
    }

    private final Cache<String, Ceremony> ceremonies = Caffeine.newBuilder()
            .expireAfterWrite(CEREMONY_TTL)
            .maximumSize(200_000)
            .build();
    private final SecureRandom random = new SecureRandom();
    private final ObjectConverter converter = new ObjectConverter();
    private final WebAuthnManager webAuthn = WebAuthnManager.createNonStrictWebAuthnManager(converter);
    private final AttestedCredentialDataConverter attestedConverter = new AttestedCredentialDataConverter(converter);

    private final PasskeyRepository passkeys;
    private final StudentRepository students;
    private final AuthService auth;
    private final RateLimiter rateLimiter;
    private final AuditService audit;
    private final Clock clock;
    private final Origin origin;
    private final String rpId;
    private final RefreshTokenRepository refreshTokens;
    private PhoneChangeService phoneChanges;

    /** B61: set after construction (it shares beans with this service). */
    @org.springframework.beans.factory.annotation.Autowired
    void setPhoneChanges(PhoneChangeService phoneChanges) {
        this.phoneChanges = phoneChanges;
    }

    public PasskeyService(PasskeyRepository passkeys, StudentRepository students, AuthService auth,
                          RateLimiter rateLimiter, AuditService audit, Clock clock,
                          @Value("${app.frontend-origin}") String frontendOrigin,
                          RefreshTokenRepository refreshTokens) {
        this.passkeys = passkeys;
        this.students = students;
        this.auth = auth;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.clock = clock;
        String trimmed = frontendOrigin.replaceAll("/+$", "");
        this.origin = new Origin(trimmed);
        this.rpId = URI.create(trimmed).getHost();
        this.refreshTokens = refreshTokens;
    }

    String rpId() {
        return rpId;
    }

    public List<Passkey> list(long studentId) {
        return passkeys.forStudent(studentId).stream()
                .map(p -> new Passkey(String.valueOf(p.id()), p.label(), p.createdAt().toString(),
                        p.lastUsedAt() == null ? null : p.lastUsedAt().toString()))
                .toList();
    }

    @Transactional
    public void remove(long studentId, long passkeyId) {
        rateLimiter.check(PASSKEY_REMOVAL, "student:" + studentId);
        if (passkeys.delete(studentId, passkeyId) != 1) {
            throw ApiException.notFound("passkey_not_found", "No such passkey.");
        }
        refreshTokens.revokeOwner(AuthService.OWNER_STUDENT, studentId, clock.instant());
        audit.record(new Actor("STUDENT", String.valueOf(studentId)), "passkey.remove", "passkey:" + passkeyId,
                "Student removed this passkey.", Map.of("studentId", studentId));
    }

    @Transactional
    public RegistrationOptions registrationOptions(long studentId, String deviceHash) {
        // B61: after an approved phone change, only the asking browser may add the new passkey
        phoneChanges.checkRegistration(studentId, deviceHash);
        Student student = linkedStudent(studentId);
        rateLimiter.check(REGISTRATION_OPTIONS, "student:" + studentId);
        List<StoredPasskey> existing = passkeys.forStudent(studentId);
        if (existing.size() >= PasskeyCount.MAX) {
            throw limitReached();
        }
        String handle = passkeys.ensureUserHandle(studentId, B64.encodeToString(randomBytes(32)));
        byte[] challenge = randomBytes(32);
        String ceremonyId = UUID.randomUUID().toString();
        ceremonies.put(ceremonyId, new Ceremony(Kind.REGISTRATION, challenge, studentId));
        String name = student.displayName() == null ? student.indexNumber() : student.displayName();
        return new RegistrationOptions(ceremonyId, new CreationOptions(
                B64.encodeToString(challenge),
                new RelyingParty(rpId, "ClassQuiz"),
                new UserEntity(handle, student.indexNumber(), name),
                ALGORITHMS.stream().map(a -> new CredentialParameter("public-key", a.getAlg().getValue())).toList(),
                CEREMONY_TTL.toMillis(), "none",
                new AuthenticatorSelection("required", true, "required"),
                existing.stream().map(p -> new CredentialDescriptor("public-key", p.credentialId())).toList()));
    }

    /** Verifies and stores the new passkey, then signs the student in again as passkey-verified. */
    @Transactional
    public Session register(long studentId, String ceremonyId, String label, String credentialJson, String deviceHash) {
        Ceremony ceremony = take(ceremonyId, Kind.REGISTRATION);
        if (ceremony.studentId() == null || ceremony.studentId() != studentId) {
            throw ceremonyExpired();
        }
        phoneChanges.checkRegistration(studentId, deviceHash);
        Student student = linkedStudent(studentId);
        RegistrationData data;
        try {
            data = webAuthn.verifyRegistrationResponseJSON(credentialJson, new RegistrationParameters(
                    server(ceremony), ALGORITHMS, true,
                    true));
        } catch (DataConversionException | VerificationException | IllegalArgumentException e) {
            throw invalid(HttpStatus.BAD_REQUEST);
        }
        AuthenticatorData<?> authData = data.getAttestationObject().getAuthenticatorData();
        AttestedCredentialData attested = authData.getAttestedCredentialData();
        if (attested == null) {
            throw invalid(HttpStatus.BAD_REQUEST);
        }
        passkeys.lockStudent(studentId);
        if (passkeys.forStudent(studentId).size() >= PasskeyCount.MAX) {
            throw limitReached();
        }
        String credentialId = B64.encodeToString(attested.getCredentialId());
        String transports = data.getTransports() == null ? null : data.getTransports().stream()
                .map(AuthenticatorTransport::getValue).collect(Collectors.joining(","));
        try {
            passkeys.insert(studentId, credentialId, attestedConverter.convert(attested), authData.getSignCount(),
                    authData.isFlagUV(), authData.isFlagBE(), authData.isFlagBS(), transports, cleanLabel(label));
        } catch (DuplicateKeyException e) {
            throw invalid(HttpStatus.BAD_REQUEST);
        }
        phoneChanges.consume(studentId);
        audit.record(new Actor("STUDENT", String.valueOf(studentId)), "student.passkey_register",
                "student:" + studentId, null, Map.of("passkeyCount", passkeys.forStudent(studentId).size()));
        return auth.startStudentSession(student, true, deviceHash);
    }

    public AuthenticationOptions authenticationOptions() {
        rateLimiter.check(AUTHENTICATION_OPTIONS, "all");
        byte[] challenge = randomBytes(32);
        String ceremonyId = UUID.randomUUID().toString();
        ceremonies.put(ceremonyId, new Ceremony(Kind.AUTHENTICATION, challenge, null));
        return new AuthenticationOptions(ceremonyId, new RequestOptions(B64.encodeToString(challenge), rpId,
                CEREMONY_TTL.toMillis(), "required", List.of()));
    }

    @Transactional
    public Session authenticate(String ceremonyId, String credentialJson, String deviceHash) {
        Ceremony ceremony = take(ceremonyId, Kind.AUTHENTICATION);
        AuthenticationData parsed;
        try {
            parsed = webAuthn.parseAuthenticationResponseJSON(credentialJson);
        } catch (DataConversionException | IllegalArgumentException e) {
            throw invalid(HttpStatus.UNAUTHORIZED);
        }
        StoredPasskey stored = passkeys.findByCredentialId(B64.encodeToString(parsed.getCredentialId()))
                .orElseThrow(() -> invalid(HttpStatus.UNAUTHORIZED));
        Student student = students.findById(stored.studentId()).orElseThrow(() -> invalid(HttpStatus.UNAUTHORIZED));
        if (!student.linked()) {
            throw new ApiException(HttpStatus.LOCKED, "link_locked",
                    "This account was unlinked by an admin. Continue with Google to link it again.");
        }
        byte[] userHandle = parsed.getUserHandle();
        if (userHandle != null && !Arrays.equals(userHandle,
                passkeys.userHandle(student.id()).map(B64D::decode).orElse(new byte[0]))) {
            throw invalid(HttpStatus.UNAUTHORIZED);
        }
        CredentialRecordImpl record = new CredentialRecordImpl(new NoneAttestationStatement(), stored.uvInitialized(),
                stored.backupEligible(), stored.backupState(), stored.signCount(),
                attestedConverter.convert(stored.attestedCredential()), null, null, null, transports(stored));
        try {
            webAuthn.verify(parsed, new AuthenticationParameters(
                    server(ceremony), record, null, true,
                    true));
        } catch (VerificationException e) {
            throw invalid(HttpStatus.UNAUTHORIZED);
        }
        AuthenticatorData<?> authData = parsed.getAuthenticatorData();
        passkeys.used(stored.id(), authData.getSignCount(), stored.uvInitialized() || authData.isFlagUV(),
                authData.isFlagBS(), clock.instant());
        return auth.startStudentSession(student, true, deviceHash);
    }

    private ServerProperty server(Ceremony ceremony) {
        return ServerProperty.builder().origin(origin).rpId(rpId)
                .challenge(new DefaultChallenge(ceremony.challenge())).build();
    }

    private Student linkedStudent(long studentId) {
        return students.findById(studentId).filter(Student::linked)
                .orElseThrow(() -> ApiException.unauthorized("unauthenticated", "Please sign in."));
    }

    /** The ceremony, removed so it can be used only once. */
    private Ceremony take(String ceremonyId, Kind kind) {
        Ceremony ceremony = ceremonyId == null ? null : ceremonies.asMap().remove(ceremonyId);
        if (ceremony == null || ceremony.kind() != kind) {
            throw ceremonyExpired();
        }
        return ceremony;
    }

    private static Set<AuthenticatorTransport> transports(StoredPasskey p) {
        if (p.transports() == null || p.transports().isBlank()) {
            return null;
        }
        Set<AuthenticatorTransport> set = new LinkedHashSet<>();
        for (String t : p.transports().split(",")) {
            set.add(AuthenticatorTransport.create(t));
        }
        return set;
    }

    static String cleanLabel(String label) {
        String clean = label == null ? "" : label.replaceAll("\\p{Cntrl}", "").replaceAll("[<>]", "").strip();
        if (clean.isEmpty()) {
            return "Passkey";
        }
        return clean.length() > 60 ? clean.substring(0, 60) : clean;
    }

    private byte[] randomBytes(int n) {
        byte[] bytes = new byte[n];
        random.nextBytes(bytes);
        return bytes;
    }

    private static ApiException limitReached() {
        return ApiException.conflict("passkey_limit_reached",
                "You already have a passkey on another device. Remove it first, or ask an admin to reset it.");
    }

    private static ApiException ceremonyExpired() {
        return ApiException.badRequest("passkey_ceremony_expired", "That took too long. Please try again.");
    }

    private static ApiException invalid(HttpStatus status) {
        return new ApiException(status, "passkey_invalid", "The passkey could not be verified. Please try again.");
    }
}
