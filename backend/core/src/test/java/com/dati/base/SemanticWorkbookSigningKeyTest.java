package com.dati.base;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Semantic workbook signing key derivation tests")
class SemanticWorkbookSigningKeyTest {

    private static final String ALGORITHM = "HmacSHA256";
    private static final String PURPOSE_LABEL = "dati:semantic-workbook:baseline-signing:v1";

    @Test
    @DisplayName("derives a deterministic purpose-isolated key with Mac and never reuses the AES key material")
    void derivesDeterministicIsolatedKey() throws Exception {
        String root = "isolated-semantic-workbook-test-root";

        SecretKey first = EncryptionUtils.deriveSemanticWorkbookSigningKey(root);
        SecretKey second = EncryptionUtils.deriveSemanticWorkbookSigningKey(root);

        assertThat(first.getAlgorithm()).isEqualTo(ALGORITHM);
        assertThat(first.getEncoded()).hasSize(32).isEqualTo(second.getEncoded());

        Mac mac = Mac.getInstance(ALGORITHM);
        mac.init(new SecretKeySpec(root.getBytes(StandardCharsets.UTF_8), ALGORITHM));
        byte[] expected = mac.doFinal(PURPOSE_LABEL.getBytes(StandardCharsets.UTF_8));
        assertThat(first.getEncoded()).isEqualTo(expected);

        byte[] aesKeyMaterial = MessageDigest.getInstance("SHA-256")
            .digest(root.getBytes(StandardCharsets.UTF_8));
        assertThat(first.getEncoded()).isNotEqualTo(aesKeyMaterial);

        SecretKey other = EncryptionUtils.deriveSemanticWorkbookSigningKey("another-isolated-test-root");
        assertThat(other.getEncoded()).isNotEqualTo(first.getEncoded());
    }

    @Test
    @DisplayName("rejects a blank root secret")
    void rejectsBlankRootSecret() {
        assertThatThrownBy(() -> EncryptionUtils.deriveSemanticWorkbookSigningKey("   "))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
