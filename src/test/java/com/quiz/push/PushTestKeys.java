package com.quiz.push;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;
import java.util.Base64;

/**
 * Test-only: throwaway VAPID keys made fresh for each run (never real keys), and the receiving browser's side of
 * RFC 8291, so tests can read what was pushed.
 */
final class PushTestKeys {

    private PushTestKeys() {
    }

    /** A new VAPID key pair as the environment variables would hold it: {publicKey, privateKey}, base64url. */
    static String[] vapid() {
        KeyPair pair = EcKeys.generate();
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        return new String[]{enc.encodeToString(EcKeys.raw((ECPublicKey) pair.getPublic())),
                enc.encodeToString(EcKeys.rawPrivate((ECPrivateKey) pair.getPrivate()))};
    }

    /** A browser's subscription keys: the key pair and a 16-byte auth secret. */
    record Browser(KeyPair keys, byte[] auth) {
        static Browser create() {
            byte[] auth = new byte[16];
            new java.security.SecureRandom().nextBytes(auth);
            return new Browser(EcKeys.generate(), auth);
        }

        String p256dh() {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(EcKeys.raw((ECPublicKey) keys.getPublic()));
        }

        String authB64() {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(auth);
        }

        String open(byte[] body) {
            return new String(decrypt(body, (ECPrivateKey) keys.getPrivate(), (ECPublicKey) keys.getPublic(), auth),
                    StandardCharsets.UTF_8);
        }
    }

    /** RFC 8291 decryption of a single-record aes128gcm body, as the browser does it. */
    static byte[] decrypt(byte[] body, ECPrivateKey uaPrivate, ECPublicKey uaPublic, byte[] auth) {
        try {
            ByteBuffer in = ByteBuffer.wrap(body);
            byte[] salt = new byte[16];
            in.get(salt);
            int rs = in.getInt();
            int idLen = in.get() & 0xff;
            byte[] asPublicRaw = new byte[idLen];
            in.get(asPublicRaw);
            byte[] ciphertext = new byte[in.remaining()];
            in.get(ciphertext);
            if (rs != 4096 || ciphertext.length > rs) {
                throw new IllegalArgumentException("unexpected record size");
            }
            KeyAgreement ka = KeyAgreement.getInstance("ECDH");
            ka.init(uaPrivate);
            ka.doPhase(EcKeys.publicKey(asPublicRaw), true);
            byte[] ecdh = ka.generateSecret();
            byte[] uaRaw = EcKeys.raw(uaPublic);
            byte[] prkKey = hmac(auth, ecdh);
            byte[] keyInfo = concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), uaRaw, asPublicRaw,
                    new byte[]{1});
            byte[] ikm = hmac(prkKey, keyInfo);
            byte[] prk = hmac(salt, ikm);
            byte[] cek = Arrays.copyOf(hmac(prk, concat("Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII),
                    new byte[]{1})), 16);
            byte[] nonce = Arrays.copyOf(hmac(prk, concat("Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII),
                    new byte[]{1})), 12);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
            byte[] padded = c.doFinal(ciphertext);
            int end = padded.length - 1;
            while (end >= 0 && padded[end] == 0) {
                end--;
            }
            if (end < 0 || padded[end] != 2) {
                throw new IllegalArgumentException("missing last-record delimiter");
            }
            return Arrays.copyOf(padded, end);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) {
            n += p.length;
        }
        byte[] out = new byte[n];
        int at = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, at, p.length);
            at += p.length;
        }
        return out;
    }
}
