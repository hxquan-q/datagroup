package com.dati.base;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-GCM encryption for stored secrets. Encrypted values carry an "enc:" prefix;
 * anything without the prefix is treated as legacy plaintext and passed through,
 * so rows written before encryption existed keep working.
 * The key derives from the DATI_ENCRYPTION_KEY environment variable, falling back
 * to JWT_SECRET so deployments need no extra configuration.
 */
public class EncryptionUtils {

    private static final String PREFIX = "enc:";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_BYTES = 12;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static volatile SecretKeySpec key;

    private EncryptionUtils() {
    }

    public static String encrypt(String rawText) {
        if (rawText == null || rawText.isEmpty() || rawText.startsWith(PREFIX)) {
            return rawText;
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(rawText.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (Exception e) {
            throw new IllegalStateException("encryption failed", e);
        }
    }

    public static String decrypt(String encryptedText) {
        if (encryptedText == null || !encryptedText.startsWith(PREFIX)) {
            return encryptedText;
        }
        try {
            byte[] combined = Base64.getDecoder().decode(encryptedText.substring(PREFIX.length()));
            byte[] iv = new byte[IV_BYTES];
            byte[] encrypted = new byte[combined.length - IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, IV_BYTES);
            System.arraycopy(combined, IV_BYTES, encrypted, 0, encrypted.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("decryption failed", e);
        }
    }

    private static SecretKeySpec key() {
        if (key == null) {
            synchronized (EncryptionUtils.class) {
                if (key == null) {
                    String secret = System.getenv("DATI_ENCRYPTION_KEY");
                    if (secret == null || secret.isBlank()) {
                        secret = System.getenv().getOrDefault("JWT_SECRET", "xiaoai-dev-only-insecure-key");
                    }
                    try {
                        byte[] hash = MessageDigest.getInstance("SHA-256")
                            .digest(secret.getBytes(StandardCharsets.UTF_8));
                        key = new SecretKeySpec(hash, "AES");
                    } catch (Exception e) {
                        throw new IllegalStateException("key derivation failed", e);
                    }
                }
            }
        }
        return key;
    }
}
