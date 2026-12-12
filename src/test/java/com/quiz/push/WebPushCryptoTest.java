package com.quiz.push;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** RFC 8291 message encryption (aes128gcm), checked against the RFC's own example (Section 5, Appendix A). */
class WebPushCryptoTest {

    // RFC 8291 Appendix A (whitespace removed)
    static final String PLAINTEXT = "V2hlbiBJIGdyb3cgdXAsIEkgd2FudCB0byBiZSBhIHdhdGVybWVsb24";
    static final String AS_PUBLIC = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
    static final String UA_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
    static final String UA_PRIVATE = "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94";
    static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
    static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
    static final String HEADER = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
    static final String CIPHERTEXT = "8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEsbI_0LpXMuGvnzQ";
    // RFC 8291 Section 5: the whole body
    static final String BODY = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml"
            + "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT"
            + "pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN";

    static byte[] b64(String s) {
        return Base64.getUrlDecoder().decode(s);
    }

    static String b64(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    @Test
    void producesTheRfc8291AppendixAMessageExactly() {
        KeyPair as = new KeyPair(EcKeys.publicKey(b64(AS_PUBLIC)), EcKeys.privateKey(b64(AS_PRIVATE)));
        byte[] body = WebPushCrypto.encrypt(b64(PLAINTEXT), b64(UA_PUBLIC), b64(AUTH), as, b64(SALT));

        assertThat(b64(body)).isEqualTo(BODY);
        // 86-octet header + 41 + 1 delimiter + 16 tag (the RFC example says Content-Length: 145, an erratum)
        assertThat(body).hasSize(144);
        assertThat(Arrays.copyOfRange(body, 0, 86)).isEqualTo(b64(HEADER));
        assertThat(Arrays.copyOfRange(body, 86, body.length)).isEqualTo(b64(CIPHERTEXT));
        assertThat(new String(b64(PLAINTEXT), StandardCharsets.UTF_8)).isEqualTo("When I grow up, I want to be a watermelon");
    }

    @Test
    void theRfcKeysRoundTripThroughRawForm() {
        assertThat(b64(EcKeys.raw(EcKeys.publicKey(b64(UA_PUBLIC))))).isEqualTo(UA_PUBLIC);
        // the private key belongs to the public key
        assertThat(EcKeys.matches(EcKeys.publicKey(b64(AS_PUBLIC)), EcKeys.privateKey(b64(AS_PRIVATE)))).isTrue();
        assertThat(EcKeys.matches(EcKeys.publicKey(b64(UA_PUBLIC)), EcKeys.privateKey(b64(AS_PRIVATE)))).isFalse();
    }

    @Test
    void aFreshMessageUsesNewKeysAndSaltAndTheReceiverCanDecryptIt() {
        KeyPair ua = EcKeys.generate();
        byte[] auth = new byte[16];
        Arrays.fill(auth, (byte) 7);
        byte[] plain = "{\"kind\":\"lap_opened\"}".getBytes(StandardCharsets.UTF_8);

        byte[] one = WebPushCrypto.encrypt(plain, EcKeys.raw((ECPublicKey) ua.getPublic()), auth);
        byte[] two = WebPushCrypto.encrypt(plain, EcKeys.raw((ECPublicKey) ua.getPublic()), auth);

        assertThat(one).isNotEqualTo(two);
        assertThat(PushTestKeys.decrypt(one, (ECPrivateKey) ua.getPrivate(), (ECPublicKey) ua.getPublic(), auth))
                .isEqualTo(plain);
        assertThat(PushTestKeys.decrypt(two, (ECPrivateKey) ua.getPrivate(), (ECPublicKey) ua.getPublic(), auth))
                .isEqualTo(plain);
    }

    @Test
    void theRfcExampleAlsoDecryptsWithTheReceiversKey() {
        byte[] body = b64(BODY);
        byte[] plain = PushTestKeys.decrypt(body, EcKeys.privateKey(b64(UA_PRIVATE)), EcKeys.publicKey(b64(UA_PUBLIC)),
                b64(AUTH));
        assertThat(plain).isEqualTo(b64(PLAINTEXT));
    }

    @Test
    void rejectsKeysThatAreNotP256Points() {
        byte[] notOnCurve = b64(UA_PUBLIC).clone();
        notOnCurve[64] ^= 1;
        assertThat(EcKeys.isValidPublic(b64(UA_PUBLIC))).isTrue();
        assertThat(EcKeys.isValidPublic(notOnCurve)).isFalse();
        assertThat(EcKeys.isValidPublic(new byte[65])).isFalse();
        assertThat(EcKeys.isValidPublic(Arrays.copyOf(b64(UA_PUBLIC), 33))).isFalse();
        assertThatThrownBy(() -> EcKeys.publicKey(notOnCurve)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WebPushCrypto.encrypt(new byte[1], b64(UA_PUBLIC), new byte[5]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesAMessageTooLargeForOneRecord() {
        assertThatThrownBy(() -> WebPushCrypto.encrypt(new byte[4080], b64(UA_PUBLIC), b64(AUTH)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(WebPushCrypto.encrypt(new byte[4079], b64(UA_PUBLIC), b64(AUTH))).hasSize(86 + 4080 + 16);
    }
}
