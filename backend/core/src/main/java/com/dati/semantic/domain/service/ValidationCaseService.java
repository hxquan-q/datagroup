package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.RequestContext;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.base.exception.ErrorCode;
import com.dati.base.exception.ErrorMessages;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.auth.authentication.User;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolParameter;
import com.dati.mcp.domain.service.McpTableRelationSnapshotService;
import com.dati.mcp.domain.service.QueryMetricExecutor;
import com.dati.mcp.domain.service.ToolExecutionContext;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.ValidationCase;
import com.dati.semantic.domain.model.ValidationPublishEvidence;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.dati.semantic.repository.mapper.MetricMapper;
import com.dati.semantic.repository.mapper.ValidationCaseMapper;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.ValidationCasePO;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class ValidationCaseService {
    private static final String METRIC_VALUE = "METRIC_VALUE";
    static final String METRIC_RECONCILIATION = "METRIC_RECONCILIATION";
    private final ValidationCaseDAO validationCaseDAO;
    private final SubjectDAO subjectDAO;
    private final MetricDAO metricDAO;
    private final SubjectTableDAO subjectTableDAO;
    private final TableInfoDAO tableInfoDAO;
    private final DataSourceDAO dataSourceDAO;
    private final QueryMetricExecutor queryMetricExecutor;
    private final McpTableRelationSnapshotService relationSnapshotService;
    private final PermissionService permissionService;
    private final OntologyGraphService ontology;

    public ValidationCaseService(ValidationCaseDAO validationCaseDAO, SubjectDAO subjectDAO,
                                 MetricDAO metricDAO, SubjectTableDAO subjectTableDAO,
                                 TableInfoDAO tableInfoDAO, DataSourceDAO dataSourceDAO,
                                 QueryMetricExecutor queryMetricExecutor,
                                 McpTableRelationSnapshotService relationSnapshotService,
                                 PermissionService permissionService, OntologyGraphService ontology) {
        this.validationCaseDAO = validationCaseDAO;
        this.subjectDAO = subjectDAO;
        this.metricDAO = metricDAO;
        this.subjectTableDAO = subjectTableDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.dataSourceDAO = dataSourceDAO;
        this.queryMetricExecutor = queryMetricExecutor;
        this.relationSnapshotService = relationSnapshotService;
        this.permissionService = permissionService;
        this.ontology = ontology;
    }

    @Transactional
    public ValidationCase createCase(String subjectId, ValidationCase item) {
        SubjectPO subject = requireSubject(subjectId);
        permissionService.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.EDIT, subject.getCreatedBy());
        validate(item);
        MetricPO metric = requireMetricInSubject(subjectId, item.getMetricId());
        if (usesTolerance(item.getAssertionType())) {
            permissionService.requireDataSource(metric.getDataSourceId(), Permission.VIEW);
        }
        if (METRIC_RECONCILIATION.equals(item.getAssertionType())) {
            requireBaseline(subjectId, metric.getId(), item.getBaselineMetricId());
        } else {
            item.setBaselineMetricId(null);
        }
        item.setSubjectId(subjectId);
        if (item.getEnabled() == null) item.setEnabled(true);
        if (item.getAssertionType() == null || item.getAssertionType().isBlank()) item.setAssertionType("EXECUTION_SUCCESS");
        if (!usesExpectedValue(item.getAssertionType())) item.setExpectedValue(null);
        if (!usesTolerance(item.getAssertionType())) {
            item.setAbsoluteTolerance(null);
            item.setRelativeTolerance(null);
        }
        return ValidationCaseMapper.toModel(validationCaseDAO.save(ValidationCaseMapper.toPO(item)));
    }

    @Transactional
    public ValidationCase updateCase(String id, ValidationCase patch) {
        ValidationCasePO po = requireCase(id);
        SubjectPO subject = requireSubject(po.getSubjectId());
        permissionService.requireCurrentUser(ResourceType.SUBJECT, po.getSubjectId(), Permission.EDIT, subject.getCreatedBy());
        boolean executableInputChanged = false;
        String assertionBefore = po.getAssertionType() == null ? "EXECUTION_SUCCESS" : po.getAssertionType();
        String assertionAfter = patch.getAssertionType() != null ? patch.getAssertionType() : assertionBefore;
        if (usesTolerance(assertionBefore) || usesTolerance(assertionAfter)) {
            MetricPO metric = requireMetricInSubject(po.getSubjectId(), po.getMetricId());
            permissionService.requireDataSource(metric.getDataSourceId(), Permission.VIEW);
        }
        String baselineId = METRIC_RECONCILIATION.equals(assertionAfter)
            ? (patch.getBaselineMetricId() != null ? patch.getBaselineMetricId() : po.getBaselineMetricId()) : null;
        if (METRIC_RECONCILIATION.equals(assertionAfter)) {
            requireBaseline(po.getSubjectId(), po.getMetricId(), baselineId);
        }
        if (!Objects.equals(baselineId, po.getBaselineMetricId())) {
            executableInputChanged = true;
        }
        po.setBaselineMetricId(baselineId);
        if (patch.getName() != null) po.setName(patch.getName());
        if (patch.getDescription() != null) po.setDescription(patch.getDescription());
        if (patch.getArguments() != null && !Objects.equals(po.getArguments(), patch.getArguments())) executableInputChanged = true;
        if (patch.getDimensions() != null && !Objects.equals(po.getDimensions(), patch.getDimensions())) executableInputChanged = true;
        if (patch.getAssertionType() != null && !Objects.equals(po.getAssertionType(), patch.getAssertionType())) executableInputChanged = true;
        boolean metricValueIsExecutable = usesTolerance(assertionAfter);
        boolean expectedValueIsExecutable = usesExpectedValue(assertionAfter);
        if (expectedValueIsExecutable && patch.getExpectedValue() != null
            && !Objects.equals(po.getExpectedValue(), patch.getExpectedValue())) executableInputChanged = true;
        if (metricValueIsExecutable && ((patch.getAbsoluteTolerance() != null
            && !Objects.equals(po.getAbsoluteTolerance(), patch.getAbsoluteTolerance()))
            || (patch.getRelativeTolerance() != null
            && !Objects.equals(po.getRelativeTolerance(), patch.getRelativeTolerance())))) executableInputChanged = true;
        if (patch.getQuestion() != null) po.setQuestion(patch.getQuestion());
        if (patch.getArguments() != null) po.setArguments(patch.getArguments());
        if (patch.getDimensions() != null) po.setDimensions(patch.getDimensions());
        if (patch.getAssertionType() != null) po.setAssertionType(patch.getAssertionType());
        if (!expectedValueIsExecutable || !Objects.equals(assertionBefore, assertionAfter)) po.setExpectedValue(null);
        if (expectedValueIsExecutable && patch.getExpectedValue() != null) po.setExpectedValue(patch.getExpectedValue());
        if (!metricValueIsExecutable) {
            po.setAbsoluteTolerance(null);
            po.setRelativeTolerance(null);
        } else {
            if (patch.getAbsoluteTolerance() != null) po.setAbsoluteTolerance(patch.getAbsoluteTolerance());
            if (patch.getRelativeTolerance() != null) po.setRelativeTolerance(patch.getRelativeTolerance());
        }
        if (patch.getOwner() != null) po.setOwner(patch.getOwner());
        if (patch.getEnabled() != null) po.setEnabled(patch.getEnabled());
        if (patch.getUpdatedBy() != null) po.setUpdatedBy(patch.getUpdatedBy());
        validateMetricValue(po.getAssertionType(), po.getExpectedValue(), po.getAbsoluteTolerance(), po.getRelativeTolerance());
        if (executableInputChanged) clearLastResult(po);
        return ValidationCaseMapper.toModel(validationCaseDAO.save(po));
    }

    @Transactional
    public BatchRunSummary runCasesBySubject(String subjectId) {
        SubjectPO subject = requireSubject(subjectId);
        permissionService.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.EDIT, subject.getCreatedBy());
        List<ValidationCasePO> cases = validationCaseDAO.findBySubjectId(subjectId).stream()
            .filter(po -> Boolean.TRUE.equals(po.getEnabled()))
            .toList();
        long start = System.currentTimeMillis();
        int pass = 0;
        int fail = 0;
        int error = 0;
        List<BatchRunFailure> failures = new java.util.ArrayList<>();
        for (ValidationCasePO po : cases) {
            long caseStarted = System.currentTimeMillis();
            ValidationCase result;
            try {
                result = runCase(po.getId());
            } catch (Exception e) {
                error++;
                failures.add(new BatchRunFailure(po.getId(), po.getName(), "ERROR", e.getMessage(),
                    System.currentTimeMillis() - caseStarted));
                continue;
            }
            String status = result.getLastStatus() == null ? "ERROR" : result.getLastStatus();
            if ("PASS".equals(status)) {
                pass++;
            } else if ("FAIL".equals(status)) {
                fail++;
                failures.add(new BatchRunFailure(po.getId(), po.getName(), status, result.getLastMessage(),
                    System.currentTimeMillis() - caseStarted));
            } else {
                error++;
                failures.add(new BatchRunFailure(po.getId(), po.getName(), status, result.getLastMessage(),
                    System.currentTimeMillis() - caseStarted));
            }
        }
        return new BatchRunSummary(cases.size(), pass, fail, error,
            System.currentTimeMillis() - start, failures);
    }

    public record BatchRunSummary(int total, int pass, int fail, int error, long totalDurationMs,
                                  List<BatchRunFailure> failures) {
    }

    public record BatchRunFailure(String caseId, String caseName, String status, String message, long durationMs) {
    }

    public void deleteCase(String id) {
        ValidationCasePO po = requireCase(id);
        SubjectPO subject = requireSubject(po.getSubjectId());
        permissionService.requireCurrentUser(ResourceType.SUBJECT, po.getSubjectId(), Permission.EDIT, subject.getCreatedBy());
        validationCaseDAO.delete(po);
    }

    @Transactional(readOnly = true)
    public ValidationCase getCase(String id) {
        ValidationCasePO po = requireCase(id);
        SubjectPO subject = requireSubject(po.getSubjectId());
        permissionService.requireCurrentUser(ResourceType.SUBJECT, po.getSubjectId(), Permission.VIEW, subject.getCreatedBy());
        var item = prepareForView(ValidationCaseMapper.toModel(po), subject);
        markStale(List.of(item));
        return item;
    }

    @Transactional(readOnly = true)
    public Page<ValidationCase> getCases(String subjectId, Pageable pageable) {
        SubjectPO subject = requireSubject(subjectId);
        permissionService.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.VIEW, subject.getCreatedBy());
        var page = validationCaseDAO.findBySubjectId(subjectId, pageable)
            .map(ValidationCaseMapper::toModel)
            .map(item -> prepareForView(item, subject));
        markStale(page.getContent());
        return page;
    }


    @Transactional
    public ValidationCase runCase(String id) {
        ValidationCasePO po = requireCase(id);
        SubjectPO subject = requireSubject(po.getSubjectId());
        permissionService.requireCurrentUser(ResourceType.SUBJECT, po.getSubjectId(), Permission.EDIT, subject.getCreatedBy());
        if (!Boolean.TRUE.equals(po.getEnabled())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "validation case is disabled");
        }
        MetricPO metric = metricDAO.findById(po.getMetricId())
            .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, po.getMetricId()));
        if (!po.getSubjectId().equals(metric.getSubjectId())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "metric does not belong to validation case subject");
        }
        boolean dataSourceMissing = !dataSourceDAO.existsById(metric.getDataSourceId());
        if (!dataSourceMissing) {
            permissionService.requireDataSource(metric.getDataSourceId(), Permission.VIEW);
        }
        MetricPO baseline = METRIC_RECONCILIATION.equals(po.getAssertionType())
            ? requireBaseline(po.getSubjectId(), metric.getId(), po.getBaselineMetricId()) : null;

        long started = System.currentTimeMillis();
        po.setLastRunAt(Instant.now());
        po.setLastMetricRevision(metric.getRevision());
        po.setLastBaselineMetricRevision(baseline == null ? null : baseline.getRevision());
        try {
            if (dataSourceMissing) {
                throw new DatiException(ErrorCode.DS_NOT_FOUND, metric.getDataSourceId());
            }
            var scope = validationScope(po.getSubjectId());
            if (baseline != null) {
                reconcile(po, metric, baseline, scope);
            } else {
                runSingleAssertion(po, metric, scope);
            }
        } catch (Exception e) {
            po.setLastStatus("ERROR");
            po.setLastMessage(e.getMessage());
            Map<String, Object> evidence = new HashMap<>();
            evidence.put("error", e.getMessage());
            po.setLastEvidence(evidence);
        }
        po.setLastDurationMs(System.currentTimeMillis() - started);
        ValidationCase result = ValidationCaseMapper.toModel(validationCaseDAO.save(po));
        return dataSourceMissing && usesTolerance(result.getAssertionType()) ? redactMetricValue(result) : result;
    }

    private void runSingleAssertion(ValidationCasePO po, MetricPO metric, ValidationScope scope) {
        validateDimensions(po, metric);
        SqlExecution execution = executeMetric(po, metric, scope);
        var first = firstSelect(execution);
        boolean sqlSuccess = execution.results() != null && execution.results().stream().allMatch(StatementResult::success);
        if (!sqlSuccess) {
            po.setLastStatus("ERROR");
            po.setLastMessage(firstError(execution));
        } else {
            applyAssertion(po, execution, first);
        }
        boolean truncated = "NON_EMPTY".equals(po.getAssertionType()) ? first != null && first.truncated() : isTruncated(execution);
        Map<String, Object> resultEvidence = evidence(execution, first, truncated);
        resultEvidence.put("relation_fingerprint", scope.fingerprint());
        po.setLastEvidence(resultEvidence);
    }

    private void reconcile(ValidationCasePO po, MetricPO metric, MetricPO baseline, ValidationScope scope) {
        BigDecimal actual = reconciliationValue(po, metric, "metric", scope);
        BigDecimal expected = reconciliationValue(po, baseline, "baseline metric", scope);
        compareValues(po, actual, expected);
        po.setLastEvidence(Map.of("metric_value", actual.toPlainString(), "baseline_value", expected.toPlainString(),
            "relation_fingerprint", scope.fingerprint()));
    }

    private BigDecimal reconciliationValue(ValidationCasePO po, MetricPO metric, String label, ValidationScope scope) {
        try {
            if (!dataSourceDAO.existsById(metric.getDataSourceId())) {
                throw new DatiException(ErrorCode.DS_NOT_FOUND, metric.getDataSourceId());
            }
            validateDimensions(po, metric);
            SqlExecution execution = executeMetric(po, metric, scope);
            if (execution.results() == null || execution.results().stream().anyMatch(result -> !result.success())) {
                throw new IllegalArgumentException(firstError(execution));
            }
            return scalarValue(execution);
        } catch (Exception e) {
            throw new IllegalArgumentException(label + ": " + e.getMessage(), e);
        }
    }

    private void clearLastResult(ValidationCasePO po) {
        po.setLastStatus(null);
        po.setLastMessage(null);
        po.setLastRunAt(null);
        po.setLastDurationMs(null);
        po.setLastMetricRevision(null);
        po.setLastBaselineMetricRevision(null);
        po.setLastEvidence(new HashMap<>());
    }

    private boolean isTruncated(SqlExecution execution) {
        return execution.results() != null && execution.results().stream()
            .anyMatch(result -> result instanceof StatementResult.SelectResult select && select.truncated());
    }

    private ValidationCase prepareForView(ValidationCase item, SubjectPO subject) {
        if (usesTolerance(item.getAssertionType())) {
            boolean canReadMetricValue = canViewMetricSource(item.getSubjectId(), item.getMetricId())
                && (!METRIC_RECONCILIATION.equals(item.getAssertionType())
                    || canViewMetricSource(item.getSubjectId(), item.getBaselineMetricId()));
            return canReadMetricValue ? item : redactMetricValue(item);
        }
        DataSourcePO dataSource = dataSourceDAO.findById(subject.getDatasourceId()).orElse(null);
        if (dataSource == null) {
            item.setLastStatus("ERROR");
            item.setLastMessage("data source is unavailable");
            item.setLastEvidence(Map.of("error", "data source is unavailable"));
            return item;
        }
        if (item.getLastEvidence() == null || !item.getLastEvidence().containsKey("sample_rows")
            || canViewDataSource(dataSource)) {
            return item;
        }
        Map<String, Object> redacted = new HashMap<>(item.getLastEvidence());
        redacted.remove("sample_rows");
        redacted.put("sample_rows_redacted", true);
        item.setLastEvidence(redacted);
        return item;
    }

    private boolean canViewMetricSource(String subjectId, String metricId) {
        return metricId != null && metricDAO.findById(metricId)
            .filter(metric -> Objects.equals(subjectId, metric.getSubjectId()))
            .map(MetricPO::getDataSourceId)
            .flatMap(dataSourceDAO::findById)
            .map(this::canViewDataSource)
            .orElse(false);
    }

    private ValidationCase redactMetricValue(ValidationCase item) {
        item.setExpectedValue(null);
        item.setAbsoluteTolerance(null);
        item.setRelativeTolerance(null);
        item.setLastStatus(null);
        item.setLastMessage(null);
        item.setLastRunAt(null);
        item.setLastDurationMs(null);
        item.setLastMetricRevision(null);
        item.setLastBaselineMetricRevision(null);
        item.setLastEvidence(Map.of("result_redacted", true));
        return item;
    }

    private boolean canViewDataSource(DataSourcePO dataSource) {
        User user = RequestContext.getUser();
        return permissionService.can(user.getId(), user.getName(), ResourceType.DATA_SOURCE,
            dataSource.getId(), Permission.VIEW, dataSource.getCreatedBy());
    }

    private void validateDimensions(ValidationCasePO po, MetricPO metric) {
        if (po.getDimensions() == null || po.getDimensions().isEmpty()) {
            return;
        }
        List<String> invalid = po.getDimensions().stream()
            .filter(dimension -> metric.getAllowedDimensions() == null || !metric.getAllowedDimensions().contains(dimension))
            .toList();
        if (!invalid.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                "dimensions are not allowed for metric: " + String.join(", ", invalid));
        }
    }

    private SqlExecution executeMetric(ValidationCasePO po, MetricPO metric, ValidationScope scope) {
        Map<String, Object> arguments = new HashMap<>(po.getArguments() != null ? po.getArguments() : Map.of());
        List<String> dimensions = po.getDimensions() != null ? po.getDimensions() : List.of();
        com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft draft = McpServiceSnapshotMapper.toMetricDraft(
            MetricMapper.toMetric(metric));
        ToolExecutionContext ctx = new ToolExecutionContext("validation-case", McpToolType.QUERY_METRIC,
            new ToolConfig.QueryMetricConfig(),
            new com.dati.mcp.domain.model.param.QueryMetricArgs(metric.getId(), arguments, dimensions),
            scope.dataScopes(), List.of(draft), scope.relations(), null, scope.graph());
        MetricExecution execution = (MetricExecution) queryMetricExecutor.execute(ctx);
        return execution.execution();
    }

    private record ValidationScope(List<McpServiceDataScope> dataScopes,
                                   List<McpServiceSnapshot.TableRelationDraft> relations, OntologyGraph graph) {
        String fingerprint() {
            return relationFingerprint(relations, graph);
        }
    }

    private ValidationScope validationScope(String subjectId) {
        var dataScopes = List.of(subjectScope(subjectId));
        return new ValidationScope(dataScopes, relationSnapshotService.buildRelationDrafts(List.of(subjectId), dataScopes),
            ontology.buildSnapshot(List.of(subjectId)));
    }

    private static String relationFingerprint(List<McpServiceSnapshot.TableRelationDraft> relations, OntologyGraph graph) {
        var keys = new ArrayList<String>();
        for (var row : relations) keys.add(row.pathEvidence());
        for (var node : graph.concepts()) {
            keys.add(JsonUtils.toJson(new Object[]{"node", node.subjectId(), node.id(), node.tableId(), node.primaryKeyColumn()}));
        }
        for (var edge : graph.relations()) {
            keys.add(JsonUtils.toJson(new Object[]{"edge", edge.subjectId(), edge.id(), edge.fromConceptId(),
                edge.toConceptId(), edge.tableRelationId(), edge.cardinality()}));
        }
        for (var tag : graph.metricTags()) {
            keys.add(JsonUtils.toJson(new Object[]{"tag", tag.subjectId(), tag.metricId(), tag.conceptId()}));
        }
        if (keys.isEmpty()) return "";
        keys.sort(String::compareTo);
        return HashUtils.sha256Hex(String.join("\n", keys));
    }

    private McpServiceDataScope subjectScope(String subjectId) {
        List<String> tableIds = subjectTableDAO.findBySubjectId(subjectId).stream()
            .map(com.dati.semantic.repository.po.SubjectTablePO::getTableId).toList();
        List<TableInfoPO> tables = tableInfoDAO.findAllById(tableIds);
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId(subjectId);
        scope.setResolvedTables(tables.stream()
            .map(table -> new McpResolvedTable(table.getDataSourceId(), table.getSchema(), table.getName()))
            .toList());
        return scope;
    }

    private void applyAssertion(ValidationCasePO po, SqlExecution execution, StatementResult.SelectResult first) {
        int returnedRows = first == null ? 0 : first.returnedRows();
        String assertionType = po.getAssertionType() == null ? "EXECUTION_SUCCESS" : po.getAssertionType();
        switch (assertionType) {
            case "EXECUTION_SUCCESS" -> {
                po.setLastStatus("PASS");
                po.setLastMessage("execution succeeded");
            }
            case "NON_EMPTY" -> {
                if (returnedRows > 0) {
                    po.setLastStatus("PASS");
                    po.setLastMessage("execution returned rows");
                } else if (first != null && first.truncated()) {
                    po.setLastStatus("ERROR");
                    po.setLastMessage("non-empty assertion could not be verified: result was truncated before a complete row was returned");
                } else {
                    po.setLastStatus("FAIL");
                    po.setLastMessage("expected non-empty result but query returned zero rows");
                }
            }
            case "ROW_COUNT" -> {
                int expected = Integer.parseInt(po.getExpectedValue());
                if (isTruncated(execution)) {
                    po.setLastStatus("FAIL");
                    po.setLastMessage("row count assertion cannot be trusted because the result was truncated");
                } else if (returnedRows == expected) {
                    po.setLastStatus("PASS");
                    po.setLastMessage("row count matched");
                } else {
                    po.setLastStatus("FAIL");
                    po.setLastMessage("expected row count " + expected + " but got " + returnedRows);
                }
            }
            case METRIC_VALUE -> applyMetricValueAssertion(po, execution);
            default -> throw new DatiException(ErrorCode.INVALID_PARAMETER, "unsupported assertion type: " + assertionType);
        }
    }

    private void applyMetricValueAssertion(ValidationCasePO po, SqlExecution execution) {
        BigDecimal actual;
        try {
            actual = scalarValue(execution);
        } catch (IllegalArgumentException e) {
            po.setLastStatus("FAIL");
            po.setLastMessage(e.getMessage());
            return;
        }
        compareValues(po, actual, decimal(po.getExpectedValue(), "expected_value"));
    }

    private BigDecimal scalarValue(SqlExecution execution) {
        var selects = execution.results().stream().filter(StatementResult.SelectResult.class::isInstance)
            .map(StatementResult.SelectResult.class::cast).toList();
        if (isTruncated(execution)) {
            throw new IllegalArgumentException("result was truncated");
        }
        if (selects.isEmpty() || (selects.size() == 1 && selects.getFirst().returnedRows() == 0)) {
            throw new IllegalArgumentException("result is empty");
        }
        if (selects.size() != 1 || selects.getFirst().returnedRows() != 1) {
            throw new IllegalArgumentException("result has multiple rows or result sets; expected exactly one row");
        }
        var result = selects.getFirst();
        List<String> columns = result.columns();
        int index = -1;
        for (int i = 0; i < columns.size(); i++) {
            if (!"metric_value".equalsIgnoreCase(columns.get(i))) continue;
            if (index >= 0) {
                index = -1;
                break;
            }
            index = i;
        }
        if (columns.size() == 1) index = 0;
        var row = result.rows().getFirst();
        if (index >= 0 && index < row.size() && row.get(index) == null) {
            throw new IllegalArgumentException("metric value is null");
        }
        if (index < 0 || index >= row.size() || !(row.get(index) instanceof Number number)) {
            throw new IllegalArgumentException("expected a numeric metric_value column or a single numeric column");
        }
        return decimal(number.toString(), "metric_value");
    }

    private void compareValues(ValidationCasePO po, BigDecimal actual, BigDecimal expected) {
        BigDecimal allowed = tolerance(po.getAbsoluteTolerance(), "absolute_tolerance")
            .max(expected.abs().multiply(tolerance(po.getRelativeTolerance(), "relative_tolerance")));
        BigDecimal difference = actual.subtract(expected).abs();
        boolean matches = difference.compareTo(allowed) <= 0;
        po.setLastStatus(matches ? "PASS" : "FAIL");
        po.setLastMessage(matches ? "metric value matched within tolerance" : "metric value is outside the configured tolerance");
    }

    private StatementResult.SelectResult firstSelect(SqlExecution execution) {
        if (execution.results() == null) return null;
        return execution.results().stream()
            .filter(result -> "SELECT".equals(result.type()) && result.success())
            .map(result -> (StatementResult.SelectResult) result)
            .findFirst().orElse(null);
    }

    private String firstError(SqlExecution execution) {
        if (execution.results() == null) return "SQL execution failed";
        return execution.results().stream().map(StatementResult::errorMessage)
            .filter(message -> message != null && !message.isBlank()).findFirst().orElse("SQL execution failed");
    }

    private Map<String, Object> evidence(SqlExecution execution, StatementResult.SelectResult first, boolean truncated) {
        Map<String, Object> evidence = new HashMap<>();
        evidence.put("returned_rows", first == null ? 0 : first.returnedRows());
        evidence.put("truncated", truncated);
        evidence.put("sql_fingerprint", Integer.toHexString(execution.executedSql() == null ? 0 : execution.executedSql().hashCode()));
        if (first != null) {
            evidence.put("columns", first.columns());
            evidence.put("sample_rows", first.rows() == null ? List.of() : first.rows().stream().limit(5).toList());
        }
        return evidence;
    }

    public enum PublishValidationKind { NOT_RUN, FAILED, STALE, ACCESS_REQUIRED, SOURCE_UNAVAILABLE }

    public record PublishValidationIssue(String caseId, PublishValidationKind kind, String message) {}

    @Transactional(readOnly = true)
    public List<PublishValidationIssue> publishValidationIssues(List<String> subjectIds) {
        if (subjectIds == null || subjectIds.isEmpty()) {
            return List.of();
        }
        var enabled = validationCaseDAO.findBySubjectIdIn(subjectIds).stream()
            .filter(item -> Boolean.TRUE.equals(item.getEnabled())).toList();
        return publishValidationIssues(enabled,
            id -> metricDAO.findById(id).map(metric -> new MetricVersion(
                metric.getSubjectId(), metric.getDataSourceId(), metric.getRevision())).orElse(null),
            subjectId -> validationScope(subjectId).fingerprint());
    }

    /** Compares fresh validation records to the exact metrics and relationships being activated. */
    public List<PublishValidationIssue> publishFrozenValidationIssues(List<String> subjectIds,
                                                                      McpServiceSnapshot.SnapshotContent candidate) {
        if (subjectIds.isEmpty()) return List.of();
        // The projection reads database values even when the draft check has already loaded JPA entities.
        var evidence = validationCaseDAO.findEnabledPublicationEvidence(subjectIds);
        if (evidence.isEmpty()) return List.of();

        var metrics = candidate.getMetrics().stream().collect(Collectors.toMap(McpServiceSnapshot.MetricDraft::metricId,
            metric -> new MetricVersion(metric.subjectId(), metric.dataSourceId(), metric.revision())));
        var relations = candidate.getRelations().stream()
            .collect(Collectors.groupingBy(McpServiceSnapshot.TableRelationDraft::subjectId));
        return publishValidationIssues(evidence, metrics::get,
            subjectId -> relationFingerprint(relations.getOrDefault(subjectId, List.of()),
                candidate.getOntology().select(subjectId::equals, Integer.MAX_VALUE)));
    }

    private record MetricVersion(String subjectId, String dataSourceId, Integer revision) {}

    private List<PublishValidationIssue> publishValidationIssues(List<? extends ValidationPublishEvidence> cases,
                                                                Function<String, MetricVersion> metricById,
                                                                Function<String, String> fingerprintBySubject) {
        var issues = new ArrayList<PublishValidationIssue>();
        var checkedSources = new HashMap<String, Boolean>();
        var fingerprints = new HashMap<String, String>();
        Predicate<String> sourceExists = id -> checkedSources.computeIfAbsent(id, dataSourceDAO::existsById);
        boolean accessRequired = false;
        boolean sourceUnavailable = false;
        for (var item : cases) {
            try {
                var issue = publishValidationIssue(item, metricById,
                    subjectId -> fingerprints.computeIfAbsent(subjectId, fingerprintBySubject), sourceExists);
                if (issue != null) issues.add(issue);
            } catch (DatiException e) {
                switch (e.getCode()) {
                    case PERMISSION_DENIED -> accessRequired = true;
                    case DS_NOT_FOUND -> sourceUnavailable = true;
                    default -> throw e;
                }
            }
        }
        if (accessRequired) {
            issues.add(new PublishValidationIssue(null, PublishValidationKind.ACCESS_REQUIRED,
                "A validation requires access to its metric data source"));
        }
        if (sourceUnavailable) {
            issues.add(new PublishValidationIssue(null, PublishValidationKind.SOURCE_UNAVAILABLE,
                "A validation data source is no longer available"));
        }
        return List.copyOf(issues);
    }

    private PublishValidationIssue publishValidationIssue(ValidationPublishEvidence item,
                                                          Function<String, MetricVersion> metricById,
                                                          Function<String, String> fingerprintBySubject,
                                                          Predicate<String> sourceExists) {
        var metric = metricById.apply(item.getMetricId());
        if (metric == null || !item.getSubjectId().equals(metric.subjectId())) {
            return issue(item, PublishValidationKind.FAILED, ErrorCode.SM_VALIDATION_METRIC_MISSING);
        }
        requirePublishSource(metric.dataSourceId(), usesTolerance(item.getAssertionType()), sourceExists);
        MetricVersion baseline = null;
        if (METRIC_RECONCILIATION.equals(item.getAssertionType())) {
            baseline = item.getBaselineMetricId() == null ? null : metricById.apply(item.getBaselineMetricId());
            if (baseline == null || !item.getSubjectId().equals(baseline.subjectId())) {
                return issue(item, PublishValidationKind.FAILED, ErrorCode.SM_VALIDATION_BASELINE_MISSING);
            }
            requirePublishSource(baseline.dataSourceId(), true, sourceExists);
        }
        if (item.getLastStatus() == null) {
            return issue(item, PublishValidationKind.NOT_RUN, ErrorCode.SM_VALIDATION_NOT_RUN);
        }
        if (!"PASS".equals(item.getLastStatus())) {
            return issue(item, PublishValidationKind.FAILED, ErrorCode.SM_VALIDATION_NOT_PASSING);
        }
        ErrorCode outdated = staleReason(item, metric.revision(), baseline == null ? null : baseline.revision(),
            () -> fingerprintBySubject.apply(item.getSubjectId()));
        return outdated == null ? null : issue(item, PublishValidationKind.STALE, outdated);
    }

    /** Why the last result no longer describes the current definitions, or null while it still does. */
    private static ErrorCode staleReason(ValidationPublishEvidence item, Integer metricRevision, Integer baselineRevision,
                                         Supplier<String> relationFingerprint) {
        if (!Objects.equals(item.getLastMetricRevision(), metricRevision)) {
            return ErrorCode.SM_VALIDATION_METRIC_CHANGED;
        }
        if (METRIC_RECONCILIATION.equals(item.getAssertionType())
            && !Objects.equals(item.getLastBaselineMetricRevision(), baselineRevision)) {
            return ErrorCode.SM_VALIDATION_BASELINE_CHANGED;
        }
        Object validatedRelations = item.getLastEvidence() == null ? null : item.getLastEvidence().get("relation_fingerprint");
        if (!Objects.equals(validatedRelations, relationFingerprint.get())) {
            return ErrorCode.SM_VALIDATION_RELATIONS_CHANGED;
        }
        return null;
    }

    /**
     * Flags each passing case that the publish gate reports as stale: its result predates the current metric,
     * baseline metric or subject relations. Cases whose metrics are missing stay unflagged; the gate fails them.
     */
    private void markStale(List<ValidationCase> items) {
        var passing = items.stream().filter(item -> "PASS".equals(item.getLastStatus())).toList();
        if (passing.isEmpty()) return;
        var metricIds = passing.stream().flatMap(item -> Stream.of(item.getMetricId(), item.getBaselineMetricId()))
            .filter(Objects::nonNull).distinct().toList();
        Map<String, MetricPO> metrics = new HashMap<>();
        for (var metric : metricDAO.findAllById(metricIds)) metrics.put(metric.getId(), metric);
        Map<String, String> fingerprints = new HashMap<>();
        for (var item : passing) {
            var metric = metrics.get(item.getMetricId());
            var baseline = item.getBaselineMetricId() == null ? null : metrics.get(item.getBaselineMetricId());
            boolean reconciliation = METRIC_RECONCILIATION.equals(item.getAssertionType());
            if (metric == null || !item.getSubjectId().equals(metric.getSubjectId())
                || reconciliation && (baseline == null || !item.getSubjectId().equals(baseline.getSubjectId()))) {
                continue;
            }
            item.setStale(staleReason(item, metric.getRevision(), baseline == null ? null : baseline.getRevision(),
                () -> fingerprints.computeIfAbsent(item.getSubjectId(), id -> validationScope(id).fingerprint())) != null);
        }
    }

    private void requirePublishSource(String dataSourceId, boolean requireView, Predicate<String> sourceExists) {
        if (!sourceExists.test(dataSourceId)) {
            throw new DatiException(ErrorCode.DS_NOT_FOUND, dataSourceId);
        }
        if (requireView) {
            permissionService.requireDataSource(dataSourceId, Permission.VIEW);
        }
    }

    private static PublishValidationIssue issue(ValidationPublishEvidence item, PublishValidationKind kind, ErrorCode reason) {
        return new PublishValidationIssue(item.getId(), kind,
            ErrorMessages.formatLocalized(reason, new Object[]{item.getName()}, LocaleContextHolder.getLocale()));
    }

    private void validate(ValidationCase item) {
        if (item.getMetricId() == null || item.getMetricId().isBlank()
            || item.getQuestion() == null || item.getQuestion().isBlank()
            || item.getName() == null || item.getName().isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "name, metricId and question are required");
        }
        validateMetricValue(item.getAssertionType(), item.getExpectedValue(), item.getAbsoluteTolerance(), item.getRelativeTolerance());
    }

    private void validateMetricValue(String assertion, String expected, String absoluteTolerance, String relativeTolerance) {
        if (!usesTolerance(assertion)) {
            return;
        }
        if (METRIC_VALUE.equals(assertion)) {
            decimal(expected, "expected_value");
        }
        tolerance(absoluteTolerance, "absolute_tolerance");
        tolerance(relativeTolerance, "relative_tolerance");
    }

    static boolean usesTolerance(String assertion) {
        return METRIC_VALUE.equals(assertion) || METRIC_RECONCILIATION.equals(assertion);
    }

    private MetricPO requireBaseline(String subjectId, String metricId, String baselineId) {
        if (baselineId == null || baselineId.isBlank() || baselineId.equals(metricId)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "baseline_metric_id must identify a different metric in the subject");
        }
        MetricPO baseline = requireMetricInSubject(subjectId, baselineId);
        permissionService.requireDataSource(baseline.getDataSourceId(), Permission.VIEW);
        return baseline;
    }

    static boolean usesExpectedValue(String assertion) {
        return METRIC_VALUE.equals(assertion) || "ROW_COUNT".equals(assertion);
    }

    private BigDecimal tolerance(String value, String field) {
        if (value == null || value.isBlank()) return BigDecimal.ZERO;
        BigDecimal parsed = decimal(value, field);
        if (parsed.signum() < 0) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, field + " must be non-negative");
        }
        return parsed;
    }

    private BigDecimal decimal(String text, String field) {
        if (text != null) {
            try {
                BigDecimal value = new BigDecimal(text.strip());
                if (value.precision() <= 100 && value.scale() >= -1000 && value.scale() <= 1000) return value;
            } catch (NumberFormatException ignored) {
            }
        }
        throw new DatiException(ErrorCode.INVALID_PARAMETER, field + " must be a finite decimal with supported precision");
    }

    private MetricPO requireMetricInSubject(String subjectId, String metricId) {
        MetricPO metric = metricDAO.findById(metricId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_METRIC_NOT_FOUND, metricId));
        if (!subjectId.equals(metric.getSubjectId())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "metric does not belong to subject");
        }
        return metric;
    }

    private SubjectPO requireSubject(String subjectId) {
        return subjectDAO.findById(subjectId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
    }

    private ValidationCasePO requireCase(String id) {
        return validationCaseDAO.findById(id)
            .orElseThrow(() -> new DatiException(ErrorCode.INVALID_PARAMETER, "validation case not found: " + id));
    }
}
