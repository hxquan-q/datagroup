package com.dati.mcp.domain.model;

import java.time.Instant;
import java.util.List;

/**
 * How external callers reach a published MCP service: its access key, the caller restrictions, and the most
 * recent external call.
 *
 * @param accessKey          the plaintext key callers present as a Bearer token
 * @param ipAllowlist        allowed client addresses (IP literals or CIDR blocks); empty allows any address
 * @param callTimeoutSeconds upper bound for one tool call; null leaves only the per-tool limits
 */
public record McpServiceAccess(String accessKey, Instant accessKeyRotatedAt, String accessKeyRotatedBy,
                               List<String> ipAllowlist, Integer callTimeoutSeconds,
                               Instant lastInvokedAt, String lastInvokedIp) {
}
