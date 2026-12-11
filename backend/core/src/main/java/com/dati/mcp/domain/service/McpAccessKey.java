package com.dati.mcp.domain.service;

import com.dati.base.EncryptionUtils;
import com.dati.mcp.repository.po.McpServicePO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

/**
 * Access keys of MCP services. A key is the only credential the published endpoint accepts; it is stored
 * encrypted on the service row.
 */
public final class McpAccessKey {

    private static final String PREFIX = "mcp_";
    private static final int RANDOM_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private McpAccessKey() {
    }

    /** A new key: {@code mcp_} followed by 32 random bytes as unpadded base64url. */
    public static String generate() {
        byte[] bytes = new byte[RANDOM_BYTES];
        RANDOM.nextBytes(bytes);
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Gives the service a new encrypted key and records when and by whom it was issued. */
    public static void issue(McpServicePO service, String issuedBy) {
        service.setAccessKey(EncryptionUtils.encrypt(generate()));
        service.setAccessKeyRotatedAt(Instant.now());
        service.setAccessKeyRotatedBy(issuedBy);
    }

    /** Whether {@code presented} is the service key, compared in constant time. A service without a key accepts none. */
    public static boolean matches(McpServicePO service, String presented) {
        if (service.getAccessKey() == null || presented == null) {
            return false;
        }
        byte[] expected = EncryptionUtils.decrypt(service.getAccessKey()).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, presented.getBytes(StandardCharsets.UTF_8));
    }
}
