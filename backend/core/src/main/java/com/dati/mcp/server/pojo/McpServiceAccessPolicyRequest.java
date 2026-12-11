package com.dati.mcp.server.pojo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/** Replaces the caller restrictions of an MCP service. */
@Data
public class McpServiceAccessPolicyRequest {

    /** Allowed client addresses (IP literals or CIDR blocks); an empty list allows any address. */
    @NotNull
    private List<String> ipAllowlist;

    /** Upper bound in seconds for one tool call (1–600); null leaves only the per-tool limits. */
    private Integer callTimeoutSeconds;
}
