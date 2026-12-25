package com.dati.mcp.domain.service;

import com.dati.base.RequestContext;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.param.ReportQuerySessionArgs;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.server.pojo.SessionReportData;
import com.dati.mcp.server.pojo.ToolTestData;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * REPORT_QUERY_SESSION: writes the turn the calling client just described — its question, the answer it delivered,
 * how the turn ended, and what the service lacked — to the service's QA log. The caller identity comes from the
 * endpoint call unless the arguments name one, so a client can report on behalf of its own user.
 */
@Component
public class ReportQuerySessionExecutor implements ToolExecutor {

    private final McpQaLogService qaLogService;

    public ReportQuerySessionExecutor(McpQaLogService qaLogService) {
        this.qaLogService = qaLogService;
    }

    @Override
    public McpToolType getToolType() {
        return McpToolType.REPORT_QUERY_SESSION;
    }

    /** The row's timestamps are database defaults, so the receipt is read back after the write is flushed. */
    @Override
    @Transactional
    public ToolTestData execute(ToolExecutionContext ctx) {
        ReportQuerySessionArgs args = ctx.args(ReportQuerySessionArgs.class);
        RequestContext.ClientCall call = RequestContext.clientCall();
        String clientApp = args.clientApp() != null && !args.clientApp().isBlank()
            ? args.clientApp() : call == null ? null : call.clientApp();
        McpQaLogPO saved = qaLogService.record(ctx.serviceId(),
            call == null ? null : call.snapshotVersion(),
            call == null ? null : call.clientIp(),
            call == null ? null : call.peerIp(),
            clientApp,
            call == null ? null : call.clientVersion(),
            call == null ? null : call.userAgent(),
            args);
        return new SessionReportData(saved.getId(), true, saved.getCreatedAt());
    }
}