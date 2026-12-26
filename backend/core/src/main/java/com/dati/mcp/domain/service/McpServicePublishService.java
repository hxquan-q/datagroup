package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserService;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BasePO;
import com.dati.base.pojo.BaseResource;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpChangeAction;
import com.dati.mcp.domain.model.McpChangeObjectType;
import com.dati.mcp.domain.model.McpCustomTool;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpPrebuiltToolConfig;
import com.dati.mcp.domain.model.McpPrompt;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceReleaseSummary;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.service.McpServiceReleaseChanges.ConceptState;
import com.dati.mcp.domain.service.McpServiceReleaseChanges.DetectedChange;
import com.dati.mcp.domain.service.McpServiceReleaseChanges.ScopeTableChange;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.repository.po.McpServiceSnapshotPO;
import com.dati.mcp.server.pojo.McpServiceChangeVO;
import com.dati.mcp.server.pojo.McpServiceDiffVO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.OntologyGraphService;
import com.dati.semantic.domain.service.SubjectPublishGate;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class McpServicePublishService {

    private static final Set<McpToolType> SQL_TOOLS = EnumSet.of(McpToolType.EXECUTE_SQL, McpToolType.EXECUTE_QUERY_BATCH);

    private final McpServiceDAO mcpServiceDAO;
    private final McpServiceSnapshotDAO snapshotDAO;
    private final McpServiceDataScopeService dataScopeService;
    private final McpToolService toolService;
    private final McpPromptService promptService;
    private final PermissionService permissionService;
    private final TableInfoDAO tableInfoDAO;
    private final SubjectTableDAO subjectTableDAO;
    private final MetricService metricService;
    private final McpTableRelationSnapshotService relationSnapshotService;
    private final OntologyGraphService ontology;
    private final SubjectPublishGate publishGate;
    private final ApplicationEventPublisher events;
    private final EntityManager persistence;
    private final SubjectDAO subjectDAO;
    private final DataSourceDAO dataSourceDAO;
    private final TableRelationDAO tableRelationDAO;
    private final ConceptDAO conceptDAO;
    private final ConceptRelationDAO conceptRelationDAO;
    private final UserService userService;

    public McpServicePublishService(McpServiceDAO mcpServiceDAO,
                                     McpServiceSnapshotDAO snapshotDAO,
                                     McpServiceDataScopeService dataScopeService,
                                     McpToolService toolService,
                                     McpPromptService promptService,
                                     PermissionService permissionService,
                                     TableInfoDAO tableInfoDAO,
                                     SubjectTableDAO subjectTableDAO,
                                     MetricService metricService,
                                     McpTableRelationSnapshotService relationSnapshotService,
                                     OntologyGraphService ontology,
                                     SubjectPublishGate publishGate,
                                     ApplicationEventPublisher events,
                                     EntityManager persistence,
                                     SubjectDAO subjectDAO,
                                     DataSourceDAO dataSourceDAO,
                                     TableRelationDAO tableRelationDAO,
                                     ConceptDAO conceptDAO,
                                     ConceptRelationDAO conceptRelationDAO,
                                     UserService userService) {
        this.mcpServiceDAO = mcpServiceDAO;
        this.snapshotDAO = snapshotDAO;
        this.dataScopeService = dataScopeService;
        this.toolService = toolService;
        this.promptService = promptService;
        this.permissionService = permissionService;
        this.tableInfoDAO = tableInfoDAO;
        this.subjectTableDAO = subjectTableDAO;
        this.metricService = metricService;
        this.relationSnapshotService = relationSnapshotService;
        this.ontology = ontology;
        this.publishGate = publishGate;
        this.events = events;
        this.persistence = persistence;
        this.subjectDAO = subjectDAO;
        this.dataSourceDAO = dataSourceDAO;
        this.tableRelationDAO = tableRelationDAO;
        this.conceptDAO = conceptDAO;
        this.conceptRelationDAO = conceptRelationDAO;
        this.userService = userService;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public McpServiceSnapshot publish(String serviceId, String releaseNote) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireMcpService(servicePO, Permission.EDIT);

        List<McpServiceDataScope> scopes = dataScopeService.getDataScope(serviceId);
        dataScopeService.validateScopePermission(scopes);

        if (scopes.isEmpty()) {
            throw new DatiException(ErrorCode.MS_SERVICE_DATA_SCOPE_EMPTY, serviceId);
        }
        List<String> subjectIds = subjectIds(scopes);
        requireNoBlockers(subjectIds.stream().flatMap(id -> publishGate.inspectDraft(id).blockers().stream()).toList());

        var candidate = buildCurrentSnapshotContent(servicePO, scopes);
        lockCurrentVersion(servicePO);
        requireNoBlockers(frozenBlockers(subjectIds, candidate));
        return doPublish(servicePO, releaseNote, candidate);
    }

    /**
     * What publishing the draft would meet now, without publishing it. {@code blockers} are the issues publish would
     * stop at, from its first failing check: an empty scope, then the subject gate, then the frozen candidate.
     * {@code warnings} never stop publish: the subject gate's warnings, enabled write tools, which let the
     * service's MCP clients change platform metadata, and SQL tools when a metric has a permission dimension.
     * {@code draftVersion} identifies the content publish would freeze and changes with any edit of it.
     */
    @Schema(name = "McpServicePublishPreview")
    public record PublishPreview(List<SubjectPublishGate.Issue> blockers, List<SubjectPublishGate.Issue> warnings,
                                 String draftVersion) {}

    /**
     * Previews publishing the service's draft; administrators only. Every scope the draft references is only
     * checked for existence.
     */
    public PublishPreview previewPublish(String serviceId) {
        permissionService.requireAdmin();
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        List<McpServiceDataScope> scopes = dataScopeService.getDataScope(serviceId);
        dataScopeService.validateScopePermission(scopes);
        var candidate = buildCurrentSnapshotContent(servicePO, scopes);
        String draftVersion = HashUtils.sha256Hex(JsonUtils.toJson(candidate));
        List<SubjectPublishGate.Issue> warnings = serviceWarnings(serviceId, candidate);
        if (scopes.isEmpty()) {
            return new PublishPreview(List.of(new SubjectPublishGate.Issue("SCOPE_EMPTY", serviceId,
                "The service has no data scope; add a subject or data source before publishing")), List.copyOf(warnings),
                draftVersion);
        }
        List<String> subjectIds = subjectIds(scopes);
        var reports = subjectIds.stream().map(publishGate::inspectDraft).toList();
        List<SubjectPublishGate.Issue> blockers = reports.stream().flatMap(report -> report.blockers().stream()).toList();
        if (blockers.isEmpty()) {
            blockers = frozenBlockers(subjectIds, candidate);
        }
        reports.forEach(report -> warnings.addAll(report.warnings()));
        return new PublishPreview(blockers, List.copyOf(warnings), draftVersion);
    }

    private List<SubjectPublishGate.Issue> serviceWarnings(String serviceId,
                                                           McpServiceSnapshot.SnapshotContent candidate) {
        List<SubjectPublishGate.Issue> warnings = new ArrayList<>();
        List<McpServiceSnapshot.PrebuiltToolDraft> prebuiltTools = items(candidate.getPrebuiltTools());
        List<String> writeTools = prebuiltTools.stream()
                .filter(tool -> tool.enabled() && tool.toolType() != null && tool.toolType().isGovernanceOnly())
                .map(tool -> tool.toolType().getToolName())
                .toList();
        if (!writeTools.isEmpty()) {
            warnings.add(new SubjectPublishGate.Issue("WRITE_TOOLS_ENABLED", serviceId, "Write tools are enabled ("
                + String.join(", ", writeTools) + "): MCP clients of this service can change platform metadata"));
        }
        boolean restricted = items(candidate.getMetrics()).stream()
                .anyMatch(metric -> metric.permissionDimension() != null && !metric.permissionDimension().isBlank());
        if (!restricted) {
            return warnings;
        }
        List<String> sqlTools = new ArrayList<>();
        prebuiltTools.stream()
                .filter(tool -> tool.enabled() && tool.toolType() != null && SQL_TOOLS.contains(tool.toolType()))
                .sorted(Comparator.comparingInt(tool -> tool.toolType().ordinal()))
                .forEach(tool -> sqlTools.add(tool.toolType().getToolName()));
        items(candidate.getCustomTools()).stream()
                .filter(McpServiceSnapshot.CustomToolDraft::enabled)
                .map(McpServiceSnapshot.CustomToolDraft::name)
                .sorted()
                .forEach(sqlTools::add);
        if (!sqlTools.isEmpty()) {
            warnings.add(new SubjectPublishGate.Issue("PERMISSION_DIMENSION_SQL_BYPASS", serviceId,
                "Permission dimensions do not restrict SQL tools (" + String.join(", ", sqlTools)
                    + "): metrics with a permission dimension can be queried through SQL"));
        }
        return warnings;
    }

    private static List<String> subjectIds(List<McpServiceDataScope> scopes) {
        return scopes.stream()
                .filter(scope -> scope.getScopeType() == McpDataScopeType.SUBJECT)
                .map(McpServiceDataScope::getReferenceId)
                .distinct()
                .toList();
    }

    /** Blockers of the candidate snapshot as frozen: its row-filter bindings first, then its validation evidence. */
    private List<SubjectPublishGate.Issue> frozenBlockers(List<String> subjectIds,
                                                          McpServiceSnapshot.SnapshotContent candidate) {
        var bindings = publishGate.inspectFrozenPermissionBindings(candidate);
        return bindings.isEmpty() ? publishGate.inspectFrozenValidationEvidence(subjectIds, candidate) : bindings;
    }

    private static void requireNoBlockers(List<SubjectPublishGate.Issue> blockers) {
        if (!blockers.isEmpty()) {
            throw new DatiException(ErrorCode.MS_SERVICE_VALIDATION_FAILED,
                blockers.stream().map(SubjectPublishGate.Issue::message).collect(Collectors.joining("; ")));
        }
    }

    /** Locks version issuance for a single service and rechecks the active snapshot before any writes. */
    private void lockCurrentVersion(McpServicePO servicePO) {
        String expectedVersionId = servicePO.getActiveVersionId();
        try {
            persistence.refresh(servicePO, LockModeType.PESSIMISTIC_WRITE);
        } catch (EntityNotFoundException e) {
            throw new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, servicePO.getId());
        }
        if (!Objects.equals(expectedVersionId, servicePO.getActiveVersionId())) {
            throw new DatiException(ErrorCode.MS_SERVICE_VERSION_CONFLICT);
        }
    }

    /** Persists and activates the supplied snapshot while holding the service lock. */
    private McpServiceSnapshot doPublish(McpServicePO servicePO, String releaseNote,
                                         McpServiceSnapshot.SnapshotContent content) {
        String serviceId = servicePO.getId();
        McpServiceReleaseSummary changeSummary = releaseSummary(servicePO, content);

        Integer maxVersion = snapshotDAO.findMaxVersionNumberByServiceId(serviceId);
        int nextVersion = (maxVersion == null ? 0 : maxVersion) + 1;

        String actor = RequestContext.currentUserId();
        McpServiceSnapshot snapshot = new McpServiceSnapshot();
        snapshot.setServiceId(serviceId);
        snapshot.setVersionNumber(nextVersion);
        snapshot.setReleaseNote(releaseNote != null ? releaseNote.trim() : null);
        snapshot.setChangeSummary(changeSummary);
        snapshot.setContent(content);
        snapshot.setCreatedBy(actor);
        snapshot.setUpdatedBy(actor);

        McpServiceSnapshotPO snapshotPO = McpServiceSnapshotMapper.toPO(snapshot);
        snapshotPO = snapshotDAO.save(snapshotPO);

        // 仅首次发布（DRAFT）时置为 PUBLISHED；DISABLED 状态下发布保持停用（发布 ≠ 上线）
        if (servicePO.getStatus() == McpServiceStatus.DRAFT) {
            servicePO.setStatus(McpServiceStatus.PUBLISHED);
        }
        String previousVersionId = servicePO.getActiveVersionId();
        servicePO.setActiveVersionId(snapshotPO.getId());
        servicePO.setActiveVersionNumber(nextVersion);
        mcpServiceDAO.save(servicePO);
        events.publishEvent(new SnapshotPublishedEvent(serviceId, previousVersionId, nextVersion,
            SnapshotCacheScope.subjects(content)));

        return McpServiceSnapshotMapper.toModel(snapshotPO);
    }

    /** How the content about to be published or restored differs from the version currently live. */
    private McpServiceReleaseSummary releaseSummary(McpServicePO servicePO,
                                                    McpServiceSnapshot.SnapshotContent content) {
        if (servicePO.getActiveVersionId() == null) {
            return McpServiceReleaseSummary.initial();
        }
        McpServiceSnapshot.SnapshotContent previous = snapshotDAO.findById(servicePO.getActiveVersionId())
                .map(McpServiceSnapshotMapper::toModel)
                .map(McpServiceSnapshot::getContent)
                .orElse(null);
        if (previous == null) {
            return McpServiceReleaseSummary.initial();
        }
        return McpServiceReleaseChanges.summarize(McpServiceReleaseChanges.detect(previous, content));
    }

    @Transactional
    public void disable(String serviceId) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireMcpService(servicePO, Permission.EDIT);
        if (servicePO.getStatus() != McpServiceStatus.PUBLISHED) {
            throw new DatiException(ErrorCode.MS_SERVICE_STATUS_INVALID,
                    "Only PUBLISHED service can be disabled, current: " + servicePO.getStatus());
        }
        servicePO.setStatus(McpServiceStatus.DISABLED);
        mcpServiceDAO.save(servicePO);
    }

    @Transactional
    public void enable(String serviceId) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireMcpService(servicePO, Permission.EDIT);
        if (servicePO.getStatus() != McpServiceStatus.DISABLED) {
            throw new DatiException(ErrorCode.MS_SERVICE_STATUS_INVALID,
                    "Only DISABLED service can be enabled, current: " + servicePO.getStatus());
        }
        servicePO.setStatus(McpServiceStatus.PUBLISHED);
        mcpServiceDAO.save(servicePO);
    }

    public List<McpServiceSnapshot> getSnapshots(String serviceId) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireMcpService(servicePO, Permission.VIEW);
        return snapshotDAO.findAllByServiceIdOrderByVersionNumberDesc(serviceId).stream()
                .map(McpServiceSnapshotMapper::toModel)
                .collect(Collectors.toList());
    }

    /** Every object that differs between the active snapshot and the draft; administrators only. */
    public McpServiceDiffVO getDiff(String serviceId) {
        permissionService.requireAdmin();
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));

        McpServiceDiffVO diff = new McpServiceDiffVO();
        diff.setActiveVersionNumber(servicePO.getActiveVersionNumber());

        McpServiceSnapshot.SnapshotContent previous = null;
        if (servicePO.getActiveVersionId() != null) {
            previous = snapshotDAO.findById(servicePO.getActiveVersionId())
                    .map(McpServiceSnapshotMapper::toModel)
                    .map(McpServiceSnapshot::getContent)
                    .orElse(null);
        }
        LoadedDraft draft = loadDraft(servicePO);
        List<DetectedChange> detected = McpServiceReleaseChanges.detect(previous, draft.content());
        diff.setChanges(describeChanges(detected, servicePO, draft, previous, draft.content()));
        diff.setHasChanges(servicePO.getActiveVersionId() == null || previous == null || !detected.isEmpty());
        return diff;
    }

    private List<McpServiceChangeVO> describeChanges(List<DetectedChange> detected, McpServicePO servicePO,
                                                     LoadedDraft draft,
                                                     McpServiceSnapshot.SnapshotContent previous,
                                                     McpServiceSnapshot.SnapshotContent next) {
        if (detected.isEmpty()) {
            return List.of();
        }
        ChangesNames names = resolveNames(previous, next);
        Map<String, BasePO> tableAudits = resolveTableAudits(detected);
        Map<String, McpServiceDataScope> scopesByKey = index(draft.scopes(),
            scope -> scope.getScopeType() == null ? null : scopeKey(scope.getScopeType(), scope.getReferenceId()));
        Map<String, McpPrebuiltToolConfig> prebuiltByType = index(draft.prebuiltTools(),
            tool -> tool.getToolType() == null ? null : tool.getToolType().name());
        Map<String, McpCustomTool> customByName = index(draft.customTools(), McpCustomTool::getName);
        Map<String, McpPrompt> promptByName = index(draft.prompts(), McpPrompt::getName);
        Map<String, Metric> metricById = index(draft.metrics(), Metric::getId);
        Map<String, TableRelationPO> relationById = loadRelationAudits(detected);
        Map<String, ConceptPO> conceptById = loadConceptAudits(detected);
        Map<String, ConceptRelationPO> conceptRelationById = loadConceptRelationAudits(detected);

        List<McpServiceChangeVO> changes = new ArrayList<>();
        for (DetectedChange change : detected) {
            McpServiceChangeVO vo = new McpServiceChangeVO();
            vo.setObjectType(change.objectType());
            vo.setAction(change.action());
            switch (change.objectType()) {
                case BASIC_INFO -> describeBasicInfo(change, servicePO, vo);
                case DATA_SCOPE -> describeDataScope(change, vo, names, scopesByKey, tableAudits);
                case TOOL -> describeTool(change, vo, names, prebuiltByType, customByName);
                case PROMPT -> describePrompt(change, vo, promptByName);
                case METRIC -> describeMetric(change, vo, names, metricById);
                case TABLE_RELATION -> describeTableRelation(change, vo, names, relationById);
                case CONCEPT -> describeConcept(change, vo, names, conceptById);
                case CONCEPT_RELATION -> describeConceptRelation(change, vo, names, conceptRelationById);
            }
            changes.add(vo);
        }
        fillActorNames(changes);
        return changes;
    }

    private void fillActorNames(List<McpServiceChangeVO> changes) {
        Set<String> actorIds = changes.stream()
                .map(McpServiceChangeVO::getModifiedBy)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (actorIds.isEmpty()) {
            return;
        }
        Map<String, User> users = userService.getUserMap(actorIds);
        for (McpServiceChangeVO change : changes) {
            User user = change.getModifiedBy() == null ? null : users.get(change.getModifiedBy());
            if (user != null) {
                change.setModifiedByName(user.getDisplayName() != null ? user.getDisplayName() : user.getName());
            }
        }
    }

    private void describeBasicInfo(DetectedChange change, McpServicePO servicePO, McpServiceChangeVO vo) {
        McpServiceSnapshot.ServiceInfo before = (McpServiceSnapshot.ServiceInfo) change.before();
        McpServiceSnapshot.ServiceInfo after = (McpServiceSnapshot.ServiceInfo) change.after();
        McpServiceSnapshot.ServiceInfo current = after != null ? after : before;
        vo.setObjectName(current == null ? null : current.getName());
        vo.setBefore(before == null ? null : serviceInfoMap(before));
        vo.setAfter(after == null ? null : serviceInfoMap(after));
        audit(vo, servicePO);
    }

    private void describeDataScope(DetectedChange change, McpServiceChangeVO vo, ChangesNames names,
                                   Map<String, McpServiceDataScope> scopesByKey, Map<String, BasePO> tableAudits) {
        ReferenceNames beforeNames = names.before();
        ReferenceNames afterNames = names.after();
        if (change.after() instanceof ScopeTableChange || change.before() instanceof ScopeTableChange) {
            ScopeTableChange before = change.before() instanceof ScopeTableChange item ? item : null;
            ScopeTableChange after = change.after() instanceof ScopeTableChange item ? item : null;
            ScopeTableChange current = after != null ? after : before;
            vo.setObjectName(McpServiceReleaseChanges.tableLabel(current.table()));
            vo.setBefore(before == null ? null : tableMap(before.table(), beforeNames));
            vo.setAfter(after == null ? null : tableMap(after.table(), afterNames));
            BasePO record = tableAudits.get(tableAuditKey(current.scopeType(), current.referenceId(), current.table()));
            if (record != null) {
                audit(vo, record);
            }
            return;
        }
        McpServiceSnapshot.DataScopeDraft before = (McpServiceSnapshot.DataScopeDraft) change.before();
        McpServiceSnapshot.DataScopeDraft after = (McpServiceSnapshot.DataScopeDraft) change.after();
        McpServiceSnapshot.DataScopeDraft current = after != null ? after : before;
        vo.setObjectName(referenceName(current.scopeType(), current.referenceId(),
            after != null ? afterNames : beforeNames));
        vo.setBefore(before == null ? null : dataScopeMap(before, beforeNames));
        vo.setAfter(after == null ? null : dataScopeMap(after, afterNames));
        McpServiceDataScope record = scopesByKey.get(scopeKey(current.scopeType(), current.referenceId()));
        if (record != null) {
            audit(vo, record);
        }
    }

    private void describeTool(DetectedChange change, McpServiceChangeVO vo, ChangesNames names,
                              Map<String, McpPrebuiltToolConfig> prebuiltByType,
                              Map<String, McpCustomTool> customByName) {
        if (change.before() instanceof McpServiceSnapshot.PrebuiltToolDraft
                || change.after() instanceof McpServiceSnapshot.PrebuiltToolDraft) {
            McpServiceSnapshot.PrebuiltToolDraft before =
                    change.before() instanceof McpServiceSnapshot.PrebuiltToolDraft item ? item : null;
            McpServiceSnapshot.PrebuiltToolDraft after =
                    change.after() instanceof McpServiceSnapshot.PrebuiltToolDraft item ? item : null;
            McpServiceSnapshot.PrebuiltToolDraft current = after != null ? after : before;
            vo.setObjectName(current.toolType() == null ? null : current.toolType().getToolName());
            vo.setBefore(before == null ? null : prebuiltToolMap(before));
            vo.setAfter(after == null ? null : prebuiltToolMap(after));
            McpPrebuiltToolConfig record = current.toolType() == null ? null
                    : prebuiltByType.get(current.toolType().name());
            if (record != null) {
                audit(vo, record);
            }
            return;
        }
        McpServiceSnapshot.CustomToolDraft before = (McpServiceSnapshot.CustomToolDraft) change.before();
        McpServiceSnapshot.CustomToolDraft after = (McpServiceSnapshot.CustomToolDraft) change.after();
        McpServiceSnapshot.CustomToolDraft current = after != null ? after : before;
        vo.setObjectName(current.name());
        vo.setBefore(before == null ? null : customToolMap(before, names.before()));
        vo.setAfter(after == null ? null : customToolMap(after, names.after()));
        McpCustomTool record = customByName.get(current.name());
        if (record != null) {
            audit(vo, record);
        }
    }

    private void describePrompt(DetectedChange change, McpServiceChangeVO vo, Map<String, McpPrompt> promptByName) {
        McpServiceSnapshot.PromptDraft before = (McpServiceSnapshot.PromptDraft) change.before();
        McpServiceSnapshot.PromptDraft after = (McpServiceSnapshot.PromptDraft) change.after();
        McpServiceSnapshot.PromptDraft current = after != null ? after : before;
        vo.setObjectName(current.name());
        vo.setBefore(before == null ? null : promptMap(before));
        vo.setAfter(after == null ? null : promptMap(after));
        McpPrompt record = promptByName.get(current.name());
        if (record != null) {
            audit(vo, record);
        }
    }

    private void describeMetric(DetectedChange change, McpServiceChangeVO vo, ChangesNames names,
                                Map<String, Metric> metricById) {
        McpServiceSnapshot.MetricDraft before = (McpServiceSnapshot.MetricDraft) change.before();
        McpServiceSnapshot.MetricDraft after = (McpServiceSnapshot.MetricDraft) change.after();
        McpServiceSnapshot.MetricDraft current = after != null ? after : before;
        vo.setObjectName(McpServiceReleaseChanges.metricLabel(current));
        vo.setBefore(before == null ? null : metricMap(before, names.before()));
        vo.setAfter(after == null ? null : metricMap(after, names.after()));
        Metric record = metricById.get(current.metricId());
        if (record != null) {
            audit(vo, record);
        }
    }

    private void describeTableRelation(DetectedChange change, McpServiceChangeVO vo, ChangesNames names,
                                       Map<String, TableRelationPO> relationById) {
        McpServiceSnapshot.TableRelationDraft before = (McpServiceSnapshot.TableRelationDraft) change.before();
        McpServiceSnapshot.TableRelationDraft after = (McpServiceSnapshot.TableRelationDraft) change.after();
        McpServiceSnapshot.TableRelationDraft current = after != null ? after : before;
        vo.setObjectName(McpServiceReleaseChanges.relationLabel(current));
        vo.setBefore(before == null ? null : relationMap(before, names.before()));
        vo.setAfter(after == null ? null : relationMap(after, names.after()));
        TableRelationPO record = current.tableRelationId() == null ? null : relationById.get(current.tableRelationId());
        if (record != null) {
            audit(vo, record);
        }
    }

    private void describeConcept(DetectedChange change, McpServiceChangeVO vo, ChangesNames names,
                                 Map<String, ConceptPO> conceptById) {
        ConceptState before = (ConceptState) change.before();
        ConceptState after = (ConceptState) change.after();
        ConceptState current = after != null ? after : before;
        vo.setObjectName(McpServiceReleaseChanges.conceptLabel(current.node()));
        vo.setBefore(before == null ? null : conceptMap(before, names.before()));
        vo.setAfter(after == null ? null : conceptMap(after, names.after()));
        ConceptPO record = current.node().id() == null ? null : conceptById.get(current.node().id());
        if (record != null) {
            audit(vo, record);
        }
    }

    private void describeConceptRelation(DetectedChange change, McpServiceChangeVO vo, ChangesNames names,
                                         Map<String, ConceptRelationPO> conceptRelationById) {
        OntologyGraph.Edge before = (OntologyGraph.Edge) change.before();
        OntologyGraph.Edge after = (OntologyGraph.Edge) change.after();
        OntologyGraph.Edge current = after != null ? after : before;
        ReferenceNames currentNames = after != null ? names.after() : names.before();
        String from = currentNames.concept(current.fromConceptId());
        String to = currentNames.concept(current.toConceptId());
        vo.setObjectName(current.name() == null || current.name().isBlank() ? text(from) + " → " + text(to) : current.name());
        vo.setBefore(before == null ? null : edgeMap(before, names.before()));
        vo.setAfter(after == null ? null : edgeMap(after, names.after()));
        ConceptRelationPO record = current.id() == null ? null : conceptRelationById.get(current.id());
        if (record != null) {
            audit(vo, record);
        }
    }

    private Map<String, BasePO> resolveTableAudits(List<DetectedChange> changes) {
        Set<String> subjectRefs = new LinkedHashSet<>();
        Set<String> dataSourceRefs = new LinkedHashSet<>();
        for (DetectedChange change : changes) {
            if (change.objectType() == McpChangeObjectType.DATA_SCOPE
                    && change.action() == McpChangeAction.ADDED
                    && change.after() instanceof ScopeTableChange tableChange) {
                if (tableChange.scopeType() == McpDataScopeType.SUBJECT) {
                    add(subjectRefs, tableChange.referenceId());
                } else if (tableChange.scopeType() == McpDataScopeType.DATA_SOURCE) {
                    add(dataSourceRefs, tableChange.referenceId());
                }
            }
        }
        Map<String, BasePO> audits = new HashMap<>();
        if (!subjectRefs.isEmpty()) {
            List<SubjectTablePO> links = subjectTableDAO.findBySubjectIdIn(subjectRefs);
            Set<String> tableIds = links.stream().map(SubjectTablePO::getTableId)
                    .filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
            Map<String, TableInfoPO> tables = tableIds.isEmpty() ? Map.of()
                    : tableInfoDAO.findAllById(tableIds).stream()
                        .filter(po -> po.getId() != null)
                        .collect(Collectors.toMap(TableInfoPO::getId, Function.identity(), (a, b) -> a));
            for (SubjectTablePO link : links) {
                TableInfoPO table = tables.get(link.getTableId());
                if (table != null) {
                    audits.putIfAbsent(tableAuditKey(McpDataScopeType.SUBJECT, link.getSubjectId(),
                        table.getDataSourceId(), table.getSchema(), table.getName()), link);
                }
            }
        }
        if (!dataSourceRefs.isEmpty()) {
            for (TableInfoPO table : tableInfoDAO.findAllByDataSourceIdIn(dataSourceRefs)) {
                if (table != null) {
                    audits.putIfAbsent(tableAuditKey(McpDataScopeType.DATA_SOURCE, table.getDataSourceId(),
                        table.getDataSourceId(), table.getSchema(), table.getName()), table);
                }
            }
        }
        return audits;
    }

    private Map<String, TableRelationPO> loadRelationAudits(List<DetectedChange> changes) {
        Set<String> ids = new LinkedHashSet<>();
        for (DetectedChange change : changes) {
            if (change.objectType() == McpChangeObjectType.TABLE_RELATION
                    && change.after() instanceof McpServiceSnapshot.TableRelationDraft relation
                    && relation.tableRelationId() != null) {
                ids.add(relation.tableRelationId());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        return tableRelationDAO.findAllById(ids).stream()
                .filter(po -> po.getId() != null)
                .collect(Collectors.toMap(TableRelationPO::getId, Function.identity(), (a, b) -> a));
    }

    private Map<String, ConceptPO> loadConceptAudits(List<DetectedChange> changes) {
        Set<String> ids = new LinkedHashSet<>();
        for (DetectedChange change : changes) {
            if (change.objectType() == McpChangeObjectType.CONCEPT
                    && change.after() instanceof ConceptState state
                    && state.node().id() != null) {
                ids.add(state.node().id());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        return conceptDAO.findAllById(ids).stream()
                .filter(po -> po.getId() != null)
                .collect(Collectors.toMap(ConceptPO::getId, Function.identity(), (a, b) -> a));
    }

    private Map<String, ConceptRelationPO> loadConceptRelationAudits(List<DetectedChange> changes) {
        Set<String> ids = new LinkedHashSet<>();
        for (DetectedChange change : changes) {
            if (change.objectType() == McpChangeObjectType.CONCEPT_RELATION
                    && change.after() instanceof OntologyGraph.Edge edge
                    && edge.id() != null) {
                ids.add(edge.id());
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        return conceptRelationDAO.findAllById(ids).stream()
                .filter(po -> po.getId() != null)
                .collect(Collectors.toMap(ConceptRelationPO::getId, Function.identity(), (a, b) -> a));
    }

    /**
     * Resolves referenced names once, as seen from each side of the diff: the published snapshot keeps the names
     * stored in it, while the draft uses the current names. Subject, data source and table names exist only in
     * the database, so both sides share the current names for them.
     */
    private ChangesNames resolveNames(McpServiceSnapshot.SnapshotContent previous,
                                      McpServiceSnapshot.SnapshotContent next) {
        Set<String> subjectIds = new LinkedHashSet<>();
        Set<String> dataSourceIds = new LinkedHashSet<>();
        Set<String> tableIds = new LinkedHashSet<>();
        for (McpServiceSnapshot.SnapshotContent content : contents(previous, next)) {
            for (McpServiceSnapshot.DataScopeDraft scope : items(content.getDataScopes())) {
                if (scope == null) {
                    continue;
                }
                if (scope.scopeType() == McpDataScopeType.SUBJECT) {
                    add(subjectIds, scope.referenceId());
                } else if (scope.scopeType() == McpDataScopeType.DATA_SOURCE) {
                    add(dataSourceIds, scope.referenceId());
                }
                for (McpResolvedTable table : items(scope.resolvedTables())) {
                    if (table != null) {
                        add(dataSourceIds, table.dataSourceId());
                    }
                }
            }
            for (McpServiceSnapshot.CustomToolDraft tool : items(content.getCustomTools())) {
                if (tool != null && tool.config() instanceof ToolConfig.ParamSqlConfig config) {
                    add(dataSourceIds, config.getDataSourceId());
                }
            }
            for (McpServiceSnapshot.MetricDraft metric : items(content.getMetrics())) {
                if (metric != null) {
                    add(subjectIds, metric.subjectId());
                    add(dataSourceIds, metric.dataSourceId());
                }
            }
            for (McpServiceSnapshot.TableRelationDraft relation : items(content.getRelations())) {
                if (relation != null) {
                    add(subjectIds, relation.subjectId());
                    add(dataSourceIds, relation.factDataSourceId());
                    add(dataSourceIds, relation.dimensionDataSourceId());
                }
            }
            OntologyGraph graph = content.getOntology();
            for (OntologyGraph.Node node : graph.concepts()) {
                if (node != null) {
                    add(subjectIds, node.subjectId());
                    add(tableIds, node.tableId());
                }
            }
            for (OntologyGraph.Edge edge : graph.relations()) {
                if (edge != null) {
                    add(subjectIds, edge.subjectId());
                }
            }
            for (OntologyGraph.MetricTag tag : graph.metricTags()) {
                if (tag != null) {
                    add(subjectIds, tag.subjectId());
                }
            }
        }
        Map<String, String> subjectNames = subjectIds.isEmpty() ? Map.of()
                : subjectDAO.findAllById(subjectIds).stream()
                    .filter(po -> po.getId() != null && po.getName() != null)
                    .collect(Collectors.toMap(SubjectPO::getId, SubjectPO::getName, (a, b) -> a));
        Map<String, String> dataSourceNames = dataSourceIds.isEmpty() ? Map.of()
                : dataSourceDAO.findAllById(dataSourceIds).stream()
                    .filter(po -> po.getId() != null && po.getName() != null)
                    .collect(Collectors.toMap(DataSourcePO::getId, DataSourcePO::getName, (a, b) -> a));
        Map<String, String> tableNames = tableIds.isEmpty() ? Map.of()
                : tableInfoDAO.findAllById(tableIds).stream()
                    .filter(po -> po.getId() != null && po.getName() != null)
                    .collect(Collectors.toMap(TableInfoPO::getId,
                        po -> po.getSchema() == null || po.getSchema().isBlank()
                            ? po.getName() : po.getSchema() + "." + po.getName(), (a, b) -> a));
        return new ChangesNames(
                referenceNames(previous, subjectNames, dataSourceNames, tableNames),
                referenceNames(next, subjectNames, dataSourceNames, tableNames));
    }

    private static ReferenceNames referenceNames(McpServiceSnapshot.SnapshotContent content,
                                                 Map<String, String> subjectNames,
                                                 Map<String, String> dataSourceNames,
                                                 Map<String, String> tableNames) {
        Map<String, String> concepts = new LinkedHashMap<>();
        Map<String, String> metrics = new LinkedHashMap<>();
        Map<String, String> relations = new LinkedHashMap<>();
        if (content != null) {
            for (McpServiceSnapshot.MetricDraft metric : items(content.getMetrics())) {
                if (metric != null && metric.metricId() != null) {
                    metrics.putIfAbsent(metric.metricId(), McpServiceReleaseChanges.metricLabel(metric));
                }
            }
            for (McpServiceSnapshot.TableRelationDraft relation : items(content.getRelations())) {
                if (relation != null && relation.tableRelationId() != null) {
                    relations.putIfAbsent(relation.tableRelationId(),
                        McpServiceReleaseChanges.relationLabel(relation));
                }
            }
            for (OntologyGraph.Node node : content.getOntology().concepts()) {
                if (node != null && node.id() != null) {
                    concepts.putIfAbsent(node.id(), McpServiceReleaseChanges.conceptLabel(node));
                }
            }
        }
        return new ReferenceNames(subjectNames, dataSourceNames, tableNames, concepts, metrics, relations);
    }

    private static List<McpServiceSnapshot.SnapshotContent> contents(
            McpServiceSnapshot.SnapshotContent previous, McpServiceSnapshot.SnapshotContent next) {
        List<McpServiceSnapshot.SnapshotContent> contents = new ArrayList<>();
        if (previous != null) {
            contents.add(previous);
        }
        if (next != null) {
            contents.add(next);
        }
        return contents;
    }

    private static Map<String, Object> serviceInfoMap(McpServiceSnapshot.ServiceInfo info) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", info.getName());
        map.put("description", McpServiceReleaseChanges.publicDescription(info.getDescription()));
        map.put("code", info.getCode());
        return map;
    }

    private static String referenceName(McpDataScopeType scopeType, String referenceId, ReferenceNames names) {
        return scopeType == McpDataScopeType.SUBJECT ? names.subject(referenceId) : names.dataSource(referenceId);
    }

    private static Map<String, Object> dataScopeMap(McpServiceSnapshot.DataScopeDraft scope, ReferenceNames names) {
        Map<String, Object> map = new LinkedHashMap<>(JsonUtils.toMap(JsonUtils.toJson(scope)));
        map.remove("service_id");
        map.remove("reference_id");
        map.put("reference_name", referenceName(scope.scopeType(), scope.referenceId(), names));
        if (map.get("resolved_tables") instanceof List<?> resolved) {
            List<Map<String, Object>> tables = new ArrayList<>();
            for (Object entry : resolved) {
                if (entry instanceof Map<?, ?> item) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("data_source_name", names.dataSource(item.get("data_source_id") instanceof String id ? id : null));
                    row.put("schema", item.get("schema"));
                    row.put("table_name", item.get("table_name"));
                    tables.add(row);
                }
            }
            map.put("resolved_tables", tables);
        }
        return map;
    }

    private static Map<String, Object> tableMap(McpResolvedTable table, ReferenceNames names) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("data_source_name", names.dataSource(table.dataSourceId()));
        map.put("schema", table.schema());
        map.put("table_name", table.tableName());
        return map;
    }

    private static Map<String, Object> prebuiltToolMap(McpServiceSnapshot.PrebuiltToolDraft tool) {
        Map<String, Object> map = new LinkedHashMap<>(JsonUtils.toMap(JsonUtils.toJson(tool)));
        map.remove("service_id");
        return map;
    }

    private static Map<String, Object> customToolMap(McpServiceSnapshot.CustomToolDraft tool, ReferenceNames names) {
        Map<String, Object> map = new LinkedHashMap<>(JsonUtils.toMap(JsonUtils.toJson(tool)));
        map.remove("service_id");
        if (map.get("config") instanceof Map<?, ?> config) {
            Map<String, Object> normalized = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : config.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if ("data_source_id".equals(key)) {
                    normalized.put("data_source_name", names.dataSource(entry.getValue() instanceof String id ? id : null));
                } else {
                    normalized.put(key, entry.getValue());
                }
            }
            map.put("config", normalized);
        }
        return map;
    }

    private static Map<String, Object> promptMap(McpServiceSnapshot.PromptDraft prompt) {
        Map<String, Object> map = new LinkedHashMap<>(JsonUtils.toMap(JsonUtils.toJson(prompt)));
        map.remove("service_id");
        return map;
    }

    private static Map<String, Object> metricMap(McpServiceSnapshot.MetricDraft metric, ReferenceNames names) {
        Map<String, Object> map = new LinkedHashMap<>(JsonUtils.toMap(JsonUtils.toJson(metric)));
        map.remove("metric_id");
        map.remove("subject_id");
        map.put("subject_name", names.subject(metric.subjectId()));
        map.remove("data_source_id");
        map.put("data_source_name", names.dataSource(metric.dataSourceId()));
        return map;
    }

    private static Map<String, Object> relationMap(McpServiceSnapshot.TableRelationDraft relation, ReferenceNames names) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("subject_name", names.subject(relation.subjectId()));
        map.put("fact_data_source_name", names.dataSource(relation.factDataSourceId()));
        map.put("fact_schema", relation.factSchema());
        map.put("fact_table_name", relation.factTableName());
        map.put("fact_column", relation.factColumn());
        map.put("dimension_data_source_name", names.dataSource(relation.dimensionDataSourceId()));
        map.put("dimension_schema", relation.dimensionSchema());
        map.put("dimension_table_name", relation.dimensionTableName());
        map.put("dimension_column", relation.dimensionColumn());
        map.put("cardinality", relation.cardinality());
        map.put("owner", relation.owner());
        map.put("revision", relation.revision());
        map.put("fact_key_unique", relation.factKeyUnique());
        map.put("dimension_key_unique", relation.dimensionKeyUnique());
        return map;
    }

    private static Map<String, Object> conceptMap(ConceptState state, ReferenceNames names) {
        OntologyGraph.Node node = state.node();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("subject_name", names.subject(node.subjectId()));
        map.put("code", node.code());
        map.put("name", node.name());
        map.put("definition", node.definition());
        map.put("synonyms", items(node.synonyms()));
        map.put("table_name", names.table(node.tableId()));
        map.put("primary_key_column", node.primaryKeyColumn());
        map.put("display_column", node.displayColumn());
        map.put("metric_tags", state.metricIds().stream().map(names::metric)
                .filter(Objects::nonNull).distinct().sorted().toList());
        return map;
    }

    private static Map<String, Object> edgeMap(OntologyGraph.Edge edge, ReferenceNames names) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("subject_name", names.subject(edge.subjectId()));
        map.put("name", edge.name());
        map.put("from_concept", names.concept(edge.fromConceptId()));
        map.put("to_concept", names.concept(edge.toConceptId()));
        map.put("cardinality", edge.cardinality() == null ? null : edge.cardinality().name());
        map.put("definition", edge.definition());
        map.put("table_relation", names.relation(edge.tableRelationId()));
        return map;
    }

    private static void audit(McpServiceChangeVO vo, BasePO record) {
        audit(vo, record.getCreatedBy(), record.getCreatedAt(), record.getUpdatedBy(), record.getUpdatedAt());
    }

    private static void audit(McpServiceChangeVO vo, BaseResource record) {
        audit(vo, record.getCreatedBy(), record.getCreatedAt(), record.getUpdatedBy(), record.getUpdatedAt());
    }

    private static void audit(McpServiceChangeVO vo, String createdBy, Instant createdAt,
                              String updatedBy, Instant updatedAt) {
        if (vo.getAction() == McpChangeAction.DELETED) {
            return;
        }
        if (vo.getAction() == McpChangeAction.ADDED) {
            vo.setModifiedBy(createdBy);
            vo.setModifiedAt(createdAt);
        } else {
            vo.setModifiedBy(updatedBy);
            vo.setModifiedAt(updatedAt);
        }
    }

    private static String scopeKey(McpDataScopeType scopeType, String referenceId) {
        return scopeType + "\u0000" + referenceId;
    }

    private static String tableAuditKey(McpDataScopeType scopeType, String referenceId, McpResolvedTable table) {
        return tableAuditKey(scopeType, referenceId, table.dataSourceId(), table.schema(), table.tableName());
    }

    private static String tableAuditKey(McpDataScopeType scopeType, String referenceId, String dataSourceId,
                                        String schema, String tableName) {
        return scopeKey(scopeType, referenceId) + "\u0000" + dataSourceId + "\u0000" + schema + "\u0000" + tableName;
    }

    private static <T> Map<String, T> index(List<T> values, Function<T, String> key) {
        Map<String, T> map = new LinkedHashMap<>();
        for (T value : items(values)) {
            if (value != null) {
                String name = key.apply(value);
                if (name != null) {
                    map.putIfAbsent(name, value);
                }
            }
        }
        return map;
    }

    private static void add(Set<String> values, String value) {
        if (value != null) {
            values.add(value);
        }
    }

    private static <T> List<T> items(List<T> values) {
        return values == null ? List.of() : values;
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private record LoadedDraft(McpServiceSnapshot.SnapshotContent content,
                               List<McpServiceDataScope> scopes,
                               List<McpPrebuiltToolConfig> prebuiltTools,
                               List<McpCustomTool> customTools,
                               List<McpPrompt> prompts,
                               List<Metric> metrics) {
    }

    private record ReferenceNames(Map<String, String> subjects, Map<String, String> dataSources,
                                  Map<String, String> tables, Map<String, String> concepts,
                                  Map<String, String> metrics, Map<String, String> relations) {

        String subject(String id) {
            return lookup(subjects, id);
        }

        String dataSource(String id) {
            return lookup(dataSources, id);
        }

        String table(String id) {
            return lookup(tables, id);
        }

        String concept(String id) {
            return lookup(concepts, id);
        }

        String metric(String id) {
            return lookup(metrics, id);
        }

        String relation(String id) {
            return id == null ? null : relations.get(id);
        }

        private static String lookup(Map<String, String> names, String id) {
            return id == null ? null : names.getOrDefault(id, id);
        }
    }

    /** Names each side of a diff resolves through: the published snapshot's names before, the draft's after. */
    private record ChangesNames(ReferenceNames before, ReferenceNames after) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public McpServiceSnapshot rollback(String serviceId, Integer targetVersionNumber,
                                       String targetSnapshotId, String releaseNote) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireMcpService(servicePO, Permission.EDIT);

        McpServiceSnapshotPO targetSnapshotPO = findRollbackSnapshot(serviceId, targetVersionNumber, targetSnapshotId);

        McpServiceSnapshot targetSnapshot = McpServiceSnapshotMapper.toModel(targetSnapshotPO);
        McpServiceSnapshot.SnapshotContent content = targetSnapshot.getContent();
        if (content == null) {
            throw new DatiException(ErrorCode.MS_SERVICE_VERSION_NOT_FOUND,
                    "v" + targetVersionNumber + " of service " + serviceId + " has no content");
        }

        lockCurrentVersion(servicePO);

        // 1. 基础信息写回草稿
        McpServiceSnapshot.ServiceInfo info = content.getServiceInfo();
        if (info != null) {
            servicePO.setName(info.getName());
            servicePO.setDescription(info.getDescription());
            servicePO.setCode(info.getCode());
            mcpServiceDAO.save(servicePO);
        }

        // 2. 数据范围写回草稿（Draft → Model 重建，无 id，先删后存安全）
        dataScopeService.saveDataScope(serviceId,
                content.getDataScopes() == null ? List.of()
                        : content.getDataScopes().stream().map(McpServiceSnapshotMapper::toDataScope).toList());

        // 3. Tools 写回草稿
        toolService.replaceCustomTools(serviceId,
                content.getCustomTools() == null ? List.of()
                        : content.getCustomTools().stream().map(McpServiceSnapshotMapper::toCustomTool).toList());
        if (content.getPrebuiltTools() != null) {
            content.getPrebuiltTools().forEach(cfg -> {
                McpPrebuiltToolConfig tool = McpServiceSnapshotMapper.toPrebuiltTool(cfg);
                toolService.updatePrebuiltTool(serviceId, cfg.toolType(), tool.getConfig(), tool.isEnabled());
            });
        }

        // 4. Prompts 写回草稿
        promptService.replacePrompts(serviceId,
                content.getPrompts() == null ? List.of()
                        : content.getPrompts().stream().map(McpServiceSnapshotMapper::toPrompt).toList());

        // 5. 重新发布生成新快照 vN+1（保留回滚审计痕迹）
        // 不走 publish()：目标快照可能是空数据范围的历史版本，恢复该状态是合法操作（MS019 仅约束主动发布）
        String note = "Rollback to v" + targetVersionNumber
                + (releaseNote != null && !releaseNote.isBlank() ? ": " + releaseNote : "");
        return doPublish(servicePO, note, content);
    }

    private McpServiceSnapshotPO findRollbackSnapshot(String serviceId, Integer version, String snapshotId) {
        if (snapshotId != null) {
            return snapshotDAO.findByIdAndServiceIdAndVersionNumber(snapshotId, serviceId, version)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_VERSION_NOT_FOUND, "v" + version + " of service " + serviceId));
        }
        var matches = snapshotDAO.findTop2ByServiceIdAndVersionNumber(serviceId, version);
        if (matches.size() > 1) {
            throw new DatiException(ErrorCode.MS_SERVICE_VERSION_AMBIGUOUS, version);
        }
        if (matches.isEmpty()) {
            throw new DatiException(ErrorCode.MS_SERVICE_VERSION_NOT_FOUND, "v" + version + " of service " + serviceId);
        }
        return matches.getFirst();
    }

    private McpServiceSnapshot.SnapshotContent buildCurrentSnapshotContent(McpServicePO servicePO,
                                                                           List<McpServiceDataScope> scopes) {
        return loadDraft(servicePO, scopes).content();
    }

    private LoadedDraft loadDraft(McpServicePO servicePO) {
        return loadDraft(servicePO, dataScopeService.getDataScope(servicePO.getId()));
    }

    private LoadedDraft loadDraft(McpServicePO servicePO, List<McpServiceDataScope> scopes) {
        String serviceId = servicePO.getId();

        McpServiceSnapshot.ServiceInfo serviceInfo = new McpServiceSnapshot.ServiceInfo();
        serviceInfo.setId(servicePO.getId());
        serviceInfo.setName(servicePO.getName());
        serviceInfo.setDescription(servicePO.getDescription());
        serviceInfo.setCode(servicePO.getCode());

        List<McpServiceSnapshot.DataScopeDraft> dataScopes = scopes.stream()
                .map(McpServiceSnapshotMapper::toDataScopeDraft)
                .map(this::withResolvedTables)
                .toList();

        ToolsResult toolsResult = toolService.listTools(serviceId);
        List<McpPrebuiltToolConfig> prebuilt = toolsResult.prebuilt() != null ? toolsResult.prebuilt() : List.of();
        List<McpCustomTool> custom = toolsResult.custom() != null ? toolsResult.custom() : List.of();
        List<McpServiceSnapshot.PrebuiltToolDraft> prebuiltTools = prebuilt.stream()
                .map(McpServiceSnapshotMapper::toPrebuiltToolDraft).toList();
        List<McpServiceSnapshot.CustomToolDraft> customTools = custom.stream()
                .map(McpServiceSnapshotMapper::toCustomToolDraft).toList();

        List<McpPrompt> prompts = promptService.listPrompts(serviceId);
        List<McpServiceSnapshot.PromptDraft> promptDrafts = prompts.stream()
                .map(McpServiceSnapshotMapper::toPromptDraft)
                .toList();

        List<String> subjectIds = dataScopes.stream()
                .filter(scope -> scope.scopeType() == McpDataScopeType.SUBJECT)
                .map(McpServiceSnapshot.DataScopeDraft::referenceId)
                .distinct()
                .toList();
        List<Metric> metrics = metricService.getMetricsBySubjectIds(subjectIds);
        List<McpServiceSnapshot.MetricDraft> metricDrafts = metrics.stream()
                .map(McpServiceSnapshotMapper::toMetricDraft)
                .sorted((a, b) -> a.code().compareTo(b.code()))
                .toList();

        List<McpServiceDataScope> publishedScopeItems = dataScopes.stream()
                .map(McpServiceSnapshotMapper::toDataScope)
                .toList();
        List<McpServiceSnapshot.TableRelationDraft> relations =
                relationSnapshotService.buildRelationDrafts(subjectIds, publishedScopeItems);

        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        content.setServiceInfo(serviceInfo);
        content.setDataScopes(dataScopes);
        content.setPrebuiltTools(prebuiltTools);
        content.setCustomTools(customTools);
        content.setPrompts(promptDrafts);
        content.setMetrics(metricDrafts);
        content.setRelations(relations);
        content.setOntology(ontology.buildSnapshot(subjectIds));
        return new LoadedDraft(content, scopes, prebuilt, custom, prompts, metrics);
    }

    private McpServiceSnapshot.DataScopeDraft withResolvedTables(McpServiceSnapshot.DataScopeDraft draft) {
        if (draft.accessMode() == McpDataScopeAccessMode.SCHEMA_SCOPE) {
            return draft.withResolvedTables(List.of());
        }

        List<TableInfoPO> tables;
        if (draft.scopeType() == McpDataScopeType.DATA_SOURCE) {
            tables = tableInfoDAO.findByDataSourceId(draft.referenceId());
        } else if (draft.scopeType() == McpDataScopeType.SUBJECT) {
            tables = subjectTableDAO.findTablesBySubjectId(draft.referenceId(), Pageable.unpaged()).getContent();
        } else {
            tables = List.of();
        }

        List<McpResolvedTable> resolved = tables.stream()
                .map(t -> new McpResolvedTable(t.getDataSourceId(), t.getSchema(), t.getName()))
                .distinct()
                .sorted((a, b) -> {
                    int byDataSource = a.dataSourceId().compareTo(b.dataSourceId());
                    if (byDataSource != 0) return byDataSource;
                    int bySchema = String.valueOf(a.schema()).compareTo(String.valueOf(b.schema()));
                    if (bySchema != 0) return bySchema;
                    return a.tableName().compareTo(b.tableName());
                })
                .toList();
        return draft.withResolvedTables(resolved);
    }

}
