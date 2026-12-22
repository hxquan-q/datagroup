package com.dati.mcp.server.controller;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.service.McpQaLogService;
import com.dati.mcp.domain.service.McpQaLogTriageService;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.server.assembler.McpUsageAssembler;
import com.dati.mcp.server.pojo.McpQaLogTriagePayload;
import com.dati.mcp.server.pojo.McpQaLogVO;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/** Recorded questions, feedback, and triage operations for a published MCP service. */
@RestController
@RequestMapping("/v1/mcp-services/{id}/qa-logs")
public class McpQaLogController {

    private final McpQaLogService qaLogService;
    private final McpQaLogTriageService triageService;
    private final McpUsageAssembler usageAssembler;

    public McpQaLogController(McpQaLogService qaLogService,
                              McpQaLogTriageService triageService,
                              McpUsageAssembler usageAssembler) {
        this.qaLogService = qaLogService;
        this.triageService = triageService;
        this.usageAssembler = usageAssembler;
    }

    @GetMapping
    public PageResponse<McpQaLogVO> listQaLogs(@PathVariable String id,
                                               @RequestParam(required = false) String keyword,
                                               @RequestParam(name = "client_app", required = false) String clientApp,
                                               @RequestParam(required = false) String outcome,
                                               @RequestParam(name = "has_gaps", required = false) Boolean hasGaps,
                                               @RequestParam(name = "triage_status", required = false) McpQaTriageStatus triageStatus,
                                               @RequestParam(required = false)
                                               @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
                                               @RequestParam(required = false)
                                               @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
                                               @Valid PageReq page) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "from must be earlier than to");
        }
        Pageable pageable = page.toPageRequest().withSort(Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<McpQaLogPO> result = qaLogService.list(id, keyword, clientApp, outcome, hasGaps, triageStatus, from, to, pageable);
        return PageResponse.of(result.map(usageAssembler::toQaLogVO));
    }

    @PatchMapping("/triage")
    public McpQaLogTriagePayload.Response triageQaLogs(@PathVariable String id,
                                                       @Valid @RequestBody McpQaLogTriagePayload.Request request) {
        McpQaLogTriageService.BatchResult result = triageService.triageBatch(id, request.items());
        return new McpQaLogTriagePayload.Response(
                result.updated().stream().map(usageAssembler::toQaLogVO).toList(),
                result.failed());
    }
}
