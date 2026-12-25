package com.dati.base;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("EncryptionUtils key source tests")
class EncryptionUtilsTest {

    @Test
    @DisplayName("rejects when neither the environment key nor the key file is configured")
    void rejectsMissingKeySources() {
        assertThatThrownBy(() -> EncryptionUtils.resolveRootSecret(null, null))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("DATI_ENCRYPTION_KEY")
            .hasMessageContaining("DATI_ENCRYPTION_KEY_FILE");
        assertThatThrownBy(() -> EncryptionUtils.resolveRootSecret("  ", ""))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("DATI_ENCRYPTION_KEY");
    }

    @Test
    @DisplayName("prefers DATI_ENCRYPTION_KEY over the key file")
    void prefersEnvironmentKey(@TempDir Path directory) throws Exception {
        Path keyFile = directory.resolve(".encryption-key");
        Files.writeString(keyFile, "file-root-secret");

        assertThat(EncryptionUtils.resolveRootSecret("environment-root-secret", keyFile.toString()))
            .isEqualTo("environment-root-secret");
        assertThat(EncryptionUtils.resolveRootSecret(null, keyFile.toString()))
            .isEqualTo("file-root-secret");
    }

    @Test
    @DisplayName("generates a key file when it does not exist and reuses it afterwards")
    void generatesAndReusesKeyFile(@TempDir Path directory) throws Exception {
        Path keyFile = directory.resolve("nested/.encryption-key");

        String generated = EncryptionUtils.resolveRootSecret(null, keyFile.toString());

        assertThat(generated).isNotBlank();
        assertThat(Files.readString(keyFile).trim()).isEqualTo(generated);
        assertThat(EncryptionUtils.resolveRootSecret(null, keyFile.toString())).isEqualTo(generated);
    }

    @Test
    @DisplayName("rejects a blank key file")
    void rejectsBlankKeyFile(@TempDir Path directory) throws Exception {
        Path keyFile = directory.resolve(".encryption-key");
        Files.writeString(keyFile, "  \n");

        assertThatThrownBy(() -> EncryptionUtils.resolveRootSecret(null, keyFile.toString()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("DATI_ENCRYPTION_KEY_FILE");
    }

    @Test
    @DisplayName("encrypts with the configured root secret and derives the workbook key from the same secret")
    void usesConfiguredRootSecretForBothKeys() throws Exception {
        String rootSecret = System.getenv("DATI_ENCRYPTION_KEY");
        assertThat(rootSecret).as("DATI_ENCRYPTION_KEY is supplied by the Maven test configuration").isNotBlank();

        String encrypted = EncryptionUtils.encrypt("source-password");

        assertThat(encrypted).startsWith("enc:v1:");
        assertThat(EncryptionUtils.decrypt(encrypted)).isEqualTo("source-password");
        assertThat(EncryptionUtils.decrypt(encryptWithRootSecret(rootSecret, "legacy-password")))
            .isEqualTo("legacy-password");
        assertThat(EncryptionUtils.semanticWorkbookSigningKey().getEncoded())
            .isEqualTo(EncryptionUtils.deriveSemanticWorkbookSigningKey(rootSecret).getEncoded());
    }

    private static String encryptWithRootSecret(String rootSecret, String rawText) throws Exception {
        byte[] key = MessageDigest.getInstance("SHA-256").digest(rootSecret.getBytes(StandardCharsets.UTF_8));
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] ciphertext = cipher.doFinal(rawText.getBytes(StandardCharsets.UTF_8));
        return "enc:v1:" + Base64.getEncoder().encodeToString(
            ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array());
    }
}
