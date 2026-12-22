package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpQaResolutionMode;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.repository.po.McpServiceSnapshotPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.service.SemanticRevisionRegistry;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.IndexSyncStatus;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ObjectType;
import com.dati.semantic.domain.service.TermService;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.TermPO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("McpQaLogTriageService evidence, published snapshot verification, and strict conflict tests")
class McpQaLogTriageServiceTest {

    private static final String SERVICE_ID = "svc-1";
    private static final String SUBJECT_ID = "sub-1";
    private static final String OTHER_SUBJECT_ID = "sub-2";
    private static final String DS_ID = "ds-1";

    @Mock private McpQaLogDAO qaLogDAO;
    @Mock private McpServiceDAO serviceDAO;
    @Mock private McpServiceSnapshotDAO snapshotDAO;
    @Mock private PermissionService permissionService;
    @Mock private TableInfoDAO tableInfoDAO;
    @Mock private ColumnInfoDAO columnInfoDAO;
    @Mock private ColumnValueDAO columnValueDAO;
    @Mock private TermDAO termDAO;
    @Mock private DataSourceDAO dataSourceDAO;
    @Mock private PlatformTransactionManager txManager;
    @Mock private EntityManager persistence;

    private SemanticRevisionRegistry revisionRegistry;
    private McpQaLogTriageService triageService;
    private McpServicePO servicePO;

    @BeforeEach
    void setUp() {
        User admin = new User();
        admin.setId("admin-1");
        admin.setName("admin");
        RequestContext.setUser(admin);

        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        revisionRegistry = new SemanticRevisionRegistry(null);

        servicePO = new McpServicePO();
        servicePO.setId(SERVICE_ID);
        servicePO.setCode("mes_qa");
        servicePO.setStatus(McpServiceStatus.PUBLISHED);
        servicePO.setActiveVersionId("snap-14");
        servicePO.setActiveVersionNumber(14);
        when(serviceDAO.findById(SERVICE_ID)).thenReturn(Optional.of(servicePO));
        when(serviceDAO.lockById(SERVICE_ID)).thenReturn(Optional.of(servicePO));

        triageService = new McpQaLogTriageService(
                qaLogDAO, serviceDAO, snapshotDAO, permissionService,
                tableInfoDAO, columnInfoDAO, columnValueDAO, termDAO, dataSourceDAO,
                revisionRegistry, txManager, persistence);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    private McpQaLogPO openLog(String id, Instant createdAt, Instant updatedAt) {
        McpQaLogPO po = new McpQaLogPO();
        po.setId(id);
        po.setServiceId(SERVICE_ID);
        po.setSnapshotVersion(12);
        po.setQuestion("yield last month");
        po.setAnswerSummary("partial");
        po.setOutcome("partial");
        po.setKnowledgeGaps("metric fpy wrong");
        po.setTriageStatus(McpQaTriageStatus.OPEN);
        po.setCreatedAt(createdAt);
        po.setUpdatedAt(updatedAt);
        return po;
    }

    private static McpQaLogTriageService.TriageItem item(
            String logId, Instant expectedUpdatedAt, McpQaTriageStatus targetStatus, String reason,
            List<McpQaLogTriageService.ChangeRef> changes, String verifiedSnapshotId, String checkEntry) {
        return new McpQaLogTriageService.TriageItem(
                logId, McpQaTriageStatus.OPEN, expectedUpdatedAt, targetStatus, reason,
                changes, verifiedSnapshotId, checkEntry);
    }

    private static McpQaLogTriageService.ChangeRef change(ObjectType type, String id, String afterRef) {
        return new McpQaLogTriageService.ChangeRef(type, id, afterRef);
    }

    private static McpServiceSnapshot.DataScopeDraft subjectScope(String subjectId) {
        return new McpServiceSnapshot.DataScopeDraft(SERVICE_ID, McpDataScopeType.SUBJECT, subjectId,
                McpDataScopeAccessMode.IMPORTED_TABLES, List.of(), List.of());
    }

    private static McpServiceSnapshot.DataScopeDraft schemaScope(String dataSourceId, String... schemas) {
        return new McpServiceSnapshot.DataScopeDraft(SERVICE_ID, McpDataScopeType.DATA_SOURCE, dataSourceId,
                McpDataScopeAccessMode.SCHEMA_SCOPE, List.of(schemas), List.of());
    }

    private static McpServiceSnapshot.DataScopeDraft importedScope(String dataSourceId,
                                                                    McpResolvedTable... tables) {
        return new McpServiceSnapshot.DataScopeDraft(SERVICE_ID, McpDataScopeType.DATA_SOURCE, dataSourceId,
                McpDataScopeAccessMode.IMPORTED_TABLES, List.of(), List.of(tables));
    }

    private static McpServiceSnapshot.SnapshotContent content(McpServiceSnapshot.DataScopeDraft... scopes) {
        McpServiceSnapshot.SnapshotContent content = new McpServiceSnapshot.SnapshotContent();
        content.setDataScopes(List.of(scopes));
        return content;
    }

    private static McpServiceSnapshot.SnapshotContent contentWithOntology(
            List<OntologyGraph.Node> nodes, List<OntologyGraph.Edge> edges) {
        McpServiceSnapshot.SnapshotContent content = content(subjectScope(SUBJECT_ID));
        content.setOntology(new OntologyGraph(nodes, edges, List.of()));
        return content;
    }

    private static McpServiceSnapshotPO snapshot(String snapId, int version, McpServiceSnapshot.SnapshotContent content) {
        return snapshot(snapId, version, content, Instant.now());
    }

    private static McpServiceSnapshotPO snapshot(String snapId, int version, McpServiceSnapshot.SnapshotContent content,
                                                 Instant createdAt) {
        McpServiceSnapshotPO po = new McpServiceSnapshotPO();
        po.setId(snapId);
        po.setServiceId(SERVICE_ID);
        po.setVersionNumber(version);
        po.setSnapshotContent(JsonUtils.toJson(content));
        po.setCreatedAt(createdAt);
        return po;
    }

    private McpServiceSnapshotPO snapshotWithMetric(String snapId, int version, String metricId, int revision,
                                                    String promptText) {
        return snapshotWithMetric(snapId, version, metricId, revision, promptText, Instant.now());
    }

    private McpServiceSnapshotPO snapshotWithMetric(String snapId, int version, String metricId, int revision,
                                                    String promptText, Instant createdAt) {
        McpServiceSnapshot.SnapshotContent content = content(subjectScope(SUBJECT_ID));
        McpServiceSnapshot.MetricDraft metric = new McpServiceSnapshot.MetricDraft(
                metricId, SUBJECT_ID, DS_ID, "fpy", "FPY", "desc", List.of(), null,
                "day", "ts", "UTC", List.of(), List.of(), "sum(ok)/count(*)",
                "mes", "t_pass", null, List.of(), 30, 1000, revision);
        content.setMetrics(List.of(metric));
        McpServiceSnapshot.PromptDraft prompt = new McpServiceSnapshot.PromptDraft(
                SERVICE_ID, "guide", "desc", true, promptText, List.of());
        content.setPrompts(List.of(prompt));
        return snapshot(snapId, version, content, createdAt);
    }

    private void activate(McpServiceSnapshotPO active, McpServiceSnapshotPO... olderNewestFirst) {
        servicePO.setActiveVersionId(active.getId());
        servicePO.setActiveVersionNumber(active.getVersionNumber());
        when(snapshotDAO.findById(active.getId())).thenReturn(Optional.of(active));
        List<McpServiceSnapshotPO> descending = new ArrayList<>();
        descending.add(active);
        descending.addAll(List.of(olderNewestFirst));
        when(snapshotDAO.findAllByServiceIdOrderByVersionNumberDesc(SERVICE_ID)).thenReturn(descending);
    }

    @Test
    @DisplayName("allows closing on v14 when metric was fixed in v13 and v14 kept the same revision while changing prompt")
    void resolvesMetricFixedInV13AndVerifiedInV14() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-1", logCreated, logCreated);
        when(qaLogDAO.lockById("log-1")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "1", "2", IndexSyncStatus.NOT_APPLICABLE);

        McpServiceSnapshotPO v12 = snapshotWithMetric("snap-12", 12, "m-1", 1, "old prompt",
                logCreated.minusSeconds(120));
        McpServiceSnapshotPO v13 = snapshotWithMetric("snap-13", 13, "m-1", 2, "old prompt");
        McpServiceSnapshotPO v14 = snapshotWithMetric("snap-14", 14, "m-1", 2, "updated prompt");
        activate(v14, v13, v12);

        var cmd = item("log-1", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "2")), "snap-14", "query_metric");

        var result = triageService.triageBatch(SERVICE_ID, List.of(cmd));

        assertThat(result.failed()).isEmpty();
        assertThat(result.updated()).hasSize(1);
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(log.getResolutionMode()).isEqualTo(McpQaResolutionMode.PUBLISHED_SNAPSHOT);
        assertThat(log.getResolvedInVersion()).isEqualTo(13);
        assertThat(log.getVerifiedInVersion()).isEqualTo(14);
        assertThat(log.getResolutionEvidence()).contains("snap-13").contains("snap-14").contains("query_metric");
        verify(serviceDAO).lockById(SERVICE_ID);
    }

    @Test
    @DisplayName("locks the service row for RESOLVED and rejects when a concurrent publish became active before the lock")
    void resolvedLocksServiceRowAndRejectsConcurrentPublish() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-concurrent", logCreated, logCreated);
        when(qaLogDAO.lockById("log-concurrent")).thenReturn(Optional.of(log));

        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "1", "2", IndexSyncStatus.NOT_APPLICABLE);
        McpServiceSnapshotPO v12 = snapshotWithMetric("snap-12", 12, "m-1", 1, "old prompt",
                logCreated.minusSeconds(120));
        McpServiceSnapshotPO v13 = snapshotWithMetric("snap-13", 13, "m-1", 2, "old prompt");
        McpServiceSnapshotPO v14 = snapshotWithMetric("snap-14", 14, "m-1", 2, "updated prompt");
        activate(v14, v13, v12);

        McpServicePO lockedService = new McpServicePO();
        lockedService.setId(SERVICE_ID);
        lockedService.setStatus(McpServiceStatus.PUBLISHED);
        lockedService.setActiveVersionId("snap-15");
        lockedService.setActiveVersionNumber(15);
        when(serviceDAO.lockById(SERVICE_ID)).thenReturn(Optional.of(lockedService));
        McpServiceSnapshotPO v15 = snapshotWithMetric("snap-15", 15, "m-1", 2, "concurrent prompt");
        when(snapshotDAO.findById("snap-15")).thenReturn(Optional.of(v15));
        when(snapshotDAO.findAllByServiceIdOrderByVersionNumberDesc(SERVICE_ID)).thenReturn(List.of(v15, v14, v13, v12));

        var cmd = item("log-concurrent", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "2")), "snap-14", "query_metric");

        var result = triageService.triageBatch(SERVICE_ID, List.of(cmd));

        verify(serviceDAO).lockById(SERVICE_ID);
        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail -> {
            assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name());
            assertThat(fail.message()).contains("verified_snapshot_id");
        });
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(log.getResolvedInVersion()).isNull();
    }

    @Test
    @DisplayName("refreshes the locked service row with PESSIMISTIC_WRITE and rejects a concurrently disabled service")
    void refreshesServiceRowAndRejectsConcurrentDisable() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-stale-disable", logCreated, logCreated);
        when(qaLogDAO.lockById("log-stale-disable")).thenReturn(Optional.of(log));
        doAnswer(inv -> {
            servicePO.setStatus(McpServiceStatus.DISABLED);
            return null;
        }).when(persistence).refresh(servicePO, LockModeType.PESSIMISTIC_WRITE);

        activate(snapshot("snap-14", 14, content(schemaScope(DS_ID, "mes"))));
        TableInfoPO table = table("tbl-1", "mes", "t_orders");
        ColumnInfoPO col = new ColumnInfoPO();
        col.setId("col-1");
        col.setTableId("tbl-1");
        col.setName("status");
        ColumnValuePO value = columnValue("val-b", "B");
        when(tableInfoDAO.findById("tbl-1")).thenReturn(Optional.of(table));
        when(columnInfoDAO.findById("col-1")).thenReturn(Optional.of(col));
        when(columnValueDAO.findByColumnId("col-1")).thenReturn(List.of(value));
        String fingerprint = McpQaLogTriageService.columnValuesFingerprint(List.of(value));
        revisionRegistry.record(ObjectType.COLUMN_VALUE, "col-1", DS_ID, null, "start", fingerprint, IndexSyncStatus.SYNCED);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-stale-disable", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.COLUMN_VALUE, "col-1", fingerprint)), null, "search_tables_and_terms")));

        verify(persistence).refresh(servicePO, LockModeType.PESSIMISTIC_WRITE);
        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail -> {
            assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name());
            assertThat(fail.message()).contains("PUBLISHED");
        });
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    @Test
    @DisplayName("refreshes the locked service row with PESSIMISTIC_WRITE and rejects a concurrently published active snapshot")
    void refreshesServiceRowAndRejectsConcurrentPublish() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-stale-publish", logCreated, logCreated);
        when(qaLogDAO.lockById("log-stale-publish")).thenReturn(Optional.of(log));

        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "1", "2", IndexSyncStatus.NOT_APPLICABLE);
        McpServiceSnapshotPO v12 = snapshotWithMetric("snap-12", 12, "m-1", 1, "old prompt",
                logCreated.minusSeconds(120));
        McpServiceSnapshotPO v13 = snapshotWithMetric("snap-13", 13, "m-1", 2, "old prompt");
        McpServiceSnapshotPO v14 = snapshotWithMetric("snap-14", 14, "m-1", 2, "updated prompt");
        activate(v14, v13, v12);
        McpServiceSnapshotPO v15 = snapshotWithMetric("snap-15", 15, "m-1", 2, "concurrent prompt");
        when(snapshotDAO.findById("snap-15")).thenReturn(Optional.of(v15));
        doAnswer(inv -> {
            servicePO.setActiveVersionId("snap-15");
            servicePO.setActiveVersionNumber(15);
            return null;
        }).when(persistence).refresh(servicePO, LockModeType.PESSIMISTIC_WRITE);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-stale-publish", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "2")), "snap-14", "query_metric")));

        verify(persistence).refresh(servicePO, LockModeType.PESSIMISTIC_WRITE);
        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail -> {
            assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name());
            assertThat(fail.message()).contains("verified_snapshot_id");
        });
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    @Test
    @DisplayName("refreshes a cached QA log row with PESSIMISTIC_WRITE before checking expected status and updated_at")
    void refreshesCachedQaLogRowBeforeCheckingExpectedState() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-stale-row", logCreated, logCreated);
        when(qaLogDAO.lockById("log-stale-row")).thenReturn(Optional.of(log));
        when(persistence.contains(log)).thenReturn(true);
        doAnswer(inv -> {
            log.setTriageStatus(McpQaTriageStatus.IGNORED);
            return null;
        }).when(persistence).refresh(log, LockModeType.PESSIMISTIC_WRITE);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-stale-row", logCreated, McpQaTriageStatus.IGNORED, "ignore stale", null, null, null)));

        verify(persistence).refresh(log, LockModeType.PESSIMISTIC_WRITE);
        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT.name()));
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.IGNORED);
    }

    @Test
    @DisplayName("rejects closing on the log snapshot when the concept was only edited and reverted in draft without publishing")
    void rejectsDraftRevertClosedAgainstLogSnapshot() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-draft-revert", logCreated, logCreated);
        when(qaLogDAO.lockById("log-draft-revert")).thenReturn(Optional.of(log));

        OntologyGraph.Node defA = conceptNode("definition A");
        OntologyGraph.Node defB = conceptNode("definition B");
        String hashA = McpQaLogTriageService.conceptSnapshotHash(defA);
        String hashB = McpQaLogTriageService.conceptSnapshotHash(defB);

        McpServiceSnapshotPO v12 = snapshot("snap-12", 12,
                contentWithOntology(List.of(defA), List.of()), logCreated.minusSeconds(120));
        activate(v12);

        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, "0", hashB, IndexSyncStatus.NOT_APPLICABLE);
        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, hashB, hashA, IndexSyncStatus.NOT_APPLICABLE);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-draft-revert", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", hashA)), "snap-12", "search_semantics")));

        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail -> {
            assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name());
            assertThat(fail.message()).contains("snapshot");
        });
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(log.getResolvedInVersion()).isNull();
    }

    @Test
    @DisplayName("rejects closing on an unrelated new snapshot when the concept revision already existed in the log's snapshot")
    void rejectsUnrelatedPublishAfterDraftRevert() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-unrelated-revert", logCreated, logCreated);
        when(qaLogDAO.lockById("log-unrelated-revert")).thenReturn(Optional.of(log));

        OntologyGraph.Node defA = conceptNode("definition A");
        OntologyGraph.Node defB = conceptNode("definition B");
        String hashA = McpQaLogTriageService.conceptSnapshotHash(defA);
        String hashB = McpQaLogTriageService.conceptSnapshotHash(defB);

        McpServiceSnapshotPO v12 = snapshot("snap-12", 12,
                contentWithOntology(List.of(defA), List.of()), logCreated.minusSeconds(120));
        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, "0", hashB, IndexSyncStatus.NOT_APPLICABLE);
        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, hashB, hashA, IndexSyncStatus.NOT_APPLICABLE);
        McpServiceSnapshotPO v13 = snapshot("snap-13", 13, contentWithOntology(List.of(defA), List.of()));
        activate(v13, v12);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-unrelated-revert", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", hashA)), "snap-13", "search_semantics")));

        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail -> {
            assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name());
            assertThat(fail.message()).contains("snapshot");
        });
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(log.getResolvedInVersion()).isNull();
    }

    @Test
    @DisplayName("rejects an unrelated publish when the log has no snapshot version but the revision predates the log and change")
    void rejectsUnrelatedPublishWhenLogSnapshotVersionMissing() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-null-snap", logCreated, logCreated);
        log.setSnapshotVersion(null);
        when(qaLogDAO.lockById("log-null-snap")).thenReturn(Optional.of(log));

        OntologyGraph.Node defA = conceptNode("definition A");
        OntologyGraph.Node defB = conceptNode("definition B");
        String hashA = McpQaLogTriageService.conceptSnapshotHash(defA);
        String hashB = McpQaLogTriageService.conceptSnapshotHash(defB);

        McpServiceSnapshotPO v12 = snapshot("snap-12", 12,
                contentWithOntology(List.of(defA), List.of()), logCreated.minusSeconds(120));
        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, "0", hashB, IndexSyncStatus.NOT_APPLICABLE);
        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, hashB, hashA, IndexSyncStatus.NOT_APPLICABLE);
        McpServiceSnapshotPO v13 = snapshot("snap-13", 13, contentWithOntology(List.of(defA), List.of()));
        activate(v13, v12);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-null-snap", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", hashA)), "snap-13", "search_semantics")));

        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail -> {
            assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name());
            assertThat(fail.message()).contains("snapshot");
        });
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(log.getResolvedInVersion()).isNull();
    }

    @Test
    @DisplayName("rejects a newer snapshot that was created before the verified change was recorded")
    void rejectsNewerSnapshotCreatedBeforeVerifiedChange() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-early-snapshot", logCreated, logCreated);
        when(qaLogDAO.lockById("log-early-snapshot")).thenReturn(Optional.of(log));

        OntologyGraph.Node defA = conceptNode("definition A");
        OntologyGraph.Node defB = conceptNode("definition B");
        String hashA = McpQaLogTriageService.conceptSnapshotHash(defA);
        String hashB = McpQaLogTriageService.conceptSnapshotHash(defB);

        McpServiceSnapshotPO v12 = snapshot("snap-12", 12,
                contentWithOntology(List.of(defA), List.of()), logCreated.minusSeconds(120));
        McpServiceSnapshotPO v13 = snapshot("snap-13", 13,
                contentWithOntology(List.of(defB), List.of()), logCreated.minusSeconds(30));
        activate(v13, v12);
        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, hashA, hashB, IndexSyncStatus.NOT_APPLICABLE);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-early-snapshot", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", hashB)), "snap-13", "search_semantics")));

        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail -> {
            assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name());
            assertThat(fail.message()).contains("snapshot");
        });
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    @Test
    @DisplayName("accepts closing on v14 when the concept changed A to B in v13 and back B to A in v14")
    void resolvesConceptRepublishedBackInV14() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-concept-back", logCreated, logCreated);
        when(qaLogDAO.lockById("log-concept-back")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        OntologyGraph.Node defA = conceptNode("definition A");
        OntologyGraph.Node defB = conceptNode("definition B");
        String hashA = McpQaLogTriageService.conceptSnapshotHash(defA);
        String hashB = McpQaLogTriageService.conceptSnapshotHash(defB);

        McpServiceSnapshotPO v12 = snapshot("snap-12", 12,
                contentWithOntology(List.of(defA), List.of()), logCreated.minusSeconds(120));
        activate(v12);

        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, "0", hashB, IndexSyncStatus.NOT_APPLICABLE);
        McpServiceSnapshotPO v13 = snapshot("snap-13", 13, contentWithOntology(List.of(defB), List.of()));
        activate(v13, v12);

        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, hashB, hashA, IndexSyncStatus.NOT_APPLICABLE);
        McpServiceSnapshotPO v14 = snapshot("snap-14", 14, contentWithOntology(List.of(defA), List.of()));
        activate(v14, v13, v12);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-concept-back", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", hashA)), "snap-14", "search_semantics")));

        assertThat(result.failed()).isEmpty();
        assertThat(result.updated()).hasSize(1);
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(log.getResolutionMode()).isEqualTo(McpQaResolutionMode.PUBLISHED_SNAPSHOT);
        assertThat(log.getResolvedInVersion()).isEqualTo(14);
        assertThat(log.getVerifiedInVersion()).isEqualTo(14);
        assertThat(log.getResolutionEvidence()).contains("snap-14");
    }

    @Test
    @DisplayName("accepts the first published snapshot when the log was created while the service was still in draft")
    void resolvesFirstPublishedSnapshotForDraftLog() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-first-publish", logCreated, logCreated);
        log.setSnapshotVersion(null);
        when(qaLogDAO.lockById("log-first-publish")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        OntologyGraph.Node defA = conceptNode("definition A");
        OntologyGraph.Node defB = conceptNode("definition B");
        String hashB = McpQaLogTriageService.conceptSnapshotHash(defB);

        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, "0", hashB, IndexSyncStatus.NOT_APPLICABLE);
        McpServiceSnapshotPO v1 = snapshot("snap-1", 1, contentWithOntology(List.of(defB), List.of()));
        activate(v1);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-first-publish", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", hashB)), "snap-1", "search_semantics")));

        assertThat(result.failed()).isEmpty();
        assertThat(result.updated()).hasSize(1);
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(log.getResolvedInVersion()).isEqualTo(1);
        assertThat(log.getVerifiedInVersion()).isEqualTo(1);
    }

    @Test
    @DisplayName("rejects RESOLVED when a service only did an unrelated publish without changing the referenced metric")
    void rejectsUnrelatedPublishMasqueradingAsFix() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-unrelated", logCreated, logCreated);
        when(qaLogDAO.lockById("log-unrelated")).thenReturn(Optional.of(log));

        McpServiceSnapshotPO v12 = snapshotWithMetric("snap-12", 12, "m-1", 1, "old prompt");
        McpServiceSnapshotPO v13 = snapshotWithMetric("snap-13", 13, "m-1", 1, "new prompt");
        activate(v13, v12);
        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "1", "2", IndexSyncStatus.NOT_APPLICABLE);

        var cmd = item("log-unrelated", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "2")), "snap-13", "query_metric");

        var result = triageService.triageBatch(SERVICE_ID, List.of(cmd));

        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail -> {
            assertThat(fail.logId()).isEqualTo("log-unrelated");
            assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name());
        });
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    @Test
    @DisplayName("rejects RESOLVED when the service is disabled or rolled back away from the verified snapshot")
    void rejectsDisabledOrRolledBackService() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-rb", logCreated, logCreated);
        when(qaLogDAO.lockById("log-rb")).thenReturn(Optional.of(log));
        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "1", "2", IndexSyncStatus.NOT_APPLICABLE);

        McpServiceSnapshotPO v12 = snapshotWithMetric("snap-12", 12, "m-1", 1, "old prompt",
                logCreated.minusSeconds(120));
        McpServiceSnapshotPO v14 = snapshotWithMetric("snap-14", 14, "m-1", 2, "new prompt");
        when(snapshotDAO.findById("snap-12")).thenReturn(Optional.of(v12));
        when(snapshotDAO.findById("snap-14")).thenReturn(Optional.of(v14));

        servicePO.setStatus(McpServiceStatus.DISABLED);
        var cmd = item("log-rb", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "2")), "snap-14", "query_metric");

        assertThat(triageService.triageBatch(SERVICE_ID, List.of(cmd)).failed()).hasSize(1);

        servicePO.setStatus(McpServiceStatus.PUBLISHED);
        servicePO.setActiveVersionId("snap-12");
        servicePO.setActiveVersionNumber(12);
        assertThat(triageService.triageBatch(SERVICE_ID, List.of(cmd)).failed()).hasSize(1);

        servicePO.setActiveVersionId("snap-14");
        servicePO.setActiveVersionNumber(14);
        when(snapshotDAO.findAllByServiceIdOrderByVersionNumberDesc(SERVICE_ID)).thenReturn(List.of(v14, v12));
        assertThat(triageService.triageBatch(SERVICE_ID, List.of(cmd)).failed()).isEmpty();
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
    }

    @Test
    @DisplayName("rejects LIVE_METADATA resolution when post-commit index sync FAILED, and allows it once rebuilt and SYNCED")
    void liveMetadataResolutionRequiresSyncedIndex() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-live", logCreated, logCreated);
        when(qaLogDAO.lockById("log-live")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        activate(snapshot("snap-14", 14, content(schemaScope(DS_ID, "mes"))));

        TableInfoPO table = new TableInfoPO();
        table.setId("tbl-1");
        table.setDataSourceId(DS_ID);
        table.setSchema("mes");
        table.setName("t_orders");
        ColumnInfoPO col = new ColumnInfoPO();
        col.setId("col-1");
        col.setTableId("tbl-1");
        col.setName("status");
        ColumnValuePO val = new ColumnValuePO();
        val.setId("val-1");
        val.setDataSourceId(DS_ID);
        val.setTableId("tbl-1");
        val.setColumnId("col-1");
        val.setValue("3");
        val.setSynonyms(List.of("rework"));
        when(columnInfoDAO.findById("col-1")).thenReturn(Optional.of(col));
        when(tableInfoDAO.findById("tbl-1")).thenReturn(Optional.of(table));
        when(columnValueDAO.findByColumnId("col-1")).thenReturn(List.of(val));

        String afterRef = McpQaLogTriageService.columnValuesFingerprint(List.of(val));
        revisionRegistry.record(ObjectType.COLUMN_VALUE, "col-1", DS_ID, null, "old-fp", afterRef, IndexSyncStatus.FAILED);

        var cmd = item("log-live", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.COLUMN_VALUE, "col-1", afterRef)), null, "search_tables_and_terms");

        var blocked = triageService.triageBatch(SERVICE_ID, List.of(cmd));
        assertThat(blocked.failed()).hasSize(1);
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        revisionRegistry.markRebuilt(DS_ID);
        var resolved = triageService.triageBatch(SERVICE_ID, List.of(cmd));
        assertThat(resolved.failed()).isEmpty();
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(log.getResolutionMode()).isEqualTo(McpQaResolutionMode.LIVE_METADATA);
        assertThat(log.getResolvedInVersion()).isNull();
    }

    @Test
    @DisplayName("batch triage checks expected_updated_at per row, keeps failed rows OPEN, and requires reason for IGNORED")
    void batchTriageReportsPartialFailuresAndChecksUpdatedAt() {
        Instant t1 = Instant.parse("2026-12-10T01:00:00Z");
        Instant t2 = Instant.parse("2026-12-10T02:00:00Z");
        McpQaLogPO logOk = openLog("log-ok", t1, t1);
        McpQaLogPO logStale = openLog("log-stale", t1, t2);
        when(qaLogDAO.lockById("log-ok")).thenReturn(Optional.of(logOk));
        when(qaLogDAO.lockById("log-stale")).thenReturn(Optional.of(logStale));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        var okItem = item("log-ok", t1, McpQaTriageStatus.IGNORED, "Duplicate question already covered", List.of(), null, null);
        var staleItem = item("log-stale", t1, McpQaTriageStatus.IGNORED, "Duplicate", List.of(), null, null);
        var missingReason = item("log-ok", t1, McpQaTriageStatus.IGNORED, "  ", List.of(), null, null);

        var batch = triageService.triageBatch(SERVICE_ID, List.of(okItem, staleItem));
        assertThat(batch.updated()).extracting(McpQaLogPO::getId).containsExactly("log-ok");
        assertThat(batch.failed()).singleElement().satisfies(fail -> {
            assertThat(fail.logId()).isEqualTo("log-stale");
            assertThat(fail.code()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT.name());
        });
        assertThat(logOk.getTriageStatus()).isEqualTo(McpQaTriageStatus.IGNORED);
        assertThat(logStale.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        assertThat(triageService.triageBatch(SERVICE_ID, List.of(missingReason)).failed()).hasSize(1);
    }

    @Test
    @DisplayName("requires expected_status and expected_updated_at on every triage item and rejects missing updated_at on the row")
    void requiresExpectedStatusAndExpectedUpdatedAt() {
        Instant t1 = Instant.parse("2026-12-10T01:00:00Z");
        McpQaLogPO log = openLog("log-exp", t1, t1);
        when(qaLogDAO.lockById("log-exp")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        var missingStatus = new McpQaLogTriageService.TriageItem(
                "log-exp", null, t1, McpQaTriageStatus.IGNORED, "dup", List.of(), null, null);
        var missingUpdatedAt = new McpQaLogTriageService.TriageItem(
                "log-exp", McpQaTriageStatus.OPEN, null, McpQaTriageStatus.IGNORED, "dup", List.of(), null, null);

        var result = triageService.triageBatch(SERVICE_ID, List.of(missingStatus, missingUpdatedAt));
        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).hasSize(2);
        assertThat(result.failed()).allSatisfy(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        log.setUpdatedAt(null);
        var valid = item("log-exp", t1, McpQaTriageStatus.IGNORED, "dup", List.of(), null, null);
        var nullRow = triageService.triageBatch(SERVICE_ID, List.of(valid));
        assertThat(nullRow.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT.name()));
    }

    @Test
    @DisplayName("compares expected_updated_at without truncating to milliseconds")
    void comparesExpectedUpdatedAtWithExactInstantPrecision() {
        Instant t = Instant.parse("2026-12-10T01:00:00.123456789Z");
        Instant sameMilliDifferentNano = Instant.parse("2026-12-10T01:00:00.123456788Z");
        McpQaLogPO log = openLog("log-nano", t, t);
        when(qaLogDAO.lockById("log-nano")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        var stale = item("log-nano", sameMilliDifferentNano, McpQaTriageStatus.IGNORED, "dup", List.of(), null, null);
        var staleResult = triageService.triageBatch(SERVICE_ID, List.of(stale));
        assertThat(staleResult.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT.name()));
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        var exact = item("log-nano", t, McpQaTriageStatus.IGNORED, "dup", List.of(), null, null);
        var exactResult = triageService.triageBatch(SERVICE_ID, List.of(exact));
        assertThat(exactResult.failed()).isEmpty();
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.IGNORED);
    }

    @Test
    @DisplayName("requires MCP_SERVICE EDIT permission before processing any row")
    void requiresEditPermission() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
                .when(permissionService).requireMcpService(SERVICE_ID, Permission.EDIT);

        assertThatThrownBy(() -> triageService.triageBatch(SERVICE_ID, List.of()))
                .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
    }

    @Test
    @DisplayName("rejects live table in the same datasource when it is outside the active published frozen tables")
    void rejectsLiveTableOutsidePublishedFrozenTablesEvenInSameDatasource() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO secretLog = openLog("log-secret", logCreated, logCreated);
        McpQaLogPO allowedLog = openLog("log-allowed", logCreated, logCreated);
        when(qaLogDAO.lockById("log-secret")).thenReturn(Optional.of(secretLog));
        when(qaLogDAO.lockById("log-allowed")).thenReturn(Optional.of(allowedLog));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        activate(snapshot("snap-14", 14, content(importedScope(DS_ID,
                new McpResolvedTable(DS_ID, "mes", "t_orders")))));

        TableInfoPO secret = table("tbl-secret", "mes", "t_hr_salary");
        TableInfoPO allowed = table("tbl-allowed", "mes", "t_orders");
        when(tableInfoDAO.findById("tbl-secret")).thenReturn(Optional.of(secret));
        when(tableInfoDAO.findById("tbl-allowed")).thenReturn(Optional.of(allowed));
        String secretRef = TableService.tableFingerprint(secret);
        String allowedRef = TableService.tableFingerprint(allowed);
        revisionRegistry.record(ObjectType.TABLE, "tbl-secret", DS_ID, null, "old", secretRef, IndexSyncStatus.SYNCED);
        revisionRegistry.record(ObjectType.TABLE, "tbl-allowed", DS_ID, null, "old", allowedRef, IndexSyncStatus.SYNCED);

        var secretResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-secret", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TABLE, "tbl-secret", secretRef)), null, "get_table_info")));
        assertThat(secretResult.updated()).isEmpty();
        assertThat(secretResult.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(secretLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        var allowedResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-allowed", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TABLE, "tbl-allowed", allowedRef)), null, "get_table_info")));
        assertThat(allowedResult.failed()).isEmpty();
        assertThat(allowedLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(allowedLog.getResolutionMode()).isEqualTo(McpQaResolutionMode.LIVE_METADATA);
    }

    @Test
    @DisplayName("verifies live table scope strictly against the active published snapshot's schema scope")
    void verifiesLiveTableAgainstPublishedSchemaScope() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO inSchemaLog = openLog("log-mes", logCreated, logCreated);
        McpQaLogPO otherSchemaLog = openLog("log-hr", logCreated, logCreated);
        McpQaLogPO defaultSchemaLog = openLog("log-default", logCreated, logCreated);
        when(qaLogDAO.lockById("log-mes")).thenReturn(Optional.of(inSchemaLog));
        when(qaLogDAO.lockById("log-hr")).thenReturn(Optional.of(otherSchemaLog));
        when(qaLogDAO.lockById("log-default")).thenReturn(Optional.of(defaultSchemaLog));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        activate(snapshot("snap-14", 14, content(schemaScope(DS_ID, "mes"))));
        DataSourcePO ds = new DataSourcePO();
        ds.setId(DS_ID);
        ds.setDefaultSchema("mes");
        when(dataSourceDAO.findById(DS_ID)).thenReturn(Optional.of(ds));

        TableInfoPO mesTable = table("tbl-mes", "mes", "t_orders");
        TableInfoPO hrTable = table("tbl-hr", "hr", "t_salaries");
        TableInfoPO defaultTable = table("tbl-default", null, "t_batches");
        when(tableInfoDAO.findById("tbl-mes")).thenReturn(Optional.of(mesTable));
        when(tableInfoDAO.findById("tbl-hr")).thenReturn(Optional.of(hrTable));
        when(tableInfoDAO.findById("tbl-default")).thenReturn(Optional.of(defaultTable));
        String mesRef = TableService.tableFingerprint(mesTable);
        String hrRef = TableService.tableFingerprint(hrTable);
        String defaultRef = TableService.tableFingerprint(defaultTable);
        revisionRegistry.record(ObjectType.TABLE, "tbl-mes", DS_ID, null, "old", mesRef, IndexSyncStatus.SYNCED);
        revisionRegistry.record(ObjectType.TABLE, "tbl-hr", DS_ID, null, "old", hrRef, IndexSyncStatus.SYNCED);
        revisionRegistry.record(ObjectType.TABLE, "tbl-default", DS_ID, null, "old", defaultRef, IndexSyncStatus.SYNCED);

        var hrResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-hr", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TABLE, "tbl-hr", hrRef)), null, "get_table_info")));
        assertThat(hrResult.updated()).isEmpty();
        assertThat(hrResult.failed()).hasSize(1);
        assertThat(otherSchemaLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        var mesResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-mes", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TABLE, "tbl-mes", mesRef)), null, "get_table_info")));
        assertThat(mesResult.failed()).isEmpty();

        var defaultResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-default", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TABLE, "tbl-default", defaultRef)), null, "get_table_info")));
        assertThat(defaultResult.failed()).isEmpty();
    }

    @Test
    @DisplayName("requires an active published snapshot before live metadata resolution can verify scope")
    void requiresActivePublishedSnapshotForLiveMetadata() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-nosnap", logCreated, logCreated);
        when(qaLogDAO.lockById("log-nosnap")).thenReturn(Optional.of(log));

        TableInfoPO table = table("tbl-1", "mes", "t_orders");
        when(tableInfoDAO.findById("tbl-1")).thenReturn(Optional.of(table));
        String ref = TableService.tableFingerprint(table);
        revisionRegistry.record(ObjectType.TABLE, "tbl-1", DS_ID, null, "old", ref, IndexSyncStatus.SYNCED);

        servicePO.setActiveVersionId(null);
        var cmd = item("log-nosnap", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TABLE, "tbl-1", ref)), null, "get_table_info");
        assertThat(triageService.triageBatch(SERVICE_ID, List.of(cmd)).failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));

        servicePO.setActiveVersionId("snap-14");
        when(snapshotDAO.findById("snap-14")).thenReturn(Optional.empty());
        assertThat(triageService.triageBatch(SERVICE_ID, List.of(cmd)).failed()).hasSize(1);
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    @Test
    @DisplayName("verifies term subject strictly against the active published snapshot's subject scopes")
    void verifiesTermSubjectAgainstPublishedSubjectScope() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO outsideLog = openLog("log-term-out", logCreated, logCreated);
        McpQaLogPO insideLog = openLog("log-term-in", logCreated, logCreated);
        when(qaLogDAO.lockById("log-term-out")).thenReturn(Optional.of(outsideLog));
        when(qaLogDAO.lockById("log-term-in")).thenReturn(Optional.of(insideLog));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        activate(snapshot("snap-14", 14, content(subjectScope(OTHER_SUBJECT_ID))));

        TermPO outsideTerm = new TermPO();
        outsideTerm.setId("term-out");
        outsideTerm.setSubjectId(SUBJECT_ID);
        outsideTerm.setName("FPY");
        outsideTerm.setDescription("first pass yield");
        TermPO insideTerm = new TermPO();
        insideTerm.setId("term-in");
        insideTerm.setSubjectId(OTHER_SUBJECT_ID);
        insideTerm.setName("OEE");
        insideTerm.setDescription("overall equipment effectiveness");
        when(termDAO.findById("term-out")).thenReturn(Optional.of(outsideTerm));
        when(termDAO.findById("term-in")).thenReturn(Optional.of(insideTerm));
        String outsideRef = TermService.termFingerprint(outsideTerm);
        String insideRef = TermService.termFingerprint(insideTerm);
        revisionRegistry.record(ObjectType.TERM, "term-out", null, SUBJECT_ID, "", outsideRef, IndexSyncStatus.SYNCED);
        revisionRegistry.record(ObjectType.TERM, "term-in", null, OTHER_SUBJECT_ID, "", insideRef, IndexSyncStatus.SYNCED);

        var outsideResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-term-out", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TERM, "term-out", outsideRef)), null, "search_tables_and_terms")));
        assertThat(outsideResult.updated()).isEmpty();
        assertThat(outsideResult.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(outsideLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        var insideResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-term-in", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TERM, "term-in", insideRef)), null, "search_tables_and_terms")));
        assertThat(insideResult.failed()).isEmpty();
        assertThat(insideLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
    }

    private static TableInfoPO table(String id, String schema, String name) {
        TableInfoPO table = new TableInfoPO();
        table.setId(id);
        table.setDataSourceId(DS_ID);
        table.setSchema(schema);
        table.setName(name);
        return table;
    }

    private static McpServiceSnapshot.TableRelationDraft relationDraft(
            String relationId, String factColumn, String dimensionColumn, String owner, int revision) {
        return new McpServiceSnapshot.TableRelationDraft(SUBJECT_ID, "tbl-orders", DS_ID, "mes", "t_orders",
                factColumn, "tbl-customers", DS_ID, "mes", "t_customers", dimensionColumn,
                "MANY_TO_ONE", owner, revision, relationId, false, false);
    }

    @Test
    @DisplayName("matches snapshot table relations by relation id and exact hashed fields")
    void matchesSnapshotTableRelationsByIdAndFields() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO missingLog = openLog("log-rel-missing", logCreated, logCreated);
        McpQaLogPO presentLog = openLog("log-rel-present", logCreated, logCreated);
        when(qaLogDAO.lockById("log-rel-missing")).thenReturn(Optional.of(missingLog));
        when(qaLogDAO.lockById("log-rel-present")).thenReturn(Optional.of(presentLog));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        McpServiceSnapshot.TableRelationDraft rel1 = relationDraft("rel-1", "order_id", "id", "team-a", 1);
        McpServiceSnapshot.TableRelationDraft rel2 = relationDraft("rel-2", "customer_id", "id", "team-a", 2);
        String rel1Hash = McpQaLogTriageService.tableRelationSnapshotHash(
                "rel-1", SUBJECT_ID, "tbl-orders", "order_id", "tbl-customers", "id", "MANY_TO_ONE", "team-a", 1);
        String rel2Hash = McpQaLogTriageService.tableRelationSnapshotHash(
                "rel-2", SUBJECT_ID, "tbl-orders", "customer_id", "tbl-customers", "id", "MANY_TO_ONE", "team-a", 2);
        String rel3Hash = McpQaLogTriageService.tableRelationSnapshotHash(
                "rel-3", SUBJECT_ID, "tbl-orders", "order_id", "tbl-customers", "id", "MANY_TO_ONE", "team-a", 1);

        assertThat(rel1Hash).hasSize(64).isNotEqualTo(rel2Hash).isNotEqualTo(rel3Hash);
        McpServiceSnapshot.SnapshotContent content = content(subjectScope(SUBJECT_ID));
        content.setRelations(List.of(rel1, rel2));

        revisionRegistry.record(ObjectType.TABLE_RELATION, "rel-2", null, SUBJECT_ID, "old", rel2Hash, IndexSyncStatus.NOT_APPLICABLE);
        revisionRegistry.record(ObjectType.TABLE_RELATION, "rel-3", null, SUBJECT_ID, "old", rel3Hash, IndexSyncStatus.NOT_APPLICABLE);
        activate(snapshot("snap-14", 14, content));

        var missingResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-rel-missing", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TABLE_RELATION, "rel-3", rel3Hash)), "snap-14", "search_tables_and_terms")));
        assertThat(missingResult.updated()).isEmpty();
        assertThat(missingResult.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(missingLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        var presentResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-rel-present", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.TABLE_RELATION, "rel-2", rel2Hash)), "snap-14", "search_tables_and_terms")));
        assertThat(presentResult.failed()).isEmpty();
        assertThat(presentLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(presentLog.getResolutionMode()).isEqualTo(McpQaResolutionMode.PUBLISHED_SNAPSHOT);
        assertThat(presentLog.getResolutionEvidence()).contains(rel2Hash);
    }

    private static OntologyGraph.Node conceptNode(String definition) {
        return new OntologyGraph.Node(SUBJECT_ID, "con-1", "order", "Order", definition,
                List.of("b", "a"), "tbl-orders", "id", "code");
    }

    @Test
    @DisplayName("verifies concepts with long definitions via direct snapshot hash comparison")
    void verifiesLongConceptDefinitionHashInPublishedSnapshot() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-concept-long", logCreated, logCreated);
        when(qaLogDAO.lockById("log-concept-long")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        OntologyGraph.Node node = conceptNode("D".repeat(240));
        String afterRef = McpQaLogTriageService.conceptSnapshotHash(node);
        assertThat(afterRef).hasSize(64);
        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, "0", afterRef, IndexSyncStatus.NOT_APPLICABLE);
        activate(snapshot("snap-14", 14, contentWithOntology(List.of(node), List.of())));

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-concept-long", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", afterRef)), "snap-14", "search_semantics")));
        assertThat(result.failed()).isEmpty();
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(log.getResolvedInVersion()).isEqualTo(14);
        assertThat(log.getResolutionEvidence()).contains(afterRef);
    }

    @Test
    @DisplayName("rejects a concept description edit until it is republished, then resolves on the new active snapshot")
    void requiresRepublishAfterConceptDescriptionEdit() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-concept-repub", logCreated, logCreated);
        log.setSnapshotVersion(2);
        when(qaLogDAO.lockById("log-concept-repub")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        OntologyGraph.Node oldNode = conceptNode("old definition");
        OntologyGraph.Node newNode = conceptNode("new definition that fixes the answer");
        String afterRef = McpQaLogTriageService.conceptSnapshotHash(newNode);
        revisionRegistry.record(ObjectType.CONCEPT, "con-1", null, SUBJECT_ID, "0", afterRef, IndexSyncStatus.NOT_APPLICABLE);

        McpServiceSnapshotPO v2 = snapshot("snap-2", 2, contentWithOntology(List.of(oldNode), List.of()));
        activate(v2);

        var stalePublish = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-concept-repub", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", afterRef)), "snap-2", "search_semantics")));
        assertThat(stalePublish.updated()).isEmpty();
        assertThat(stalePublish.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        McpServiceSnapshotPO v3 = snapshot("snap-3", 3, contentWithOntology(List.of(newNode), List.of()));
        activate(v3, v2);

        var staleSnapshotId = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-concept-repub", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", afterRef)), "snap-2", "search_semantics")));
        assertThat(staleSnapshotId.failed()).hasSize(1);
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        var republished = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-concept-repub", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT, "con-1", afterRef)), "snap-3", "search_semantics")));
        assertThat(republished.failed()).isEmpty();
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(log.getResolvedInVersion()).isEqualTo(3);
        assertThat(log.getVerifiedInVersion()).isEqualTo(3);
        assertThat(log.getResolutionEvidence()).contains(afterRef).contains("snap-3");
    }

    @Test
    @DisplayName("verifies concept relations by hashing the full snapshot edge and rejects mutated definitions")
    void verifiesConceptRelationSnapshotHashByEdge() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-crel", logCreated, logCreated);
        when(qaLogDAO.lockById("log-crel")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        OntologyGraph.Edge edge = new OntologyGraph.Edge(SUBJECT_ID, "crel-1", "con-a", "con-b", "has",
                ConceptRelation.Cardinality.MANY_TO_ONE, "order belongs to customer", "rel-1");
        OntologyGraph.Edge mutated = new OntologyGraph.Edge(SUBJECT_ID, "crel-1", "con-a", "con-b", "has",
                ConceptRelation.Cardinality.MANY_TO_ONE, "mutated definition", "rel-1");
        String afterRef = McpQaLogTriageService.conceptRelationSnapshotHash(edge);
        assertThat(afterRef).hasSize(64)
                .isNotEqualTo(McpQaLogTriageService.conceptRelationSnapshotHash(mutated));
        revisionRegistry.record(ObjectType.CONCEPT_RELATION, "crel-1", null, SUBJECT_ID, "0", afterRef, IndexSyncStatus.NOT_APPLICABLE);

        McpServiceSnapshotPO v13 = snapshot("snap-13", 13, contentWithOntology(List.of(), List.of(mutated)));
        activate(v13);
        var mutatedResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-crel", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT_RELATION, "crel-1", afterRef)), "snap-13", "search_semantics")));
        assertThat(mutatedResult.updated()).isEmpty();
        assertThat(mutatedResult.failed()).hasSize(1);
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        McpServiceSnapshotPO v14 = snapshot("snap-14", 14, contentWithOntology(List.of(), List.of(edge)));
        activate(v14, v13);
        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-crel", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.CONCEPT_RELATION, "crel-1", afterRef)), "snap-14", "search_semantics")));
        assertThat(result.failed()).isEmpty();
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(log.getResolutionEvidence()).contains(afterRef);
    }

    @Test
    @DisplayName("rejects snapshot-backed facts whose subject is outside the active published snapshot subject scopes")
    void rejectsSnapshotFactSubjectOutsidePublishedScope() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-subject-scope", logCreated, logCreated);
        when(qaLogDAO.lockById("log-subject-scope")).thenReturn(Optional.of(log));

        McpServiceSnapshotPO v14 = snapshot("snap-14", 14, contentWithMetricRevision("m-1", 2));
        activate(v14);
        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "1", "2", IndexSyncStatus.NOT_APPLICABLE);

        var result = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-subject-scope", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "2")), "snap-14", "query_metric")));
        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    private static McpServiceSnapshot.SnapshotContent contentWithMetricRevision(String metricId, int revision) {
        McpServiceSnapshot.SnapshotContent content = content(schemaScope(DS_ID, "mes"));
        McpServiceSnapshot.MetricDraft metric = new McpServiceSnapshot.MetricDraft(
                metricId, SUBJECT_ID, DS_ID, "fpy", "FPY", "desc", List.of(), null,
                "day", "ts", "UTC", List.of(), List.of(), "sum(ok)/count(*)",
                "mes", "t_pass", null, List.of(), 30, 1000, revision);
        content.setMetrics(List.of(metric));
        return content;
    }

    @Test
    @DisplayName("rejects RESOLVED without after_ref binding the exact verified revision")
    void requiresBoundAfterRefForResolved() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-noref", logCreated, logCreated);
        when(qaLogDAO.lockById("log-noref")).thenReturn(Optional.of(log));

        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "1", "2", IndexSyncStatus.NOT_APPLICABLE);

        var legacyTwoArg = item("log-noref", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(new McpQaLogTriageService.ChangeRef(ObjectType.METRIC, "m-1")), "snap-14", "query_metric");
        var blankRef = item("log-noref", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "  ")), "snap-14", "query_metric");

        var result = triageService.triageBatch(SERVICE_ID, List.of(legacyTwoArg, blankRef));
        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).hasSize(2);
        assertThat(result.failed()).allSatisfy(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    @Test
    @DisplayName("rejects RESOLVED when check_entry is missing or blank")
    void requiresNonBlankCheckEntryForResolved() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-nocheck", logCreated, logCreated);
        when(qaLogDAO.lockById("log-nocheck")).thenReturn(Optional.of(log));

        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "1", "2", IndexSyncStatus.NOT_APPLICABLE);

        var missing = item("log-nocheck", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "2")), "snap-14", null);
        var blank = item("log-nocheck", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "2")), "snap-14", "   ");

        var result = triageService.triageBatch(SERVICE_ID, List.of(missing, blank));
        assertThat(result.updated()).isEmpty();
        assertThat(result.failed()).hasSize(2);
        assertThat(result.failed()).allSatisfy(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    @Test
    @DisplayName("rejects a change reference when the object was edited again after the verified after_ref")
    void rejectsWhenObjectEditedAgainAfterVerifiedAfterRef() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO log = openLog("log-newer", logCreated, logCreated);
        when(qaLogDAO.lockById("log-newer")).thenReturn(Optional.of(log));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "1", "2", IndexSyncStatus.NOT_APPLICABLE);
        revisionRegistry.record(ObjectType.METRIC, "m-1", DS_ID, SUBJECT_ID, "2", "3", IndexSyncStatus.NOT_APPLICABLE);
        McpServiceSnapshotPO v14 = snapshotWithMetric("snap-14", 14, "m-1", 3, "prompt");
        activate(v14);

        var staleBinding = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-newer", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "2")), "snap-14", "query_metric")));
        assertThat(staleBinding.updated()).isEmpty();
        assertThat(staleBinding.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        var exactBinding = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-newer", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.METRIC, "m-1", "3")), "snap-14", "query_metric")));
        assertThat(exactBinding.failed()).isEmpty();
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(log.getResolutionEvidence()).contains("\"after_ref\":\"3\"");
    }

    @Test
    @DisplayName("rejects a stale live after_ref, rejects a newer edit, and accepts only the current verified fingerprint")
    void rejectsLiveFactWhenMetadataChangedAgainAfterBoundRef() {
        Instant logCreated = Instant.now().minusSeconds(60);
        McpQaLogPO staleLog = openLog("log-live-stale", logCreated, logCreated);
        McpQaLogPO currentLog = openLog("log-live-current", logCreated, logCreated);
        McpQaLogPO driftLog = openLog("log-live-drift", logCreated, logCreated);
        when(qaLogDAO.lockById("log-live-stale")).thenReturn(Optional.of(staleLog));
        when(qaLogDAO.lockById("log-live-current")).thenReturn(Optional.of(currentLog));
        when(qaLogDAO.lockById("log-live-drift")).thenReturn(Optional.of(driftLog));
        when(qaLogDAO.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        activate(snapshot("snap-14", 14, content(schemaScope(DS_ID, "mes"))));
        TableInfoPO table = table("tbl-1", "mes", "t_orders");
        ColumnInfoPO col = new ColumnInfoPO();
        col.setId("col-1");
        col.setTableId("tbl-1");
        col.setName("status");
        ColumnValuePO valueA = columnValue("val-a", "A");
        ColumnValuePO valueB = columnValue("val-b", "B");
        when(tableInfoDAO.findById("tbl-1")).thenReturn(Optional.of(table));
        when(columnInfoDAO.findById("col-1")).thenReturn(Optional.of(col));
        when(columnValueDAO.findByColumnId("col-1")).thenReturn(List.of(valueB));

        String fingerprintA = McpQaLogTriageService.columnValuesFingerprint(List.of(valueA));
        String fingerprintB = McpQaLogTriageService.columnValuesFingerprint(List.of(valueB));
        revisionRegistry.record(ObjectType.COLUMN_VALUE, "col-1", DS_ID, null, "start", fingerprintA, IndexSyncStatus.SYNCED);
        revisionRegistry.record(ObjectType.COLUMN_VALUE, "col-1", DS_ID, null, fingerprintA, fingerprintB, IndexSyncStatus.SYNCED);

        var staleResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-live-stale", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.COLUMN_VALUE, "col-1", fingerprintA)), null, "search_tables_and_terms")));
        assertThat(staleResult.updated()).isEmpty();
        assertThat(staleResult.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(staleLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        var currentResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-live-current", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.COLUMN_VALUE, "col-1", fingerprintB)), null, "search_tables_and_terms")));
        assertThat(currentResult.failed()).isEmpty();
        assertThat(currentLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(currentLog.getResolutionEvidence()).contains(fingerprintB);

        when(columnValueDAO.findByColumnId("col-1")).thenReturn(List.of(valueA));
        var driftResult = triageService.triageBatch(SERVICE_ID, List.of(item(
                "log-live-drift", logCreated, McpQaTriageStatus.RESOLVED, null,
                List.of(change(ObjectType.COLUMN_VALUE, "col-1", fingerprintB)), null, "search_tables_and_terms")));
        assertThat(driftResult.updated()).isEmpty();
        assertThat(driftResult.failed()).singleElement().satisfies(fail ->
                assertThat(fail.code()).isEqualTo(ErrorCode.INVALID_PARAMETER.name()));
        assertThat(driftLog.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    private static ColumnValuePO columnValue(String id, String value) {
        ColumnValuePO po = new ColumnValuePO();
        po.setId(id);
        po.setDataSourceId(DS_ID);
        po.setTableId("tbl-1");
        po.setColumnId("col-1");
        po.setValue(value);
        po.setSynonyms(List.of());
        return po;
    }
}
