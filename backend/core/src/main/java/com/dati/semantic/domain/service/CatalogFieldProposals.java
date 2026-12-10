package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.TermPO;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Edits one field of an existing metric or business term. */
@Service
public class CatalogFieldProposals implements AssistantProposalHandler {

    private static final List<String> METRIC_FIELDS = List.of(
        "description", "aliases", "grain", "time_field", "numerator_expression", "denominator_expression", "first_pass_dedup");
    private static final List<String> TERM_FIELDS = List.of("description", "aliases");

    private final MetricDAO metricDAO;
    private final TermDAO termDAO;
    private final MetricService metricService;
    private final TermService termService;
    private final PermissionService permissionService;

    public CatalogFieldProposals(MetricDAO metricDAO, TermDAO termDAO, MetricService metricService,
                                 TermService termService, PermissionService permissionService) {
        this.metricDAO = metricDAO;
        this.termDAO = termDAO;
        this.metricService = metricService;
        this.termService = termService;
        this.permissionService = permissionService;
    }

    @Override
    public Set<String> kinds() {
        return Set.of("metric", "term");
    }

    @Override
    public String describe(String kind) {
        return "metric".equals(kind)
            ? "target_id=metric_id, payload={field,value}; field is description, aliases (comma-separated), grain, "
                + "time_field, numerator_expression, denominator_expression or first_pass_dedup (JSON object with "
                + "partition_columns, order_columns and optional eligibility; {} clears it); one field per proposal"
            : "target_id=term_id, payload={field,value}; field is description or aliases (comma-separated)";
    }

    @Override
    public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
        String field = payload.path("field").asText("");
        JsonNode valueNode = payload.path("value");
        String value = valueNode.isObject() ? JsonUtils.toJson(valueNode) : valueNode.asText("");
        if ("metric".equals(kind) && "first_pass_dedup".equals(field)
                && (valueNode.isNull() || "null".equals(value.trim()))) {
            value = "{}";
        }
        if (value.isBlank()) {
            throw invalid("value must not be blank");
        }
        if ("metric".equals(kind)) {
            if (!METRIC_FIELDS.contains(field)) {
                throw invalid("unsupported metric field " + field);
            }
            MetricPO po = metricDAO.findById(targetId)
                .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, targetId));
            permissionService.requireSubject(po.getSubjectId(), Permission.EDIT);
            return new Proposal(kind, targetId, po.getName(), field, metricField(po, field), value, reason, metricVersion(po));
        }
        if (!TERM_FIELDS.contains(field)) {
            throw invalid("unsupported term field " + field);
        }
        TermPO po = termDAO.findById(targetId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_TERM_NOT_FOUND, targetId));
        permissionService.requireSubject(po.getSubjectId(), Permission.EDIT);
        return new Proposal(kind, targetId, po.getName(), field, termField(po, field), value, reason,
            Objects.toString(po.getUpdatedAt()));
    }

    @Override
    public Current current(Proposal proposal) {
        if ("metric".equals(proposal.kind())) {
            MetricPO po = metricDAO.lockById(proposal.targetId())
                .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, proposal.targetId()));
            permissionService.requireSubject(po.getSubjectId(), Permission.EDIT);
            return new Current(metricVersion(po), metricField(po, proposal.field()));
        }
        TermPO po = termDAO.lockById(proposal.targetId())
            .orElseThrow(() -> new DatiException(ErrorCode.SM_TERM_NOT_FOUND, proposal.targetId()));
        permissionService.requireSubject(po.getSubjectId(), Permission.EDIT);
        return new Current(Objects.toString(po.getUpdatedAt()), termField(po, proposal.field()));
    }

    /**
     * Writes nothing when the draft proposes the value it was drafted against: the registry has already
     * checked that this is still the stored value.
     */
    @Override
    public String apply(Proposal proposal, String secret) {
        String value = proposal.proposedValue();
        if (value.equals(proposal.currentValue())) {
            return null;
        }
        if ("metric".equals(proposal.kind())) {
            Metric patch = new Metric();
            // Patch semantics: null keeps the stored value. The model initializes collections as empty
            // lists, so anything not explicitly patched is nulled out to keep the stored collections.
            patch.setAliases(null);
            patch.setAllowedDimensions(null);
            patch.setDimensionMappings(null);
            patch.setParameters(null);
            patch.setTimeout(null);
            patch.setMaxRows(null);
            switch (proposal.field()) {
                case "description" -> patch.setDescription(value);
                case "aliases" -> patch.setAliases(splitAliases(value));
                case "grain" -> patch.setGrain(value);
                case "time_field" -> patch.setTimeField(value);
                case "numerator_expression" -> patch.setNumeratorExpression(value);
                case "denominator_expression" -> patch.setDenominatorExpression(value);
                case "first_pass_dedup" -> patch.setFirstPassDedup(JsonUtils.fromJson(value, FirstPassDedup.class));
                default -> throw invalid("unsupported metric field " + proposal.field());
            }
            metricService.updateMetric(proposal.targetId(), patch);
            return null;
        }
        Term patch = new Term();
        patch.setAliases(null);
        patch.setRelations(null);
        switch (proposal.field()) {
            case "description" -> patch.setDescription(value);
            case "aliases" -> patch.setAliases(splitAliases(value));
            default -> throw invalid("unsupported term field " + proposal.field());
        }
        termService.updateTerm(proposal.targetId(), patch);
        return null;
    }

    private static String metricVersion(MetricPO po) {
        return po.getRevision() + "@" + po.getUpdatedAt();
    }

    private static String metricField(MetricPO po, String field) {
        return switch (field) {
            case "description" -> nullSafe(po.getDescription());
            case "aliases" -> po.getAliases() == null ? "" : String.join(",", po.getAliases());
            case "grain" -> nullSafe(po.getGrain());
            case "time_field" -> nullSafe(po.getTimeField());
            case "numerator_expression" -> nullSafe(po.getNumeratorExpression());
            case "denominator_expression" -> nullSafe(po.getDenominatorExpression());
            case "first_pass_dedup" -> po.getFirstPassDedup() == null ? "{}" : JsonUtils.toJson(po.getFirstPassDedup());
            default -> "";
        };
    }

    private static String termField(TermPO po, String field) {
        return "description".equals(field) ? nullSafe(po.getDescription())
            : po.getAliases() == null ? "" : String.join(",", po.getAliases());
    }

    static List<String> splitAliases(String value) {
        List<String> result = new ArrayList<>();
        for (String part : value.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty() && !result.contains(trimmed)) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }
}
