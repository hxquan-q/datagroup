package com.dati.mcp.server.pojo;

import com.dati.mcp.domain.service.McpQaLogTriageService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/** Request and response payloads for batch/single QA log triage. */
public final class McpQaLogTriagePayload {
    private McpQaLogTriagePayload() {}

    public record Request(@NotEmpty @Valid List<McpQaLogTriageService.TriageItem> items) {}

    public record Response(List<McpQaLogVO> updated, List<McpQaLogTriageService.FailedItem> failed) {}
}
