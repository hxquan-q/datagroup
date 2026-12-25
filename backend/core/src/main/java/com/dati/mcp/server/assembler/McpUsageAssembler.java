package com.dati.mcp.server.assembler;

import com.dati.mcp.repository.po.McpInvocationLogPO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.server.pojo.McpInvocationLogVO;
import com.dati.mcp.server.pojo.McpQaLogVO;
import org.springframework.stereotype.Component;

@Component
public class McpUsageAssembler {

    public McpQaLogVO toQaLogVO(McpQaLogPO po) {
        if (po == null) {
            return null;
        }
        McpQaLogVO vo = new McpQaLogVO();
        vo.setId(po.getId());
        vo.setServiceId(po.getServiceId());
        vo.setSnapshotVersion(po.getSnapshotVersion());
        vo.setClientIp(po.getClientIp());
        vo.setClientApp(po.getClientApp());
        vo.setClientVersion(po.getClientVersion());
        vo.setUserAgent(po.getUserAgent());
        vo.setQuestion(po.getQuestion());
        vo.setAnswerSummary(po.getAnswerSummary());
        vo.setOutcome(po.getOutcome());
        vo.setKnowledgeGaps(po.getKnowledgeGaps());
        vo.setTriageStatus(po.getTriageStatus());
        vo.setResolutionMode(po.getResolutionMode());
        vo.setResolvedInVersion(po.getResolvedInVersion());
        vo.setVerifiedInVersion(po.getVerifiedInVersion());
        vo.setTriageReason(po.getTriageReason());
        vo.setTriagedBy(po.getTriagedBy());
        vo.setTriagedAt(po.getTriagedAt());
        vo.setSourceType(po.getSourceType());
        vo.setSourceCategory(po.getSourceCategory());
        vo.setResolutionEvidence(po.getResolutionEvidence());
        vo.setCreatedAt(po.getCreatedAt());
        vo.setUpdatedAt(po.getUpdatedAt());
        return vo;
    }

    public McpInvocationLogVO toVO(McpInvocationLogPO po) {
        if (po == null) {
            return null;
        }
        McpInvocationLogVO vo = new McpInvocationLogVO();
        vo.setId(po.getId());
        vo.setServiceId(po.getServiceId());
        vo.setMethod(po.getMethod());
        vo.setToolName(po.getToolName());
        vo.setCallerId(po.getCallerId());
        vo.setCallerName(po.getCallerName());
        vo.setClientIp(po.getClientIp());
        vo.setClientApp(po.getClientApp());
        vo.setClientVersion(po.getClientVersion());
        vo.setSuccess(po.getSuccess());
        vo.setDurationMs(po.getDurationMs());
        vo.setErrorMessage(po.getErrorMessage());
        vo.setStatDate(po.getStatDate());
        vo.setCreatedAt(po.getCreatedAt());
        vo.setRequestParams(po.getRequestParams());
        vo.setExecutedSql(po.getExecutedSql());
        vo.setMetricCode(po.getMetricCode());
        vo.setRowCount(po.getRowCount());
        return vo;
    }
}
