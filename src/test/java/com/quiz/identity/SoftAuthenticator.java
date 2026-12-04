package com.quiz.identity;

import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.data.attestation.authenticator.EC2COSEKey;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A software passkey for tests: one ES256 key pair, attestation "none", user verification on. Builds the
 * {@code RegistrationResponseJSON} and {@code AuthenticationResponseJSON} a browser would send.
 */
final class SoftAuthenticator {

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final ObjectConverter CONVERTER = new ObjectConverter();

    final byte[] credentialId;
    private final KeyPair keys;
    private final String origin;
    private final String rpId;
    private String userHandle;
    int signCount;

    SoftAuthenticator(String origin, String rpId) throws Exception {
        this.origin = origin;
        this.rpId = rpId;
        this.credentialId = UUID.randomUUID().toString().getBytes(StandardCharsets.US_ASCII);
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        this.keys = gen.generateKeyPair();
    }

    String id() {
        return B64.encodeToString(credentialId);
    }

    /** The registration response for options {challenge, user.id}. */
    String register(String challenge, String userHandle) throws Exception {
        this.userHandle = userHandle;
        byte[] clientData = clientData("webauthn.create", challenge);
        byte[] cose = CONVERTER.getCborConverter().writeValueAsBytes(
                EC2COSEKey.create((ECPublicKey) keys.getPublic(), COSEAlgorithmIdentifier.ES256));
        ByteArrayOutputStream authData = new ByteArrayOutputStream();
        authData.write(sha256(rpId.getBytes(StandardCharsets.UTF_8)));
        authData.write(0x45);                                   // UP | UV | AT
        authData.write(ByteBuffer.allocate(4).putInt(signCount).array());
        authData.write(new byte[16]);                           // AAGUID
        authData.write(ByteBuffer.allocate(2).putShort((short) credentialId.length).array());
        authData.write(credentialId);
        authData.write(cose);
        Map<String, Object> attestation = new LinkedHashMap<>();
        attestation.put("fmt", "none");
        attestation.put("attStmt", Map.of());
        attestation.put("authData", authData.toByteArray());
        byte[] attestationObject = CONVERTER.getCborConverter().writeValueAsBytes(attestation);
        return """
                {"id":"%s","rawId":"%s","type":"public-key","authenticatorAttachment":"platform",
                 "response":{"clientDataJSON":"%s","attestationObject":"%s","transports":["internal"]},
                 "clientExtensionResults":{}}""".formatted(id(), id(), B64.encodeToString(clientData),
                B64.encodeToString(attestationObject));
    }

    /** The assertion for {@code challenge}; the signature covers authData + SHA-256(clientDataJSON). */
    String authenticate(String challenge) throws Exception {
        return authenticate(challenge, false);
    }

    String authenticate(String challenge, boolean badSignature) throws Exception {
        byte[] clientData = clientData("webauthn.get", challenge);
        ByteArrayOutputStream authData = new ByteArrayOutputStream();
        authData.write(sha256(rpId.getBytes(StandardCharsets.UTF_8)));
        authData.write(0x05);                                   // UP | UV
        authData.write(ByteBuffer.allocate(4).putInt(signCount).array());
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(keys.getPrivate());
        signer.update(authData.toByteArray());
        signer.update(sha256(clientData));
        byte[] signature = signer.sign();
        if (badSignature) {
            signature[signature.length - 1] ^= 1;
        }
        return """
                {"id":"%s","rawId":"%s","type":"public-key","authenticatorAttachment":"platform",
                 "response":{"clientDataJSON":"%s","authenticatorData":"%s","signature":"%s","userHandle":"%s"},
                 "clientExtensionResults":{}}""".formatted(id(), id(), B64.encodeToString(clientData),
                B64.encodeToString(authData.toByteArray()), B64.encodeToString(signature), userHandle);
    }

    private byte[] clientData(String type, String challenge) {
        return ("{\"type\":\"" + type + "\",\"challenge\":\"" + challenge + "\",\"origin\":\"" + origin
                + "\",\"crossOrigin\":false}").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] sha256(byte[] data) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }
}
