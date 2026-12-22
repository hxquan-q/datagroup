package com.dati.semantic.domain.service;

import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.StringUtils;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.service.InspectMetricExecutor;
import com.dati.mcp.domain.service.McpScopeResolver;
import com.dati.mcp.domain.service.McpTableRelationSnapshotService;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.dati.mcp.server.pojo.MetricInspection;
import com.dati.semantic.repository.mapper.SemanticDocumentMapper;
import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.semantic.repository.mapper.MetricMapper;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

@Service
public class MetricService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{0,127}$");
    private static final Pattern SUBJECT_CODE_CONSTRAINT = Pattern.compile(
        "(?:[^.]+\\.)*uk_metric_subject_code(?:_index_\\d+)?", Pattern.CASE_INSENSITIVE);

    private final MetricDAO metricDAO;
    private final SubjectDAO subjectDAO;
    private final ValidationCaseDAO validationCaseDAO;
    private final PermissionService permissionService;
    private final McpScopeResolver scopeResolver;
    private final McpTableRelationSnapshotService relationSnapshots;
    private final SemanticSearchEngine search;
    private final DataSourceService dataSources;
    private final ConceptDAO concepts;
    private final OntologyGraphService ontology;
    private SemanticRevisionRegistry revisionRegistry;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRevisionRegistry(SemanticRevisionRegistry revisionRegistry) {
        this.revisionRegistry = revisionRegistry;
    }

    public MetricService(MetricDAO metricDAO, SubjectDAO subjectDAO, ValidationCaseDAO validationCaseDAO,
                         PermissionService permissionService, McpScopeResolver scopeResolver,
                         McpTableRelationSnapshotService relationSnapshots, SemanticSearchEngine search,
                         DataSourceService dataSources, ConceptDAO concepts, OntologyGraphService ontology) {
        this.metricDAO = metricDAO;
        this.subjectDAO = subjectDAO;
        this.validationCaseDAO = validationCaseDAO;
        this.permissionService = permissionService;
        this.scopeResolver = scopeResolver;
        this.relationSnapshots = relationSnapshots;
        this.search = search;
        this.dataSources = dataSources;
        this.concepts = concepts;
        this.ontology = ontology;
    }

    @Transactional
    public Metric createMetric(String subjectId, Metric metric) {
        validateNewMetric(subjectId, metric);
        metric.setSubjectId(subjectId);
        metric.setDataSourceId(requireSubject(subjectId).getDatasourceId());
        metric.setRevision(1);
        MetricPO saved;
        try {
            saved = metricDAO.saveAndFlush(MetricMapper.toPO(metric));
        } catch (DataIntegrityViolationException error) {
            if (isDuplicateSubjectCode(error)) {
                throw new DatiException(ErrorCode.SM_METRIC_CODE_EXISTS, metric.getCode());
            }
            throw error;
        }
        if (revisionRegistry != null) {
            revisionRegistry.record(SemanticRevisionRegistry.ObjectType.METRIC, saved.getId(),
                    saved.getDataSourceId(), saved.getSubjectId(), "0", String.valueOf(saved.getRevision()),
                    SemanticRevisionRegistry.IndexSyncStatus.NOT_APPLICABLE);
        }
        indexMetric(saved);
        return MetricMapper.toMetric(saved);
    }

    /**
     * Runs every check {@link #createMetric} runs without saving anything: subject EDIT permission, the code,
     * the definition and budget, the owning concept and code uniqueness. A blank concept id becomes null.
     */
    @Transactional(readOnly = true)
    public void validateNewMetric(String subjectId, Metric metric) {
        SubjectPO subject = requireSubject(subjectId);
        permissionService.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.EDIT, subject.getCreatedBy());
        validateForCreate(metric, subject.getDatasourceId());
        metric.setConceptId(validateConcept(subjectId, metric.getConceptId()));
        metricDAO.findBySubjectIdAndCode(subjectId, metric.getCode()).ifPresent(existing -> {
            throw new DatiException(ErrorCode.SM_METRIC_CODE_EXISTS, metric.getCode());
        });
    }

    @Transactional
    public Metric updateMetric(String id, Metric patch) {
        MetricPO po = metricDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, id));
        SubjectPO subject = requireSubject(po.getSubjectId());
        permissionService.requireCurrentUser(ResourceType.SUBJECT, po.getSubjectId(), Permission.EDIT, subject.getCreatedBy());

        if (patch.getName() != null) po.setName(patch.getName());
        if (patch.getDescription() != null) po.setDescription(patch.getDescription());
        if (patch.getAliases() != null) po.setAliases(patch.getAliases());
        if (patch.getOwner() != null) po.setOwner(patch.getOwner());
        if (patch.getGrain() != null) po.setGrain(patch.getGrain());
        if (patch.getTimeField() != null) po.setTimeField(patch.getTimeField());
        if (patch.getTimeZone() != null) po.setTimeZone(patch.getTimeZone());
        if (patch.getAllowedDimensions() != null) po.setAllowedDimensions(patch.getAllowedDimensions());
        if (patch.getDimensionMappings() != null) po.setDimensionMappings(patch.getDimensionMappings());
        if (patch.getMeasureExpression() != null) po.setMeasureExpression(patch.getMeasureExpression());
        if (patch.getNumeratorExpression() != null) po.setNumeratorExpression(patch.getNumeratorExpression());
        if (patch.getDenominatorExpression() != null) po.setDenominatorExpression(patch.getDenominatorExpression());
        if (patch.getFirstPassDedup() != null) {
            po.setFirstPassDedup(patch.getFirstPassDedup().isEmpty() ? null : patch.getFirstPassDedup());
        }
        if (patch.getConceptId() != null) {
            po.setConceptId(validateConcept(po.getSubjectId(), patch.getConceptId()));
        }
        if (patch.getPermissionDimension() != null) po.setPermissionDimension(patch.getPermissionDimension());
        if (patch.getFactSchema() != null) po.setFactSchema(patch.getFactSchema());
        if (patch.getFactTableName() != null) po.setFactTableName(patch.getFactTableName());
        if (patch.getSqlTemplate() != null) {
            po.setSqlTemplate(patch.getSqlTemplate().isBlank() ? null : patch.getSqlTemplate());
        }
        if (patch.getParameters() != null) po.setParameters(patch.getParameters());
        if (patch.getTimeout() != null) po.setTimeout(patch.getTimeout());
        if (patch.getMaxRows() != null) po.setMaxRows(patch.getMaxRows());
        if (patch.getUpdatedBy() != null) po.setUpdatedBy(patch.getUpdatedBy());
        validateBudget(po.getTimeout(), po.getMaxRows());
        validateDefinition(po.getSqlTemplate(), po.getMeasureExpression(), po.getNumeratorExpression(),
            po.getDenominatorExpression(), po.getFactSchema(),
            po.getFactTableName(), po.getTimeField(), po.getDimensionMappings());
        validateRatioAndPermission(po.getNumeratorExpression(), po.getDenominatorExpression(),
            po.getPermissionDimension(), po.getFactTableName(), po.getDimensionMappings());
        validateFirstPass(po.getFirstPassDedup(), po.getFactTableName(), po.getMeasureExpression(),
            po.getNumeratorExpression(), po.getDenominatorExpression(), po.getPermissionDimension(), subject.getDatasourceId());
        int previousRevision = po.getRevision() == null ? 1 : po.getRevision();
        po.setRevision(previousRevision + 1);
        MetricPO saved = metricDAO.saveAndFlush(po);
        if (revisionRegistry != null) {
            revisionRegistry.record(SemanticRevisionRegistry.ObjectType.METRIC, saved.getId(),
                    saved.getDataSourceId(), saved.getSubjectId(), String.valueOf(previousRevision),
                    String.valueOf(saved.getRevision()), SemanticRevisionRegistry.IndexSyncStatus.NOT_APPLICABLE);
        }
        indexMetric(saved);
        return MetricMapper.toMetric(saved);
    }

    @Transactional
    public void deleteMetric(String id) {
        MetricPO po = metricDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, id));
        SubjectPO subject = requireSubject(po.getSubjectId());
        permissionService.requireCurrentUser(ResourceType.SUBJECT, po.getSubjectId(), Permission.EDIT, subject.getCreatedBy());
        validationCaseDAO.deleteByMetricId(id);
        metricDAO.delete(po);
        metricDAO.flush();
        SemanticIndexUpdates.afterCommit(() -> search.deleteById("metric:" + id));
    }

    private static boolean isDuplicateSubjectCode(DataIntegrityViolationException error) {
        for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                && violation.getConstraintName() != null
                && SUBJECT_CODE_CONSTRAINT.matcher(violation.getConstraintName()).matches()) {
                return true;
            }
        }
        return false;
    }

    private void indexMetric(MetricPO metric) {
        var document = SemanticDocumentMapper.fromMetric(metric);
        SemanticIndexUpdates.afterCommit(() -> search.save(document));
    }

    private String validateConcept(String subjectId, String conceptId) {
        if (conceptId == null || conceptId.isBlank()) {
            return null;
        }
        if (!concepts.existsByIdAndSubjectId(conceptId, subjectId)) {
            throw new DatiException(ErrorCode.SM_CONCEPT_NOT_FOUND, conceptId);
        }
        return conceptId;
    }

    @Transactional(readOnly = true)
    public Metric getMetricById(String id) {
        MetricPO po = metricDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, id));
        SubjectPO subject = requireSubject(po.getSubjectId());
        permissionService.requireCurrentUser(ResourceType.SUBJECT, po.getSubjectId(), Permission.VIEW, subject.getCreatedBy());
        return MetricMapper.toMetric(po);
    }

    @Transactional(readOnly = true)
    public MetricInspection.JoinPlan getMetricJoinPlan(String id) {
        Metric metric = getMetricById(id);
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId(metric.getSubjectId());
        var scopes = scopeResolver.resolve(List.of(scope));
        var relations = relationSnapshots.buildRelationDrafts(List.of(metric.getSubjectId()), scopes);
        return InspectMetricExecutor.inspectJoins(McpServiceSnapshotMapper.toMetricDraft(metric), relations,
            ontology.buildSnapshot(List.of(metric.getSubjectId())), scopes);
    }

    @Transactional(readOnly = true)
    public Page<Metric> getMetrics(String subjectId, String keyword, Pageable pageable) {
        SubjectPO subject = requireSubject(subjectId);
        permissionService.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.VIEW, subject.getCreatedBy());
        Page<MetricPO> pos = StringUtils.isEmpty(keyword)
            ? metricDAO.findBySubjectId(subjectId, pageable)
            : metricDAO.findBySubjectIdAndKeyword(subjectId, keyword, pageable);
        return pos.map(MetricMapper::toMetric);
    }

    @Transactional(readOnly = true)
    public List<Metric> getMetricsBySubjectIds(Collection<String> subjectIds) {
        if (subjectIds == null || subjectIds.isEmpty()) {
            return List.of();
        }
        return metricDAO.findBySubjectIdIn(subjectIds).stream().map(MetricMapper::toMetric).toList();
    }

    private SubjectPO requireSubject(String subjectId) {
        return subjectDAO.findById(subjectId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
    }

    private void validateForCreate(Metric metric, String sourceId) {
        if (metric.getCode() == null || !CODE_PATTERN.matcher(metric.getCode()).matches()) {
            throw new DatiException(ErrorCode.SM_METRIC_CODE_INVALID, metric.getCode());
        }
        validateDefinition(metric.getSqlTemplate(), metric.getMeasureExpression(), metric.getNumeratorExpression(),
            metric.getDenominatorExpression(), metric.getFactSchema(),
            metric.getFactTableName(), metric.getTimeField(), metric.getDimensionMappings());
        validateRatioAndPermission(metric.getNumeratorExpression(), metric.getDenominatorExpression(),
            metric.getPermissionDimension(), metric.getFactTableName(), metric.getDimensionMappings());
        validateFirstPass(metric.getFirstPassDedup(), metric.getFactTableName(), metric.getMeasureExpression(),
            metric.getNumeratorExpression(), metric.getDenominatorExpression(), metric.getPermissionDimension(), sourceId);
        validateBudget(metric.getTimeout(), metric.getMaxRows());
    }

    private void validateFirstPass(FirstPassDedup rule, String table, String measure, String numerator,
                                   String denominator, String permissionDimension, String sourceId) {
        if (rule == null) {
            return;
        }
        boolean hasRatio = numerator != null && !numerator.isBlank() && denominator != null && !denominator.isBlank();
        if (table == null || table.isBlank() || (!hasRatio && (measure == null || measure.isBlank()))) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "first_pass_dedup requires a structured metric");
        }
        if (permissionDimension != null && !permissionDimension.isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "first_pass_dedup cannot rank across row permission boundaries");
        }
        try {
            rule.validate();
        } catch (IllegalArgumentException e) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, e.getMessage());
        }
        if (dataSources.getDataSourceInternal(sourceId).filter(source -> FirstPassDedup.supports(source.getType())).isEmpty()) {
            throw new DatiException(ErrorCode.SM_FIRST_PASS_DIALECT_UNSUPPORTED);
        }
    }

    private void validateDefinition(String sqlTemplate, String measureExpression, String factSchema,
                                    String factTableName, String timeField,
                                    List<com.dati.semantic.domain.model.MetricDimension> dimensionMappings) {
        validateDefinition(sqlTemplate, measureExpression, null, null, factSchema, factTableName, timeField, dimensionMappings);
    }

    private void validateDefinition(String sqlTemplate, String measureExpression, String numeratorExpression,
                                    String denominatorExpression, String factSchema,
                                    String factTableName, String timeField,
                                    List<com.dati.semantic.domain.model.MetricDimension> dimensionMappings) {
        boolean hasSql = sqlTemplate != null && !sqlTemplate.isBlank();
        boolean hasRatio = numeratorExpression != null && !numeratorExpression.isBlank()
            && denominatorExpression != null && !denominatorExpression.isBlank();
        boolean hasMeasure = measureExpression != null && !measureExpression.isBlank() || hasRatio;
        boolean hasStructured = hasMeasure
            || factSchema != null && !factSchema.isBlank()
            || factTableName != null && !factTableName.isBlank()
            || dimensionMappings != null && !dimensionMappings.isEmpty();
        if (!hasSql && !hasStructured) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "sqlTemplate or structured metric definition is required");
        }
        if (!hasStructured) {
            return;
        }
        if (!hasMeasure || factTableName == null || factTableName.isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                "structured metrics require a measure expression or ratio pair and factTableName");
        }
        if (measureExpression != null && (measureExpression.contains(";") || measureExpression.contains("--")
            || measureExpression.contains("/*") || measureExpression.contains("*/"))) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "measureExpression must be a single SQL expression");
        }
        validateIdentifier(factSchema, "factSchema");
        validateIdentifier(factTableName, "factTableName");
        validateIdentifier(timeField, "timeField");
        if (dimensionMappings != null) {
            for (com.dati.semantic.domain.model.MetricDimension dimension : dimensionMappings) {
                if (dimension == null || dimension.getName() == null || dimension.getName().isBlank()
                    || dimension.getTableName() == null || dimension.getTableName().isBlank()
                    || dimension.getColumn() == null || dimension.getColumn().isBlank()) {
                    throw new DatiException(ErrorCode.INVALID_PARAMETER,
                        "dimension mappings require name, tableName, and column");
                }
                validateIdentifier(dimension.getName(), "dimension name");
                validateIdentifier(dimension.getSchema(), "dimension schema");
                validateIdentifier(dimension.getTableName(), "dimension tableName");
                validateIdentifier(dimension.getColumn(), "dimension column");
            }
        }
    }

    private void validateRatioAndPermission(String numerator, String denominator, String permissionDimension,
                                            String factTableName,
                                            List<com.dati.semantic.domain.model.MetricDimension> dimensionMappings) {
        boolean hasNumerator = numerator != null && !numerator.isBlank();
        boolean hasDenominator = denominator != null && !denominator.isBlank();
        if (hasNumerator != hasDenominator) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                "ratio metrics require both numeratorExpression and denominatorExpression");
        }
        for (String expression : new String[]{numerator, denominator}) {
            if (expression == null) continue;
            if (expression.contains(";") || expression.contains("--")
                || expression.contains("/*") || expression.contains("*/")) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "ratio expressions must be single SQL expressions");
            }
        }
        if ((hasNumerator || permissionDimension != null && !permissionDimension.isBlank())
            && (factTableName == null || factTableName.isBlank())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                "ratio metrics and permission dimensions require a structured metric definition");
        }
        if (permissionDimension != null && !permissionDimension.isBlank()) {
            if (java.util.Set.of("dimensions", "_date", "_now").contains(permissionDimension)) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "permissionDimension must not use a reserved parameter name: " + permissionDimension);
            }
            boolean mapped = dimensionMappings != null && dimensionMappings.stream()
                .anyMatch(d -> d != null && permissionDimension.equals(d.getName()));
            if (!mapped) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "permissionDimension must reference one of the dimension mappings");
            }
        }
    }

    private void validateIdentifier(String value, String label) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (!value.matches("[\\p{L}_][\\p{L}\\p{N}_]*")) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, label + " must be an unquoted SQL identifier");
        }
    }

    private void validateBudget(Integer timeout, Integer maxRows) {
        if (timeout == null || timeout < 1 || timeout > 300) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "timeout must be between 1 and 300 seconds");
        }
        if (maxRows == null || maxRows < 1 || maxRows > 10000) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "maxRows must be between 1 and 10000");
        }
    }
}
