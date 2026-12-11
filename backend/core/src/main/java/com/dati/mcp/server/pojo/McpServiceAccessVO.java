package com.dati.mcp.server.pojo;

import com.dati.auth.server.pojo.UserBriefVO;
import lombok.Data;

import java.time.Instant;
import java.util.List;

/** Access key and caller restrictions of an MCP service, shown to its editors. */
@Data
public class McpServiceAccessVO {

    private String accessKey;

    private Instant accessKeyRotatedAt;

    private UserBriefVO accessKeyRotatedBy;

    private List<String> ipAllowlist;

    private Integer callTimeoutSeconds;

    /** When the newest recorded external tool call happened; null before the first one. */
    private Instant lastInvokedAt;

    private String lastInvokedIp;
}
