package com.dati.mcp.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpQaResolutionEvidence;
import com.dati.mcp.domain.model.McpQaResolutionEvidence.ChangeEntry;
import com.dati.mcp.domain.model.McpQaResolutionEvidence.Verification;
import com.dati.mcp.domain.model.McpQaResolutionMode;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.mapper.McpServiceSnapshotMapper;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.repository.po.McpServiceSnapshotPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.service.OntologyService;
import com.dati.semantic.domain.service.SemanticRevisionRegistry;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ChangeFact;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.IndexSyncStatus;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ObjectType;
import com.dati.semantic.domain.service.TableRelationService;
import com.dati.semantic.domain.service.TermService;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.TermPO;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Triage and verified closure of MCP QA logs. Enforces MCP_SERVICE EDIT, per-row pessimistic locking with
 * expected status + updated_at concurrency checks, a pessimistic lock on the service row while verifying published
 * facts, server-verified change facts (before != after), live index sync confirmation, published-snapshot scope
 * checks, and dual-snapshot binding (first snapshot introducing the fix + active online verified snapshot).
 */
@Service
public class McpQaLogTriageService {

    private static final int REASON_LIMIT = 512;

    public record ChangeRef(
            @JsonProperty("object_type") ObjectType objectType,
            @JsonProperty("object_id") String objectId,
            @JsonProperty("after_ref") String afterRef
    ) {
        public ChangeRef(ObjectType objectType, String objectId) {
            this(objectType, objectId, null);
        }
    }

    public record TriageItem(
            @JsonProperty("log_id") String logId,
            @JsonProperty("expected_status") McpQaTriageStatus expectedStatus,
            @JsonProperty("expected_updated_at") Instant expectedUpdatedAt,
            @JsonProperty("target_status") McpQaTriageStatus targetStatus,
            String reason,
            List<ChangeRef> changes,
            @JsonProperty("verified_snapshot_id") String verifiedSnapshotId,
            @JsonProperty("check_entry") String checkEntry
    ) {}

    public record FailedItem(
            @JsonProperty("log_id") String logId,
            String code,
            String message
    ) {}

    public record BatchResult(List<McpQaLogPO> updated, List<FailedItem> failed) {}

    private final McpQaLogDAO qaLogDAO;
    private final McpServiceDAO serviceDAO;
    private final McpServiceSnapshotDAO snapshotDAO;
    private final PermissionService permissionService;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnInfoDAO columnInfoDAO;
    private final ColumnValueDAO columnValueDAO;
    private final TermDAO termDAO;
    private final DataSourceDAO dataSourceDAO;
    private final SemanticRevisionRegistry revisionRegistry;
    private final TransactionTemplate perRowTx;
    private final EntityManager persistence;

    public McpQaLogTriageService(
            McpQaLogDAO qaLogDAO,
            McpServiceDAO serviceDAO,
            McpServiceSnapshotDAO snapshotDAO,
            PermissionService permissionService,
            TableInfoDAO tableInfoDAO,
            ColumnInfoDAO columnInfoDAO,
            ColumnValueDAO columnValueDAO,
            TermDAO termDAO,
            DataSourceDAO dataSourceDAO,
            SemanticRevisionRegistry revisionRegistry,
            PlatformTransactionManager txManager) {
        this(qaLogDAO, serviceDAO, snapshotDAO, permissionService, tableInfoDAO, columnInfoDAO,
                columnValueDAO, termDAO, dataSourceDAO, revisionRegistry, txManager, null);
    }

    @Autowired
    public McpQaLogTriageService(
            McpQaLogDAO qaLogDAO,
            McpServiceDAO serviceDAO,
            McpServiceSnapshotDAO snapshotDAO,
            PermissionService permissionService,
            TableInfoDAO tableInfoDAO,
            ColumnInfoDAO columnInfoDAO,
            ColumnValueDAO columnValueDAO,
            TermDAO termDAO,
            DataSourceDAO dataSourceDAO,
            SemanticRevisionRegistry revisionRegistry,
            PlatformTransactionManager txManager,
            EntityManager persistence) {
        this.qaLogDAO = qaLogDAO;
        this.serviceDAO = serviceDAO;
        this.snapshotDAO = snapshotDAO;
        this.permissionService = permissionService;
        this.tableInfoDAO = tableInfoDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.columnValueDAO = columnValueDAO;
        this.termDAO = termDAO;
        this.dataSourceDAO = dataSourceDAO;
        this.revisionRegistry = revisionRegistry;
        this.perRowTx = new TransactionTemplate(txManager);
        this.perRowTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.persistence = persistence;
    }

    /**
     * Applies triage transitions item by item in isolated row-locked transactions so a single conflict or
     * verification failure never corrupts valid sibling items and every failure stays traceable.
     */
    public BatchResult triageBatch(String serviceId, List<TriageItem> items) {
        permissionService.requireMcpService(serviceId, Permission.EDIT);
        serviceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        if (items == null || items.isEmpty()) {
            return new BatchResult(List.of(), List.of());
        }
        String actor = RequestContext.currentUserId();
        List<McpQaLogPO> updated = new ArrayList<>();
        List<FailedItem> failed = new ArrayList<>();

        for (TriageItem item : items) {
            String logId = item == null ? null : item.logId();
            try {
                McpQaLogPO saved = perRowTx.execute(status -> applyOne(serviceId, item, actor));
                if (saved != null) {
                    updated.add(saved);
                }
            } catch (DatiException e) {
                failed.add(new FailedItem(logId, e.getCode().name(), e.getMessage()));
            }
        }
        return new BatchResult(List.copyOf(updated), List.copyOf(failed));
    }

    /**
     * Applies a single triage transition inside the caller's existing transaction (for example, inside
     * {@code AssistantProposalService.decide} which already holds the pessimistic lock on the QA log row).
     */
    public McpQaLogPO triageOneInCurrentTx(String serviceId, TriageItem item) {
        permissionService.requireMcpService(serviceId, Permission.EDIT);
        serviceDAO.findById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        return applyOne(serviceId, item, RequestContext.currentUserId());
    }

    private McpQaLogPO applyOne(String serviceId, TriageItem item, String actor) {
        if (item == null || item.logId() == null || item.logId().isBlank() || item.targetStatus() == null) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "log_id and target_status are required");
        }
        if (item.expectedStatus() == null || item.expectedUpdatedAt() == null) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "expected_status and expected_updated_at are required for every triage item");
        }
        if (item.targetStatus() == McpQaTriageStatus.NONE || item.targetStatus() == McpQaTriageStatus.WITHDRAWN) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "cannot transition to " + item.targetStatus());
        }

        McpQaLogPO row = qaLogDAO.lockById(item.logId())
                .orElseThrow(() -> new DatiException(ErrorCode.NOT_FOUND));
        if (persistence != null && persistence.contains(row)) {
            try {
                persistence.refresh(row, LockModeType.PESSIMISTIC_WRITE);
            } catch (EntityNotFoundException e) {
                throw new DatiException(ErrorCode.NOT_FOUND);
            }
        }
        if (!serviceId.equals(row.getServiceId())) {
            throw new DatiException(ErrorCode.NOT_FOUND);
        }

        if (row.getTriageStatus() != item.expectedStatus()) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
        }
        if (row.getUpdatedAt() == null || !row.getUpdatedAt().equals(item.expectedUpdatedAt())) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
        }

        Instant now = Instant.now();
        switch (item.targetStatus()) {
            case OPEN -> {
                row.setTriageStatus(McpQaTriageStatus.OPEN);
                row.setResolutionMode(null);
                row.setResolvedInVersion(null);
                row.setVerifiedInVersion(null);
                row.setTriageReason(null);
                row.setResolutionEvidence(null);
                row.setTriagedBy(actor);
                row.setTriagedAt(now);
            }
            case IGNORED -> {
                String reason = item.reason() == null ? "" : item.reason().strip();
                if (reason.isEmpty()) {
                    throw new DatiException(ErrorCode.INVALID_PARAMETER, "reason is required when ignoring a QA log");
                }
                row.setTriageStatus(McpQaTriageStatus.IGNORED);
                row.setResolutionMode(null);
                row.setResolvedInVersion(null);
                row.setVerifiedInVersion(null);
                row.setTriageReason(truncate(reason, REASON_LIMIT));
                row.setResolutionEvidence(null);
                row.setTriagedBy(actor);
                row.setTriagedAt(now);
            }
            case RESOLVED -> resolveRow(serviceId, row, item, actor, now);
            default -> throw new DatiException(ErrorCode.INVALID_PARAMETER, "unsupported target status");
        }
        return qaLogDAO.saveAndFlush(row);
    }

    private void resolveRow(String serviceId, McpQaLogPO row, TriageItem item, String actor, Instant now) {
        List<ChangeRef> refs = item.changes();
        if (refs == null || refs.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "RESOLVED requires at least one verified metadata or snapshot change; use IGNORED with reason if no change is needed");
        }
        String checkEntry = item.checkEntry() == null ? "" : item.checkEntry().strip();
        if (checkEntry.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "check_entry is required when resolving a QA log");
        }
        for (ChangeRef ref : refs) {
            if (ref == null || ref.objectType() == null || ref.objectId() == null || ref.objectId().isBlank()) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "each change requires object_type and object_id");
            }
            if (ref.afterRef() == null || ref.afterRef().isBlank()) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER,
                        "each change requires after_ref binding the exact verified revision for "
                                + ref.objectType() + ":" + ref.objectId());
            }
        }

        McpServicePO service = serviceDAO.lockById(serviceId)
                .orElseThrow(() -> new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId));
        if (persistence != null) {
            try {
                persistence.refresh(service, LockModeType.PESSIMISTIC_WRITE);
            } catch (EntityNotFoundException e) {
                throw new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND, serviceId);
            }
        }
        McpServiceSnapshotPO activeSnapshot = requireActiveSnapshot(service);
        McpServiceSnapshot.SnapshotContent activeContent = snapshotContent(activeSnapshot);
        PublishedScope scope = publishedScope(activeContent);

        boolean hasSnapshotChange = false;
        List<ChangeEntry> verifiedChanges = new ArrayList<>();
        Integer latestFixedVersion = null;
        McpServiceSnapshotPO verifiedSnapshot = null;
        List<McpServiceSnapshotPO> historyAsc = null;

        for (ChangeRef ref : refs) {
            ChangeFact fact = requireBoundFact(ref, row);
            if (fact.isLiveMetadata()) {
                verifyLiveFact(scope, fact);
                verifiedChanges.add(new ChangeEntry(
                        fact.objectType().name(), fact.objectId(), fact.beforeRef(), fact.afterRef(),
                        fact.changedAt(), fact.indexSyncStatus().name(), null, null));
            } else {
                hasSnapshotChange = true;
                requireSubjectInScope(scope, fact);
                if (verifiedSnapshot == null) {
                    requireVerifiedSnapshotBinding(service, row, item.verifiedSnapshotId(), activeSnapshot);
                    verifiedSnapshot = activeSnapshot;
                    historyAsc = snapshotDAO.findAllByServiceIdOrderByVersionNumberDesc(serviceId).stream()
                            .sorted(Comparator.comparingInt(McpServiceSnapshotPO::getVersionNumber))
                            .toList();
                }
                McpServiceSnapshotPO fixedIn = verifySnapshotFact(row, fact, activeSnapshot, activeContent, historyAsc);
                if (latestFixedVersion == null || fixedIn.getVersionNumber() > latestFixedVersion) {
                    latestFixedVersion = fixedIn.getVersionNumber();
                }
                verifiedChanges.add(new ChangeEntry(
                        fact.objectType().name(), fact.objectId(), fact.beforeRef(), fact.afterRef(),
                        fact.changedAt(), IndexSyncStatus.NOT_APPLICABLE.name(),
                        fixedIn.getId(), fixedIn.getVersionNumber()));
            }
        }

        McpQaResolutionMode mode = hasSnapshotChange
                ? McpQaResolutionMode.PUBLISHED_SNAPSHOT
                : McpQaResolutionMode.LIVE_METADATA;
        Verification verification = new Verification(
                actor,
                now,
                verifiedSnapshot == null ? null : verifiedSnapshot.getId(),
                verifiedSnapshot == null ? null : verifiedSnapshot.getVersionNumber(),
                checkEntry
        );
        McpQaResolutionEvidence evidence = new McpQaResolutionEvidence(verifiedChanges, verification);

        row.setTriageStatus(McpQaTriageStatus.RESOLVED);
        row.setResolutionMode(mode);
        row.setResolvedInVersion(hasSnapshotChange ? latestFixedVersion : null);
        row.setVerifiedInVersion(verifiedSnapshot == null ? null : verifiedSnapshot.getVersionNumber());
        row.setTriageReason(item.reason() == null || item.reason().isBlank() ? null : truncate(item.reason().strip(), REASON_LIMIT));
        row.setResolutionEvidence(JsonUtils.toJson(evidence));
        row.setTriagedBy(actor);
        row.setTriagedAt(now);
    }

    private ChangeFact requireBoundFact(ChangeRef ref, McpQaLogPO row) {
        String boundAfterRef = ref.afterRef().strip();
        List<ChangeFact> facts = revisionRegistry.factsFor(ref.objectType(), ref.objectId());
        ChangeFact latest = null;
        for (int i = facts.size() - 1; i >= 0; i--) {
            ChangeFact candidate = facts.get(i);
            if (row.getCreatedAt() == null || !candidate.changedAt().isBefore(row.getCreatedAt())) {
                latest = candidate;
                break;
            }
        }
        if (latest == null) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "no server-verified change recorded after log creation for "
                            + ref.objectType() + ":" + ref.objectId());
        }
        if (!Objects.equals(latest.afterRef(), boundAfterRef)) {
            boolean boundExisted = false;
            for (ChangeFact candidate : facts) {
                if ((row.getCreatedAt() == null || !candidate.changedAt().isBefore(row.getCreatedAt()))
                        && Objects.equals(candidate.afterRef(), boundAfterRef)) {
                    boundExisted = true;
                    break;
                }
            }
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    boundExisted
                            ? "object was changed again after the verified after_ref for "
                                    + ref.objectType() + ":" + ref.objectId()
                                    + "; re-verify the latest revision before closing"
                            : "after_ref does not match any server-verified change recorded after log creation for "
                                    + ref.objectType() + ":" + ref.objectId());
        }
        if (Objects.equals(latest.beforeRef(), latest.afterRef())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "no server-verified change recorded after log creation for "
                            + ref.objectType() + ":" + ref.objectId());
        }
        return latest;
    }

    private void verifyLiveFact(PublishedScope scope, ChangeFact fact) {
        if (fact.indexSyncStatus() != IndexSyncStatus.SYNCED) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "live metadata change " + fact.objectType() + ":" + fact.objectId()
                            + " has index sync status " + fact.indexSyncStatus()
                            + "; rebuild the index and verify before closing");
        }
        String currentRef = switch (fact.objectType()) {
            case TABLE -> {
                TableInfoPO table = tableInfoDAO.findById(fact.objectId())
                        .orElseThrow(() -> new DatiException(ErrorCode.INVALID_PARAMETER, "table no longer exists: " + fact.objectId()));
                requireTableInScope(scope, table, "table");
                yield TableService.tableFingerprint(table);
            }
            case COLUMN -> {
                ColumnInfoPO col = columnInfoDAO.findById(fact.objectId())
                        .orElseThrow(() -> new DatiException(ErrorCode.INVALID_PARAMETER, "column no longer exists: " + fact.objectId()));
                TableInfoPO table = tableInfoDAO.findById(col.getTableId())
                        .orElseThrow(() -> new DatiException(ErrorCode.INVALID_PARAMETER, "parent table missing"));
                requireTableInScope(scope, table, "column");
                yield ColumnService.columnFingerprint(col);
            }
            case COLUMN_VALUE -> {
                ColumnInfoPO col = columnInfoDAO.findById(fact.objectId())
                        .orElseThrow(() -> new DatiException(ErrorCode.INVALID_PARAMETER, "column no longer exists: " + fact.objectId()));
                TableInfoPO table = tableInfoDAO.findById(col.getTableId())
                        .orElseThrow(() -> new DatiException(ErrorCode.INVALID_PARAMETER, "parent table missing"));
                requireTableInScope(scope, table, "column values");
                yield columnValuesFingerprint(columnValueDAO.findByColumnId(col.getId()));
            }
            case TERM -> {
                TermPO term = termDAO.findById(fact.objectId())
                        .orElseThrow(() -> new DatiException(ErrorCode.INVALID_PARAMETER, "term no longer exists: " + fact.objectId()));
                if (term.getSubjectId() == null || !scope.subjectIds().contains(term.getSubjectId())) {
                    throw new DatiException(ErrorCode.INVALID_PARAMETER,
                            "term is outside the active published snapshot scope");
                }
                yield TermService.termFingerprint(term);
            }
            default -> throw new DatiException(ErrorCode.INVALID_PARAMETER, "not a live metadata object: " + fact.objectType());
        };
        if (!Objects.equals(currentRef, fact.afterRef())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "live metadata changed again after the recorded fix for " + fact.objectType() + ":" + fact.objectId());
        }
    }

    private void requireTableInScope(PublishedScope scope, TableInfoPO table, String label) {
        String dataSourceId = table.getDataSourceId();
        boolean allowed = dataSourceId != null && McpScopeResolution.tableAllowed(
                scope.scopes(), dataSourceId, table.getSchema(), table.getName(), defaultSchema(dataSourceId));
        if (!allowed) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    label + " is outside the active published snapshot scope");
        }
    }

    private String defaultSchema(String dataSourceId) {
        return dataSourceDAO.findById(dataSourceId).map(DataSourcePO::getDefaultSchema).orElse(null);
    }

    private void requireSubjectInScope(PublishedScope scope, ChangeFact fact) {
        if (fact.subjectId() == null || !scope.subjectIds().contains(fact.subjectId())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "subject " + fact.subjectId() + " is outside the active published snapshot scope for "
                            + fact.objectType() + ":" + fact.objectId());
        }
    }

    private McpServiceSnapshotPO requireActiveSnapshot(McpServicePO service) {
        if (service.getStatus() != McpServiceStatus.PUBLISHED || service.getActiveVersionId() == null) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "service must be PUBLISHED with an active snapshot");
        }
        return snapshotDAO.findById(service.getActiveVersionId())
                .filter(s -> service.getId().equals(s.getServiceId()))
                .orElseThrow(() -> new DatiException(ErrorCode.INVALID_PARAMETER, "active snapshot not found"));
    }

    private void requireVerifiedSnapshotBinding(McpServicePO service, McpQaLogPO row, String verifiedSnapshotId,
                                                McpServiceSnapshotPO active) {
        if (verifiedSnapshotId == null || verifiedSnapshotId.isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "verified_snapshot_id is required when closing snapshot-backed fixes");
        }
        if (!service.getActiveVersionId().equals(verifiedSnapshotId)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "verified_snapshot_id does not match the service's current active snapshot (service was republished or rolled back)");
        }
        if (row.getSnapshotVersion() != null
                && (active.getVersionNumber() == null || active.getVersionNumber() < row.getSnapshotVersion())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "active snapshot version is older than the log's reported snapshot_version");
        }
    }

    /**
     * Verifies that the active online snapshot contains the recorded after-revision and returns the snapshot that
     * introduced that exact revision. The introducing snapshot is found by walking backward through consecutive
     * snapshots that contain the revision, and must be newer than the log's reported snapshot version and created
     * no earlier than both the recorded change and the QA log.
     */
    private McpServiceSnapshotPO verifySnapshotFact(McpQaLogPO row, ChangeFact fact,
                                                    McpServiceSnapshotPO activeSnapshot,
                                                    McpServiceSnapshot.SnapshotContent activeContent,
                                                    List<McpServiceSnapshotPO> historyAsc) {
        if (!snapshotContainsRevision(activeContent, fact)) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "active snapshot v" + activeSnapshot.getVersionNumber()
                            + " does not contain the verified revision for " + fact.objectType() + ":" + fact.objectId());
        }

        McpServiceSnapshotPO firstIntroducing = activeSnapshot;
        int activeIdx = -1;
        for (int i = 0; i < historyAsc.size(); i++) {
            if (activeSnapshot.getId().equals(historyAsc.get(i).getId())) {
                activeIdx = i;
                break;
            }
        }
        if (activeIdx > 0) {
            for (int i = activeIdx - 1; i >= 0; i--) {
                McpServiceSnapshotPO candidate = historyAsc.get(i);
                if (snapshotContainsRevision(snapshotContent(candidate), fact)) {
                    firstIntroducing = candidate;
                } else {
                    break;
                }
            }
        }

        requireSnapshotIntroducedFix(row, fact, firstIntroducing, activeSnapshot);
        return firstIntroducing;
    }

    private void requireSnapshotIntroducedFix(McpQaLogPO row, ChangeFact fact,
                                              McpServiceSnapshotPO firstIntroducing,
                                              McpServiceSnapshotPO activeSnapshot) {
        Integer fixedVersion = firstIntroducing.getVersionNumber();
        Instant introducedAt = firstIntroducing.getCreatedAt();
        if (fixedVersion == null || introducedAt == null || fact.changedAt() == null) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "cannot verify snapshot introduction for " + fact.objectType() + ":" + fact.objectId()
                            + " without snapshot version and timestamps");
        }
        if (row.getSnapshotVersion() != null && fixedVersion <= row.getSnapshotVersion()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "snapshot v" + fixedVersion + " already contained the revision reported by QA log v"
                            + row.getSnapshotVersion() + " for " + fact.objectType() + ":" + fact.objectId()
                            + "; the fix must be published in a newer snapshot");
        }
        if (introducedAt.isBefore(fact.changedAt())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "snapshot v" + fixedVersion + " was created before the verified change for "
                            + fact.objectType() + ":" + fact.objectId()
                            + "; publish the fix in a snapshot created after the change");
        }
        if (row.getCreatedAt() != null && introducedAt.isBefore(row.getCreatedAt())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "snapshot v" + fixedVersion + " was created before the QA log for "
                            + fact.objectType() + ":" + fact.objectId());
        }
        if (activeSnapshot.getVersionNumber() == null || activeSnapshot.getVersionNumber() < fixedVersion) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                    "active snapshot v" + activeSnapshot.getVersionNumber() + " is older than fix snapshot v"
                            + fixedVersion + " for " + fact.objectType() + ":" + fact.objectId());
        }
    }

    private boolean snapshotContainsRevision(McpServiceSnapshot.SnapshotContent content, ChangeFact fact) {
        if (content == null) {
            return false;
        }
        return switch (fact.objectType()) {
            case METRIC -> content.getMetrics() != null && content.getMetrics().stream().anyMatch(m ->
                    fact.objectId().equals(m.metricId())
                            && Objects.equals(String.valueOf(m.revision()), fact.afterRef()));
            case TABLE_RELATION -> content.getRelations() != null && content.getRelations().stream()
                    .anyMatch(draft -> tableRelationDraftMatches(fact, draft));
            case CONCEPT -> {
                OntologyGraph graph = content.getOntology();
                yield graph != null && graph.concepts().stream().anyMatch(node ->
                        fact.objectId().equals(node.id())
                                && Objects.equals(conceptSnapshotHash(node), fact.afterRef()));
            }
            case CONCEPT_RELATION -> {
                OntologyGraph graph = content.getOntology();
                yield graph != null && graph.relations().stream().anyMatch(edge ->
                        fact.objectId().equals(edge.id())
                                && Objects.equals(conceptRelationSnapshotHash(edge), fact.afterRef()));
            }
            default -> false;
        };
    }

    private static boolean tableRelationDraftMatches(ChangeFact fact, McpServiceSnapshot.TableRelationDraft draft) {
        if (draft.tableRelationId() != null && !fact.objectId().equals(draft.tableRelationId())) {
            return false;
        }
        String id = draft.tableRelationId() != null ? draft.tableRelationId() : fact.objectId();
        String hash = tableRelationSnapshotHash(id, draft.subjectId(), draft.factTableId(), draft.factColumn(),
                draft.dimensionTableId(), draft.dimensionColumn(), draft.cardinality(), draft.owner(), draft.revision());
        return Objects.equals(hash, fact.afterRef());
    }

    private static McpServiceSnapshot.SnapshotContent snapshotContent(McpServiceSnapshotPO snapshotPO) {
        McpServiceSnapshot model = McpServiceSnapshotMapper.toModel(snapshotPO);
        return model == null ? null : model.getContent();
    }

    private static PublishedScope publishedScope(McpServiceSnapshot.SnapshotContent content) {
        List<McpServiceDataScope> scopes = content == null || content.getDataScopes() == null
                ? List.of()
                : content.getDataScopes().stream().map(McpServiceSnapshotMapper::toDataScope).toList();
        Set<String> subjectIds = scopes.stream()
                .filter(s -> s.getScopeType() == McpDataScopeType.SUBJECT)
                .map(McpServiceDataScope::getReferenceId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return new PublishedScope(scopes, subjectIds);
    }

    private record PublishedScope(List<McpServiceDataScope> scopes, Set<String> subjectIds) {}

    public static String tableRelationSnapshotHash(String id, String subjectId, String factTableId, String factColumn,
                                                   String dimensionTableId, String dimensionColumn, String cardinality,
                                                   String owner, Integer revision) {
        return TableRelationService.relationFingerprint(id, subjectId, factTableId, factColumn,
                dimensionTableId, dimensionColumn, cardinality, owner, revision);
    }

    public static String conceptSnapshotHash(OntologyGraph.Node node) {
        return conceptSnapshotHash(node.id(), node.subjectId(), node.code(), node.name(), node.definition(),
                node.synonyms(), node.tableId(), node.primaryKeyColumn(), node.displayColumn());
    }

    public static String conceptSnapshotHash(String id, String subjectId, String code, String name, String definition,
                                             List<String> synonyms, String tableId, String primaryKeyColumn,
                                             String displayColumn) {
        return OntologyService.conceptFingerprint(id, subjectId, code, name, definition,
                synonyms, tableId, primaryKeyColumn, displayColumn);
    }

    public static String conceptRelationSnapshotHash(OntologyGraph.Edge edge) {
        return conceptRelationSnapshotHash(edge.id(), edge.subjectId(), edge.fromConceptId(), edge.toConceptId(),
                edge.name(), edge.cardinality() == null ? null : edge.cardinality().name(), edge.definition(),
                edge.tableRelationId());
    }

    public static String conceptRelationSnapshotHash(String id, String subjectId, String fromConceptId,
                                                     String toConceptId, String name, String cardinality,
                                                     String definition, String tableRelationId) {
        return OntologyService.conceptRelationFingerprint(id, subjectId, fromConceptId, toConceptId,
                name, cardinality, definition, tableRelationId);
    }

    private static String nullable(String value) {
        return Objects.requireNonNullElse(value, "");
    }

    public static String columnValuesFingerprint(List<ColumnValuePO> values) {
        return ColumnValueService.valuesFingerprint(values);
    }

    private static String truncate(String value, int max) {
        return value != null && value.length() > max ? value.substring(0, max) : value;
    }
}
