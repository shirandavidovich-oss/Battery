package com.shiran.battery;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import javax.crypto.Cipher;

/**
 * The two pieces of arithmetic Sunsynk's login asks for (since 2025):
 * an MD5 "sign" over the nonce, and the password encrypted with the RSA key the server hands out.
 * No Android classes here, so tests/CryptoTest.java can run it on a computer.
 */
public final class Crypto {
    private Crypto() {}

    static final String SOURCE = "sunsynk";
    /** The Sunsynk Connect app's own secret, used only to sign the request for the public key. */
    static final String APP_SECRET = "POWER_VIEW";

    public static String md5(String s) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** sign for GET /anonymous/publicKey */
    public static String publicKeySign(long nonce) {
        return md5("nonce=" + nonce + "&source=" + SOURCE + APP_SECRET);
    }

    /** sign for POST /oauth/token/new: the key's first 10 characters take the secret's place */
    public static String tokenSign(long nonce, String publicKey) {
        return md5("nonce=" + nonce + "&source=" + SOURCE + cleanKey(publicKey).substring(0, 10));
    }

    static String cleanKey(String key) {
        return key.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
    }

    /** RSA, PKCS#1 v1.5 padding, Base64 out — what the Sunsynk server expects for the password. */
    public static String encryptPassword(String password, String publicKey) throws Exception {
        byte[] der = Base64.getDecoder().decode(cleanKey(publicKey));
        PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        return Base64.getEncoder().encodeToString(cipher.doFinal(password.getBytes(StandardCharsets.UTF_8)));
    }
}
