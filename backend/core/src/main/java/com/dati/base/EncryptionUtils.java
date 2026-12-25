package com.dati.base;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * AES-GCM encryption for stored secrets. Encrypted values carry an "enc:" prefix;
 * anything without the prefix is treated as legacy plaintext and passed through,
 * so rows written before encryption existed keep working.
 * The key derives from the DATI_ENCRYPTION_KEY environment variable, or from the
 * file named by DATI_ENCRYPTION_KEY_FILE when the variable is unset; the file is
 * created on first use when it does not exist.
 */
public class EncryptionUtils {

    public static final String ENCRYPTION_KEY_VARIABLE = "DATI_ENCRYPTION_KEY";
    public static final String ENCRYPTION_KEY_FILE_VARIABLE = "DATI_ENCRYPTION_KEY_FILE";
    private static final String PREFIX = "enc:v1:";
    private static final int GCM_TAG_BITS = 128;
    private static final int IV_BYTES = 12;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String WORKBOOK_SIGNING_ALGORITHM = "HmacSHA256";
    private static final String WORKBOOK_SIGNING_LABEL =
        "dati:semantic-workbook:baseline-signing:v1";
    private static volatile SecretKeySpec key;
    private static volatile SecretKeySpec workbookSigningKey;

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

    /**
     * Resolves the configured root secret now, so startup fails before any migration
     * when neither DATI_ENCRYPTION_KEY nor DATI_ENCRYPTION_KEY_FILE is available.
     */
    public static void requireRootSecret() {
        key();
    }

    static String resolveRootSecret(String configuredKey, String configuredKeyFile) {
        if (configuredKey != null && !configuredKey.isBlank()) {
            return configuredKey;
        }
        if (configuredKeyFile == null || configuredKeyFile.isBlank()) {
            throw new IllegalStateException("Missing encryption key: set " + ENCRYPTION_KEY_VARIABLE
                + " or " + ENCRYPTION_KEY_FILE_VARIABLE + ".");
        }
        return persistedLocalKey(configuredKeyFile);
    }

    private static String rootSecret() {
        return resolveRootSecret(
            System.getenv(ENCRYPTION_KEY_VARIABLE),
            System.getenv(ENCRYPTION_KEY_FILE_VARIABLE));
    }

    private static String persistedLocalKey(String configuredPath) {
        try {
            Path path = Path.of(configuredPath);
            if (Files.exists(path)) {
                String existing = Files.readString(path).trim();
                if (existing.isEmpty()) {
                    throw new IllegalStateException(ENCRYPTION_KEY_FILE_VARIABLE + " points to an empty file: " + path);
                }
                return existing;
            }
            byte[] random = new byte[32];
            RANDOM.nextBytes(random);
            String generated = Base64.getEncoder().encodeToString(random);
            if (path.toAbsolutePath().getParent() != null) {
                Files.createDirectories(path.toAbsolutePath().getParent());
            }
            Files.writeString(path, generated);
            try {
                Files.setPosixFilePermissions(path,
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // Non-posix filesystems (Windows) rely on directory permissions.
            }
            return generated;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("local key persistence failed", e);
        }
    }

    private static SecretKeySpec key() {
        if (key == null) {
            synchronized (EncryptionUtils.class) {
                if (key == null) {
                    String secret = rootSecret();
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

    /**
     * Returns the purpose-isolated signing key for semantic workbook baselines. The key is derived
     * from the existing persistent root secret with HMAC-SHA256 and a fixed versioned label.
     */
    public static SecretKey semanticWorkbookSigningKey() {
        SecretKeySpec current = workbookSigningKey;
        if (current == null) {
            synchronized (EncryptionUtils.class) {
                if (workbookSigningKey == null) {
                    workbookSigningKey = deriveSemanticWorkbookSigningKey(rootSecret());
                }
                current = workbookSigningKey;
            }
        }
        return current;
    }

    static SecretKeySpec deriveSemanticWorkbookSigningKey(String rootSecret) {
        if (rootSecret == null || rootSecret.isBlank()) {
            throw new IllegalArgumentException("root secret is required");
        }
        try {
            Mac mac = Mac.getInstance(WORKBOOK_SIGNING_ALGORITHM);
            mac.init(new SecretKeySpec(
                rootSecret.getBytes(StandardCharsets.UTF_8), WORKBOOK_SIGNING_ALGORITHM));
            byte[] derived = mac.doFinal(WORKBOOK_SIGNING_LABEL.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(derived, WORKBOOK_SIGNING_ALGORITHM);
        } catch (Exception e) {
            throw new IllegalStateException("workbook signing key derivation failed", e);
        }
    }
}
