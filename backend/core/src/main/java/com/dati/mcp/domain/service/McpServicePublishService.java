package com.dati.mcp.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpPrebuiltToolConfig;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.repository.po.McpServiceSnapshotPO;
import com.dati.mcp.server.pojo.McpServiceDiffVO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.OntologyGraphService;
import com.dati.semantic.domain.service.SubjectPublishGate;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class McpServicePublishService {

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
                                     EntityManager persistence) {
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
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public McpServiceSnapshot publish(String serviceId, String releaseNote) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireCurrentUser(ResourceType.MCP_SERVICE, serviceId, Permission.EDIT, servicePO.getCreatedBy());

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
     * {@code warnings} never stop publish: the subject gate's warnings, and enabled write tools, which let the
     * service's MCP clients change platform metadata. {@code draftVersion} identifies the content publish would
     * freeze and changes with any edit of it.
     */
    public record PublishPreview(List<SubjectPublishGate.Issue> blockers, List<SubjectPublishGate.Issue> warnings,
                                 String draftVersion) {}

    /** Previews publishing the service's draft; requires VIEW on the service and on every scope it references. */
    public PublishPreview previewPublish(String serviceId) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireCurrentUser(ResourceType.MCP_SERVICE, serviceId, Permission.VIEW, servicePO.getCreatedBy());
        List<McpServiceDataScope> scopes = dataScopeService.getDataScope(serviceId);
        dataScopeService.validateScopePermission(scopes);
        var candidate = buildCurrentSnapshotContent(servicePO, scopes);
        String draftVersion = HashUtils.sha256Hex(JsonUtils.toJson(candidate));
        List<SubjectPublishGate.Issue> warnings = new ArrayList<>();
        List<String> writeTools = candidate.getPrebuiltTools().stream()
                .filter(tool -> tool.enabled() && tool.toolType().isGovernanceOnly())
                .map(tool -> tool.toolType().getToolName())
                .toList();
        if (!writeTools.isEmpty()) {
            warnings.add(new SubjectPublishGate.Issue("WRITE_TOOLS_ENABLED", serviceId, "Write tools are enabled ("
                + String.join(", ", writeTools) + "): MCP clients of this service can change platform metadata"));
        }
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

        Integer maxVersion = snapshotDAO.findMaxVersionNumberByServiceId(serviceId);
        int nextVersion = (maxVersion == null ? 0 : maxVersion) + 1;

        McpServiceSnapshot snapshot = new McpServiceSnapshot();
        snapshot.setServiceId(serviceId);
        snapshot.setVersionNumber(nextVersion);
        snapshot.setReleaseNote(releaseNote != null ? releaseNote.trim() : null);
        snapshot.setContent(content);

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

    @Transactional
    public void disable(String serviceId) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireCurrentUser(ResourceType.MCP_SERVICE, serviceId, Permission.EDIT, servicePO.getCreatedBy());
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
        permissionService.requireCurrentUser(ResourceType.MCP_SERVICE, serviceId, Permission.EDIT, servicePO.getCreatedBy());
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
        permissionService.requireCurrentUser(ResourceType.MCP_SERVICE, serviceId, Permission.VIEW, servicePO.getCreatedBy());
        return snapshotDAO.findAllByServiceIdOrderByVersionNumberDesc(serviceId).stream()
                .map(McpServiceSnapshotMapper::toModel)
                .collect(Collectors.toList());
    }

    public McpServiceDiffVO getDiff(String serviceId) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireCurrentUser(ResourceType.MCP_SERVICE, serviceId, Permission.VIEW, servicePO.getCreatedBy());

        McpServiceDiffVO diff = new McpServiceDiffVO();
        diff.setActiveVersionNumber(servicePO.getActiveVersionNumber());

        if (servicePO.getActiveVersionId() == null) {
            diff.setHasChanges(true);
            diff.getModifiedComponents().add("INITIAL_RELEASE");
            return diff;
        }

        McpServiceSnapshotPO activeSnapshotPO = snapshotDAO.findById(servicePO.getActiveVersionId())
                .orElse(null);

        if (activeSnapshotPO == null) {
            diff.setHasChanges(true);
            return diff;
        }

        McpServiceSnapshot activeSnapshot = McpServiceSnapshotMapper.toModel(activeSnapshotPO);
        McpServiceSnapshot.SnapshotContent activeContent = activeSnapshot.getContent();
        McpServiceSnapshot.SnapshotContent currentContent = buildCurrentSnapshotContent(servicePO);
        if (activeContent == null) {
            diff.setHasChanges(true);
            return diff;
        }
        boolean metricSubjectsVisible = canViewMetricSubjects(activeContent, currentContent);

        // 1. Basic Info Diff
        if (!Objects.equals(activeContent.getServiceInfo().getName(), currentContent.getServiceInfo().getName())
                || !Objects.equals(publicDescription(activeContent.getServiceInfo().getDescription()),
                    publicDescription(currentContent.getServiceInfo().getDescription()))) {
            diff.setBasicInfoChanged(true);
            diff.getModifiedComponents().add("BASIC_INFO");
        }

        // 2. Data Scope Diff（仅比较业务字段，忽略 id/审计字段）
        if (!Objects.equals(dataScopeKeys(activeContent.getDataScopes()), dataScopeKeys(currentContent.getDataScopes()))) {
            diff.setDataScopeChanged(true);
            diff.getModifiedComponents().add("DATA_SCOPE");
        }

        // 3. Custom Tools Diff
        Map<String, McpServiceSnapshot.CustomToolDraft> activeCustomTools = activeContent.getCustomTools() != null
                ? activeContent.getCustomTools().stream().collect(Collectors.toMap(McpServiceSnapshot.CustomToolDraft::name, Function.identity(), (a, b) -> a))
                : Map.of();
        Map<String, McpServiceSnapshot.CustomToolDraft> currentCustomTools = currentContent.getCustomTools() != null
                ? currentContent.getCustomTools().stream().collect(Collectors.toMap(McpServiceSnapshot.CustomToolDraft::name, Function.identity(), (a, b) -> a))
                : Map.of();

        List<String> addedTools = new ArrayList<>();
        List<String> modifiedTools = new ArrayList<>();
        List<String> deletedTools = new ArrayList<>();

        for (Map.Entry<String, McpServiceSnapshot.CustomToolDraft> entry : currentCustomTools.entrySet()) {
            if (!activeCustomTools.containsKey(entry.getKey())) {
                addedTools.add(entry.getKey());
            } else {
                if (!Objects.equals(customToolKey(activeCustomTools.get(entry.getKey())), customToolKey(entry.getValue()))) {
                    modifiedTools.add(entry.getKey());
                }
            }
        }
        for (String activeName : activeCustomTools.keySet()) {
            if (!currentCustomTools.containsKey(activeName)) {
                deletedTools.add(activeName);
            }
        }

        // Prebuilt tools check（仅比较业务字段，忽略 id/审计字段）
        List<McpServiceSnapshot.PrebuiltToolDraft> activePrebuilt = activeContent.getPrebuiltTools();
        List<McpServiceSnapshot.PrebuiltToolDraft> currentPrebuilt = currentContent.getPrebuiltTools();
        boolean prebuiltChanged = !Objects.equals(prebuiltKeys(activePrebuilt), prebuiltKeys(currentPrebuilt));
        if (prebuiltChanged) {
            // prebuilt 变更没有单独的增删改列表，将具体工具名并入 modified_tools
            modifiedTools.addAll(changedPrebuiltTypes(activePrebuilt, currentPrebuilt));
        }

        if (!addedTools.isEmpty() || !modifiedTools.isEmpty() || !deletedTools.isEmpty() || prebuiltChanged) {
            diff.setToolsChanged(true);
            diff.setAddedTools(addedTools);
            diff.setModifiedTools(modifiedTools);
            diff.setDeletedTools(deletedTools);
            diff.getModifiedComponents().add("TOOLS");
        }

        // 4. Metrics Diff. Metric details require visibility into both draft and previously published subjects.
        Map<String, McpServiceSnapshot.MetricDraft> activeMetrics =
            metricSubjectsVisible && activeContent.getMetrics() != null
                ? activeContent.getMetrics().stream().collect(Collectors.toMap(McpServiceSnapshot.MetricDraft::metricId, Function.identity(), (a, b) -> a))
                : Map.of();
        Map<String, McpServiceSnapshot.MetricDraft> currentMetrics =
            metricSubjectsVisible && currentContent.getMetrics() != null
                ? currentContent.getMetrics().stream().collect(Collectors.toMap(McpServiceSnapshot.MetricDraft::metricId, Function.identity(), (a, b) -> a))
                : Map.of();
        List<String> addedMetrics = new ArrayList<>();
        List<String> modifiedMetrics = new ArrayList<>();
        List<String> deletedMetrics = new ArrayList<>();
        for (Map.Entry<String, McpServiceSnapshot.MetricDraft> entry : currentMetrics.entrySet()) {
            if (!activeMetrics.containsKey(entry.getKey())) {
                addedMetrics.add(entry.getValue().code());
            } else if (!Objects.equals(metricKey(activeMetrics.get(entry.getKey())), metricKey(entry.getValue()))) {
                modifiedMetrics.add(entry.getValue().code());
            }
        }
        for (Map.Entry<String, McpServiceSnapshot.MetricDraft> entry : activeMetrics.entrySet()) {
            if (!currentMetrics.containsKey(entry.getKey())) {
                deletedMetrics.add(entry.getValue().code());
            }
        }
        if (!addedMetrics.isEmpty() || !modifiedMetrics.isEmpty() || !deletedMetrics.isEmpty()) {
            diff.setMetricsChanged(true);
            diff.setAddedMetrics(addedMetrics);
            diff.setModifiedMetrics(modifiedMetrics);
            diff.setDeletedMetrics(deletedMetrics);
            diff.getModifiedComponents().add("METRICS");
        }

        boolean relationsChanged = metricSubjectsVisible && !Objects.equals(relationKeys(activeContent.getRelations()), relationKeys(currentContent.getRelations()));
        if (relationsChanged) {
            diff.getModifiedComponents().add("TABLE_RELATIONS");
        }
        boolean ontologyChanged = metricSubjectsVisible && !activeContent.getOntology().equals(currentContent.getOntology());
        if (ontologyChanged) {
            diff.getModifiedComponents().add("ONTOLOGY");
        }

        // 5. Prompts Diff
        Map<String, McpServiceSnapshot.PromptDraft> activePrompts = activeContent.getPrompts() != null
                ? activeContent.getPrompts().stream().collect(Collectors.toMap(McpServiceSnapshot.PromptDraft::name, Function.identity(), (a, b) -> a))
                : Map.of();
        Map<String, McpServiceSnapshot.PromptDraft> currentPrompts = currentContent.getPrompts() != null
                ? currentContent.getPrompts().stream().collect(Collectors.toMap(McpServiceSnapshot.PromptDraft::name, Function.identity(), (a, b) -> a))
                : Map.of();

        List<String> addedPrompts = new ArrayList<>();
        List<String> modifiedPrompts = new ArrayList<>();
        List<String> deletedPrompts = new ArrayList<>();

        for (Map.Entry<String, McpServiceSnapshot.PromptDraft> entry : currentPrompts.entrySet()) {
            if (!activePrompts.containsKey(entry.getKey())) {
                addedPrompts.add(entry.getKey());
            } else {
                if (!Objects.equals(promptKey(activePrompts.get(entry.getKey())), promptKey(entry.getValue()))) {
                    modifiedPrompts.add(entry.getKey());
                }
            }
        }
        for (String activeName : activePrompts.keySet()) {
            if (!currentPrompts.containsKey(activeName)) {
                deletedPrompts.add(activeName);
            }
        }

        if (!addedPrompts.isEmpty() || !modifiedPrompts.isEmpty() || !deletedPrompts.isEmpty()) {
            diff.setPromptsChanged(true);
            diff.setAddedPrompts(addedPrompts);
            diff.setModifiedPrompts(modifiedPrompts);
            diff.setDeletedPrompts(deletedPrompts);
            diff.getModifiedComponents().add("PROMPTS");
        }

        boolean hasChanges = diff.isBasicInfoChanged() || diff.isDataScopeChanged() || diff.isToolsChanged()
                || diff.isMetricsChanged() || diff.isPromptsChanged() || relationsChanged || ontologyChanged;
        diff.setHasChanges(hasChanges);

        return diff;
    }

    /** Absent and blank descriptions have the same public representation. */
    private static String publicDescription(String description) {
        return description == null || description.isBlank() ? null : description;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public McpServiceSnapshot rollback(String serviceId, Integer targetVersionNumber,
                                       String targetSnapshotId, String releaseNote) {
        McpServicePO servicePO = mcpServiceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        permissionService.requireCurrentUser(ResourceType.MCP_SERVICE, serviceId, Permission.EDIT, servicePO.getCreatedBy());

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

    /**
     * 业务字段比较 key：diff 只关注配置内容差异。
     * 快照内容为 Draft（纯业务字段，无 id/审计字段），key 天然只含业务字段。
     */
    private List<String> dataScopeKeys(List<McpServiceSnapshot.DataScopeDraft> scopes) {
        return scopes == null ? List.of() : scopes.stream()
                .map(s -> s.scopeType() + "|" + s.referenceId() + "|" + s.accessMode()
                        + "|" + String.join(",", sortedSchemas(s.allowedSchemas()))
                        + "|" + resolvedTableKeys(s))
                .toList();
    }

    private String resolvedTableKeys(McpServiceSnapshot.DataScopeDraft scope) {
        return scope.resolvedTables().stream()
                .map(t -> t.dataSourceId() + "." + t.schema() + "." + t.tableName())
                .sorted()
                .collect(Collectors.joining(","));
    }

    private List<String> sortedSchemas(List<String> schemas) {
        return schemas == null ? List.of() : schemas.stream()
                .filter(Objects::nonNull)
                .sorted()
                .toList();
    }

    private List<String> prebuiltKeys(List<McpServiceSnapshot.PrebuiltToolDraft> tools) {
        return tools == null ? List.of() : tools.stream()
                .map(t -> t.toolType() + "|" + t.enabled() + "|" + JsonUtils.toJson(t.config()))
                .toList();
    }

    /** 返回配置发生变化的 prebuilt 工具名（toolType），用于 diff 明细展示 */
    private List<String> changedPrebuiltTypes(List<McpServiceSnapshot.PrebuiltToolDraft> active,
                                              List<McpServiceSnapshot.PrebuiltToolDraft> current) {
        List<String> changed = new ArrayList<>();
        List<String> activeKeys = prebuiltKeys(active);
        List<String> currentKeys = prebuiltKeys(current);
        int max = Math.max(activeKeys.size(), currentKeys.size());
        for (int i = 0; i < max; i++) {
            String a = i < activeKeys.size() ? activeKeys.get(i) : null;
            String c = i < currentKeys.size() ? currentKeys.get(i) : null;
            if (!Objects.equals(a, c)) {
                McpServiceSnapshot.PrebuiltToolDraft cfg = i < current.size() ? current.get(i) : (i < active.size() ? active.get(i) : null);
                if (cfg != null && cfg.toolType() != null) {
                    changed.add(cfg.toolType().name());
                }
            }
        }
        return changed;
    }

    private String customToolKey(McpServiceSnapshot.CustomToolDraft t) {
        return t.toolType() + "|" + t.name() + "|" + t.title() + "|" + t.description()
                + "|" + t.enabled() + "|" + JsonUtils.toJson(t.config());
    }

    private boolean canViewMetricSubjects(McpServiceSnapshot.SnapshotContent published,
                                          McpServiceSnapshot.SnapshotContent draft) {
        var subjectIds = Stream.of(published, draft)
            .map(McpServiceSnapshot.SnapshotContent::getDataScopes)
            .filter(Objects::nonNull)
            .flatMap(List::stream)
            .filter(scope -> scope.scopeType() == McpDataScopeType.SUBJECT)
            .map(McpServiceSnapshot.DataScopeDraft::referenceId)
            .distinct()
            .toList();
        for (String subjectId : subjectIds) {
            try {
                permissionService.requireSubject(subjectId, Permission.VIEW);
            } catch (DatiException e) {
                if (e.getCode() == ErrorCode.PERMISSION_DENIED || e.getCode() == ErrorCode.SM_SUBJECT_NOT_FOUND) {
                    return false;
                }
                throw e;
            }
        }
        return true;
    }

    private String metricKey(McpServiceSnapshot.MetricDraft metric) {
        return metric.code() + "|" + metric.name() + "|" + metric.description()
                + "|" + JsonUtils.toJson(metric.aliases()) + "|" + metric.owner()
                + "|" + metric.grain() + "|" + metric.timeField() + "|" + metric.timeZone()
                + "|" + JsonUtils.toJson(metric.allowedDimensions()) + "|" + JsonUtils.toJson(metric.dimensionMappings())
                + "|" + metric.measureExpression() + "|" + metric.factSchema() + "|" + metric.factTableName()
                + "|" + metric.sqlTemplate()
                + "|" + JsonUtils.toJson(metric.parameters()) + "|" + metric.timeout()
                + "|" + metric.maxRows() + "|" + metric.revision();
    }

    private String promptKey(McpServiceSnapshot.PromptDraft p) {
        return p.name() + "|" + p.description() + "|" + p.content()
                + "|" + JsonUtils.toJson(p.parameters()) + "|" + p.enabled();
    }

    private McpServiceSnapshot.SnapshotContent buildCurrentSnapshotContent(McpServicePO servicePO) {
        return buildCurrentSnapshotContent(servicePO, dataScopeService.getDataScope(servicePO.getId()));
    }

    private McpServiceSnapshot.SnapshotContent buildCurrentSnapshotContent(McpServicePO servicePO, List<McpServiceDataScope> scopes) {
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
        List<McpServiceSnapshot.PrebuiltToolDraft> prebuiltTools = toolsResult.prebuilt() != null
                ? toolsResult.prebuilt().stream().map(McpServiceSnapshotMapper::toPrebuiltToolDraft).toList()
                : List.of();
        List<McpServiceSnapshot.CustomToolDraft> customTools = toolsResult.custom() != null
                ? toolsResult.custom().stream().map(McpServiceSnapshotMapper::toCustomToolDraft).toList()
                : List.of();

        List<McpServiceSnapshot.PromptDraft> prompts = promptService.listPrompts(serviceId).stream()
                .map(McpServiceSnapshotMapper::toPromptDraft)
                .toList();

        List<String> subjectIds = dataScopes.stream()
                .filter(scope -> scope.scopeType() == McpDataScopeType.SUBJECT)
                .map(McpServiceSnapshot.DataScopeDraft::referenceId)
                .distinct()
                .toList();
        List<McpServiceSnapshot.MetricDraft> metrics = metricService.getMetricsBySubjectIds(subjectIds).stream()
                .map(McpServiceSnapshotMapper::toMetricDraft)
                .sorted((a, b) -> a.code().compareTo(b.code()))
                .toList();

        List<McpServiceDataScope> publishedScopeItems = dataScopes.stream()
                .map(McpServiceSnapshotMapper::toDataScope)
                .toList();
        List<McpServiceSnapshot.TableRelationDraft> relations = relationSnapshotService.buildRelationDrafts(subjectIds, publishedScopeItems);

        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        content.setServiceInfo(serviceInfo);
        content.setDataScopes(dataScopes);
        content.setPrebuiltTools(prebuiltTools);
        content.setCustomTools(customTools);
        content.setPrompts(prompts);
        content.setMetrics(metrics);
        content.setRelations(relations);
        content.setOntology(ontology.buildSnapshot(subjectIds));
        return content;
    }


    private List<String> relationKeys(List<McpServiceSnapshot.TableRelationDraft> relations) {
        return relations == null ? List.of() : relations.stream()
                .map(row -> row.factDataSourceId() + "." + row.factSchema() + "." + row.factTableName() + "." + row.factColumn()
                        + "->" + row.dimensionDataSourceId() + "." + row.dimensionSchema() + "." + row.dimensionTableName() + "." + row.dimensionColumn()
                        + "|" + row.cardinality() + "|" + row.owner() + "|" + row.revision())
                .sorted()
                .toList();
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
