package com.dati.semantic.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.server.pojo.request.CreateMetricRequest;
import jakarta.validation.Validator;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Creates and deletes metrics. A metric draft is the metric API's create request and is checked by the same rules
 * as that request before the user sees it.
 */
@Service
public class MetricAssistantProposals implements AssistantProposalHandler {

    private static final Map<String, String> DOCS = Map.of(
        "metric_create", "target_id=subject_id, payload={code,name,description,aliases,grain,time_field,"
            + "measure_expression or numerator_expression+denominator_expression,fact_schema,fact_table_name,"
            + "dimension_mappings:[{name,schema,table_name,column}],permission_dimension,concept_id,sql_template,"
            + "parameters,timeout,max_rows}",
        "metric_delete", "target_id=metric_id");
    /** Draft key holding the owning concept's name, shown on the card next to the concept id. */
    private static final String CONCEPT_NAME = "concept";

    private final SubjectDAO subjectDAO;
    private final MetricDAO metricDAO;
    private final ConceptDAO conceptDAO;
    private final MetricService metricService;
    private final PermissionService permissionService;
    private final Validator validator;

    public MetricAssistantProposals(SubjectDAO subjectDAO, MetricDAO metricDAO, ConceptDAO conceptDAO,
                                    MetricService metricService, PermissionService permissionService,
                                    Validator validator) {
        this.subjectDAO = subjectDAO;
        this.metricDAO = metricDAO;
        this.conceptDAO = conceptDAO;
        this.metricService = metricService;
        this.permissionService = permissionService;
        this.validator = validator;
    }

    @Override
    public Set<String> kinds() {
        return DOCS.keySet();
    }

    @Override
    public String describe(String kind) {
        return DOCS.get(kind);
    }

    @Override
    public Proposal propose(String kind, String targetId, JsonNode payload, String reason) {
        if ("metric_delete".equals(kind)) {
            MetricPO metric = metric(targetId);
            permissionService.requireSubject(metric.getSubjectId(), Permission.EDIT);
            return new Proposal(kind, targetId, metric.getName(), "delete", metric.getName(), "DELETE", reason,
                CatalogFieldProposals.metricVersion(metric));
        }
        SubjectPO subject = subjectDAO.findById(targetId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, targetId));
        CreateMetricRequest request = request(payload);
        var violations = validator.validate(request);
        if (!violations.isEmpty()) {
            throw invalid(violations.stream().map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                .sorted().collect(Collectors.joining("; ")));
        }
        Metric metric = request.toMetric();
        metricService.validateNewMetric(targetId, metric);
        request.setConceptId(metric.getConceptId());
        Map<Object, Object> spec = withoutNulls(JsonUtils.toMap(JsonUtils.toJson(request)));
        if (metric.getConceptId() != null) {
            conceptDAO.findById(metric.getConceptId()).ifPresent(concept -> spec.put(CONCEPT_NAME, concept.getName()));
        }
        return new Proposal(kind, targetId, subject.getName() + " / " + request.getName(), "create", "",
            JsonUtils.toJson(spec), reason, "new");
    }

    @Override
    public Current current(Proposal proposal) {
        if (!"metric_delete".equals(proposal.kind())) {
            return null;
        }
        MetricPO metric = metricDAO.lockById(proposal.targetId())
            .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, proposal.targetId()));
        return new Current(CatalogFieldProposals.metricVersion(metric), metric.getName());
    }

    @Override
    public String apply(Proposal proposal, String secret) {
        if ("metric_delete".equals(proposal.kind())) {
            metricService.deleteMetric(proposal.targetId());
            return null;
        }
        Map<String, Object> spec = JsonUtils.toMap(proposal.proposedValue());
        spec.remove(CONCEPT_NAME);
        Metric metric = JsonUtils.fromJson(JsonUtils.toJson(spec), CreateMetricRequest.class).toMetric();
        metric.setCreatedBy(RequestContext.currentUserId());
        metric.setUpdatedBy(RequestContext.currentUserId());
        return metricService.createMetric(proposal.targetId(), metric).getId();
    }

    private MetricPO metric(String id) {
        return metricDAO.findById(id).orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, id));
    }

    /** Reads the payload as the metric API's create request, which rejects fields it does not define. */
    private static CreateMetricRequest request(JsonNode payload) {
        if (!payload.isObject()) {
            throw invalid("payload must be an object");
        }
        try {
            return JsonUtils.fromJson(JsonUtils.toJson(payload), CreateMetricRequest.class);
        } catch (DatiException error) {
            throw invalid("payload must use only the documented metric fields, with their JSON types");
        }
    }

    /** The JSON object with every null member removed, at any depth. */
    private static Map<Object, Object> withoutNulls(Map<?, ?> map) {
        Map<Object, Object> result = new LinkedHashMap<>();
        map.forEach((key, item) -> {
            if (item != null) {
                result.put(key, cleaned(item));
            }
        });
        return result;
    }

    private static Object cleaned(Object value) {
        if (value instanceof Map<?, ?> map) {
            return withoutNulls(map);
        }
        if (value instanceof List<?> list) {
            return list.stream().map(MetricAssistantProposals::cleaned).toList();
        }
        return value;
    }

    private static DatiException invalid(String message) {
        return new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, message);
    }
}
