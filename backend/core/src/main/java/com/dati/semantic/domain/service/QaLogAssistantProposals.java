package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.service.McpQaLogTriageService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ChangeFact;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ObjectType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Per-log QA triage proposal handler ({@code qa_log_triage}). Each proposal targets exactly one QA log id
 * and binds the exact QA log version (status + full-precision updated_at) and exact verified change after_ref
 * observed at draft time, so concurrent edits to either the QA log or the fixed object fail fast at confirmation.
 */
@Service
public class QaLogAssistantProposals implements AssistantProposalHandler {

    private static final String KIND = "qa_log_triage";

    private final McpQaLogDAO qaLogDAO;
    private final McpServiceDAO serviceDAO;
    private final McpQaLogTriageService triageService;
    private final PermissionService permissionService;
    private SemanticRevisionRegistry revisionRegistry;

    @Autowired(required = false)
    void setRevisionRegistry(SemanticRevisionRegistry revisionRegistry) {
        this.revisionRegistry = revisionRegistry;
    }

    public QaLogAssistantProposals(McpQaLogDAO qaLogDAO,
                                   McpServiceDAO serviceDAO,
                                   McpQaLogTriageService triageService,
                                   PermissionService permissionService) {
        this.qaLogDAO = qaLogDAO;
        this.serviceDAO = serviceDAO;
        this.triageService = triageService;
        this.permissionService = permissionService;
    }

    @Override
    public Set<String> kinds() {
        return Set.of(KIND);
    }

    /**
     * The MCP service of a stored {@code CHAT_FEEDBACK} QA log targeted by the given draft kind, or null when
     * the draft is not a {@code qa_log_triage} for internal chat feedback.
     */
    public String chatFeedbackServiceId(String kind, String targetId) {
        if (!KIND.equals(kind) || targetId == null || targetId.isBlank()) {
            return null;
        }
        return qaLogDAO.findById(targetId)
                .filter(row -> row.getSourceType() == McpQaSourceType.CHAT_FEEDBACK)
                .map(McpQaLogPO::getServiceId)
                .filter(serviceId -> serviceId != null && !serviceId.isBlank())
                .orElse(null);
    }

    @Override
    public String describe(String kind) {
        return "target_id=qa_log_id, payload={target_status:RESOLVED|IGNORED|OPEN, reason, "
                + "changes:[{object_type,object_id,after_ref?}], verified_snapshot_id, check_entry}; "
                + "one log per proposal, only draft after edits and (for snapshot assets) publish+verification. "
                + "RESOLVED requires non-blank check_entry and binds the exact verified after_ref.";
    }

    @Override
    public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
        McpQaLogPO row = qaLogDAO.findById(targetId)
                .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
        McpServicePO service = serviceDAO.findById(row.getServiceId())
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, row.getServiceId()));
        permissionService.requireMcpService(service, Permission.EDIT);

        McpQaTriageStatus targetStatus = parseTargetStatus(payload.path("target_status").asText(""));
        String triageReason = payload.path("reason").asText("").trim();
        if (targetStatus == McpQaTriageStatus.IGNORED && triageReason.isEmpty()) {
            throw invalid("reason is required when target_status is IGNORED");
        }
        String verifiedSnapshotId = blankToNull(payload.path("verified_snapshot_id").asText(""));
        String checkEntry = blankToNull(payload.path("check_entry").asText(""));
        List<Map<String, String>> changes = parseAndBindChanges(payload.path("changes"), row, targetStatus);
        if (targetStatus == McpQaTriageStatus.RESOLVED) {
            if (changes.isEmpty()) {
                throw invalid("RESOLVED requires at least one verified change in changes[]");
            }
            if (checkEntry == null) {
                throw invalid("RESOLVED requires a non-blank check_entry naming the verification tool or check");
            }
        }

        Instant expectedUpdatedAt = row.getUpdatedAt();
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("service_id", row.getServiceId());
        spec.put("expected_status", row.getTriageStatus().name());
        if (expectedUpdatedAt != null) {
            spec.put("expected_updated_at", expectedUpdatedAt.toString());
        }
        spec.put("target_status", targetStatus.name());
        if (!triageReason.isEmpty()) spec.put("reason", triageReason);
        if (!changes.isEmpty()) spec.put("changes", changes);
        if (verifiedSnapshotId != null) spec.put("verified_snapshot_id", verifiedSnapshotId);
        if (checkEntry != null) spec.put("check_entry", checkEntry);

        String targetLabel = service.getName() + " / QA " + shortId(row.getId());
        String version = rowVersion(row);
        return new Proposal(KIND, row.getId(), targetLabel, "triage_status",
                row.getTriageStatus().name(), JsonUtils.toJson(spec), reason, version);
    }

    @Override
    public Current current(Proposal proposal) {
        McpQaLogPO row = qaLogDAO.lockById(proposal.targetId())
                .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
        permissionService.requireMcpService(row.getServiceId(), Permission.EDIT);
        return new Current(rowVersion(row), row.getTriageStatus().name());
    }

    @Override
    public String apply(Proposal proposal, String secret) {
        JsonNode spec = JsonUtils.parseJson(proposal.proposedValue());
        String serviceId = blankToNull(spec.path("service_id").asText(""));
        McpQaTriageStatus expectedStatus = parseExpectedStatus(spec.path("expected_status").asText(""));
        Instant expectedUpdatedAt = parseExpectedUpdatedAt(spec.path("expected_updated_at").asText(""));
        McpQaTriageStatus targetStatus = parseTargetStatus(spec.path("target_status").asText(""));
        String reason = blankToNull(spec.path("reason").asText(""));
        String verifiedSnapshotId = blankToNull(spec.path("verified_snapshot_id").asText(""));
        String checkEntry = blankToNull(spec.path("check_entry").asText(""));
        List<McpQaLogTriageService.ChangeRef> changeRefs = parseChangeRefs(spec.path("changes"));

        if (serviceId == null) {
            McpQaLogPO row = qaLogDAO.findById(proposal.targetId())
                    .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
            serviceId = row.getServiceId();
        }

        McpQaLogTriageService.TriageItem item = new McpQaLogTriageService.TriageItem(
                proposal.targetId(),
                expectedStatus,
                expectedUpdatedAt,
                targetStatus,
                reason,
                changeRefs,
                verifiedSnapshotId,
                checkEntry);
        triageService.triageOneInCurrentTx(serviceId, item);
        return proposal.targetId();
    }

    private List<Map<String, String>> parseAndBindChanges(JsonNode node, McpQaLogPO row,
                                                          McpQaTriageStatus targetStatus) {
        List<Map<String, String>> out = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return out;
        }
        for (JsonNode entry : node) {
            String typeRaw = entry.path("object_type").asText("").trim().toUpperCase();
            String objId = entry.path("object_id").asText("").trim();
            String afterRef = blankToNull(entry.path("after_ref").asText(""));
            if (typeRaw.isEmpty() || objId.isEmpty()) {
                throw invalid("each change needs object_type and object_id");
            }
            ObjectType type;
            try {
                type = ObjectType.valueOf(typeRaw);
            } catch (IllegalArgumentException e) {
                throw invalid("unsupported object_type " + typeRaw);
            }
            if (afterRef == null && targetStatus == McpQaTriageStatus.RESOLVED) {
                if (revisionRegistry != null) {
                    ChangeFact latest = revisionRegistry.latestAfter(type, objId, row.getCreatedAt());
                    if (latest != null && !Objects.equals(latest.beforeRef(), latest.afterRef())) {
                        afterRef = latest.afterRef();
                    }
                }
                if (afterRef == null) {
                    throw invalid("no server-verified change recorded after log creation for "
                            + typeRaw + ":" + objId + "; provide after_ref after applying the fix");
                }
            }
            Map<String, String> item = new LinkedHashMap<>();
            item.put("object_type", typeRaw);
            item.put("object_id", objId);
            if (afterRef != null) {
                item.put("after_ref", afterRef);
            }
            out.add(item);
        }
        return out;
    }

    private static String rowVersion(McpQaLogPO row) {
        Instant updatedAt = row.getUpdatedAt() == null ? Instant.EPOCH : row.getUpdatedAt();
        return row.getTriageStatus().name() + "@" + updatedAt;
    }

    private static McpQaTriageStatus parseExpectedStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return McpQaTriageStatus.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Instant parseExpectedUpdatedAt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static McpQaTriageStatus parseTargetStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            throw invalid("target_status is required");
        }
        try {
            McpQaTriageStatus status = McpQaTriageStatus.valueOf(raw.trim().toUpperCase());
            if (status == McpQaTriageStatus.NONE || status == McpQaTriageStatus.WITHDRAWN) {
                throw invalid("target_status must be RESOLVED, IGNORED, or OPEN");
            }
            return status;
        } catch (IllegalArgumentException e) {
            throw invalid("unsupported target_status " + raw);
        }
    }

    private static List<McpQaLogTriageService.ChangeRef> parseChangeRefs(JsonNode node) {
        List<McpQaLogTriageService.ChangeRef> out = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return out;
        }
        for (JsonNode entry : node) {
            ObjectType type = ObjectType.valueOf(entry.path("object_type").asText("").trim().toUpperCase());
            String objId = entry.path("object_id").asText("").trim();
            String afterRef = blankToNull(entry.path("after_ref").asText(""));
            out.add(new McpQaLogTriageService.ChangeRef(type, objId, afterRef));
        }
        return out;
    }

    private static String shortId(String id) {
        return id != null && id.length() > 8 ? id.substring(0, 8) : Objects.toString(id, "");
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }
}
