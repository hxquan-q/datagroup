package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpQaResolutionMode;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.param.ReportQuerySessionArgs;
import com.dati.mcp.domain.service.McpQaLogService;
import com.dati.mcp.domain.service.McpQaLogTriageService;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.service.AssistantProposalRegistry;
import com.dati.semantic.domain.service.AssistantProposalService;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.PlatformAssistantTools;
import com.dati.semantic.domain.service.SubjectService;
import com.dati.semantic.repository.dao.AssistantProposalDAO;
import com.dati.semantic.repository.po.AssistantProposalPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.aop.framework.Advised;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:qa-triage-loop;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@DisplayName("QA log triage end-to-end Flyway V17, live column value fix, and dual-snapshot metric fix tests")
class QaTriageWorkflowIntegrationTest {

    private static final String OWNER = "qa-loop-owner";

    @Autowired private DataSourceDAO dataSources;
    @Autowired private TableInfoDAO tables;
    @Autowired private ColumnInfoDAO columns;
    @Autowired private SubjectService subjects;
    @Autowired private MetricService metrics;
    @Autowired private ColumnService columnService;
    @Autowired private McpServiceService mcpServices;
    @Autowired private McpServicePublishService publisher;
    @Autowired private McpQaLogService qaLogService;
    @Autowired private McpQaLogDAO qaLogDAO;
    @Autowired private McpServiceDAO serviceDAO;
    @Autowired private AssistantProposalRegistry registry;
    @Autowired private AssistantProposalService proposalService;
    @Autowired private AssistantProposalDAO proposalDAO;
    @Autowired private PlatformAssistantTools platformTools;
    @Autowired private PlatformTransactionManager txManager;

    private String dsId;
    private String tableId;
    private String columnId;
    private String subjectId;
    private String metricId;
    private String serviceId;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(OWNER);
        user.setName("admin");
        user.setRole(UserRole.ADMIN);
        RequestContext.setUser(user);

        DataSourcePO ds = new DataSourcePO();
        ds.setName("MES-" + suffix());
        ds.setType(DbType.MYSQL);
        ds.setJdbcUrl("jdbc:mysql://db.example:3306/mes");
        ds.setUserName("reader");
        ds.setDefaultSchema("mes");
        ds.setCreatedBy(OWNER);
        dsId = dataSources.save(ds).getId();

        TableInfoPO tbl = new TableInfoPO();
        tbl.setDataSourceId(dsId);
        tbl.setSchema("mes");
        tbl.setName("t_orders_" + suffix());
        tbl.setCreatedBy(OWNER);
        tableId = tables.save(tbl).getId();

        ColumnInfoPO col = new ColumnInfoPO();
        col.setTableId(tableId);
        col.setName("status");
        col.setColumnType("INT");
        col.setExtractValueEnabled(true);
        col.setCreatedBy(OWNER);
        columnId = columns.save(col).getId();

        Subject subj = new Subject();
        subj.setName("Production-" + suffix());
        subj.setDatasourceId(dsId);
        subj.setCreatedBy(OWNER);
        subj.setUpdatedBy(OWNER);
        subjectId = subjects.createSubject(subj).getId();
        subjects.addTableToSubject(subjectId, tableId);

        Metric m = new Metric();
        m.setCode("order_cnt_" + suffix());
        m.setName("Order Count");
        m.setFactSchema("mes");
        m.setFactTableName(tbl.getName());
        m.setMeasureExpression("COUNT(*)");
        m.setCreatedBy(OWNER);
        m.setUpdatedBy(OWNER);
        metricId = metrics.createMetric(subjectId, m).getId();

        McpService svc = new McpService();
        svc.setCode("qa-svc-" + suffix());
        svc.setName("QA Service");
        svc.setCreatedBy(OWNER);
        svc.setUpdatedBy(OWNER);
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId(subjectId);
        serviceId = mcpServices.createMcpService(svc, List.of(scope));
        publisher.publish(serviceId, "v1 initial");
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("live column_value_upsert via assistant resolves QA log with LIVE_METADATA and null version")
    void liveColumnValueFixResolvesQaLog() {
        McpQaLogPO log = qaLogService.record(serviceId, 1, "10.0.0.1", "10.0.0.1", "Cursor", null, "Cursor/1.0",
                new ReportQuerySessionArgs("What is status 3?", "Unknown status 3", "Cursor", "partial", "status=3 undefined"));
        assertThat(log.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        // Assistant reads the QA log
        String listed = platformTools.listQaLogs(serviceId, List.of(log.getId()), null, null, null, 10);
        assertThat(listed).contains(log.getId()).contains("Untrusted client/user QA evidence");

        // Stage 1: assistant drafts column_value_upsert -> user confirms
        var upsertDraft = registry.propose("column_value_upsert", columnId,
                JsonUtils.parseJson("""
                    {"value":"3","synonyms":["rework pending inspection"]}
                    """), "document status 3");
        proposalService.decide(OWNER, store(upsertDraft), true, null);

        // Stage 3: assistant drafts qa_log_triage (auto-binds server-recorded after_ref) -> user confirms
        var triageDraft = registry.propose("qa_log_triage", log.getId(),
                JsonUtils.parseJson("""
                    {"target_status":"RESOLVED",
                     "changes":[{"object_type":"COLUMN_VALUE","object_id":"%s"}],
                     "check_entry":"search_tables_and_terms"}
                    """.formatted(columnId)), "verified live enum");
        proposalService.decide(OWNER, store(triageDraft), true, null);

        McpQaLogPO closed = qaLogDAO.findById(log.getId()).orElseThrow();
        assertThat(closed.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(closed.getResolutionMode()).isEqualTo(McpQaResolutionMode.LIVE_METADATA);
        assertThat(closed.getResolvedInVersion()).isNull();
        assertThat(closed.getResolutionEvidence()).contains("SYNCED").contains("search_tables_and_terms");
    }

    @Test
    @DisplayName("re-editing fixed object between qa_log_triage draft and user confirmation rejects stale closure")
    void staleFixEditedBeforeConfirmationIsRejected() {
        McpQaLogPO log = qaLogService.record(serviceId, 1, "10.0.0.1", "10.0.0.1", "Cursor", null, "Cursor/1.0",
                new ReportQuerySessionArgs("What is status 9?", "Unknown status 9", "Cursor", "partial", "status=9 undefined"));

        // Fix #1 applied and verified -> assistant drafts qa_log_triage bound to fix #1's after_ref
        var fix1 = registry.propose("column_value_upsert", columnId,
                JsonUtils.parseJson("""
                    {"value":"9","synonyms":["initial label"]}
                    """), "add status 9");
        proposalService.decide(OWNER, store(fix1), true, null);

        var triageDraft = registry.propose("qa_log_triage", log.getId(),
                JsonUtils.parseJson("""
                    {"target_status":"RESOLVED",
                     "changes":[{"object_type":"COLUMN_VALUE","object_id":"%s"}],
                     "check_entry":"search_tables_and_terms"}
                    """.formatted(columnId)), "verified fix 1");
        String triageProposalId = store(triageDraft);

        // Concurrent unverified edit #2 happens BEFORE admin confirms the triage proposal
        var fix2 = registry.propose("column_value_upsert", columnId,
                JsonUtils.parseJson("""
                    {"value":"9","synonyms":["changed label after verify"]}
                    """), "modify status 9 again");
        proposalService.decide(OWNER, store(fix2), true, null);

        // Confirming triage proposal bound to fix #1 MUST fail instead of silently closing on unverified fix #2
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> proposalService.decide(OWNER, triageProposalId, true, null))
                .hasMessageContaining("after_ref");

        McpQaLogPO stillOpen = qaLogDAO.findById(log.getId()).orElseThrow();
        assertThat(stillOpen.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
    }

    @Test
    @DisplayName("metric fixed in v2 and verified on v3 after an unrelated publish records fixed v2 and verified v3")
    void dualSnapshotMetricFixAndLaterPromptPublish() {
        McpQaLogPO log = qaLogService.record(serviceId, 1, "10.0.0.1", "10.0.0.1", "Cursor", null, "Cursor/1.0",
                new ReportQuerySessionArgs("Order count?", "Wrong desc", "Cursor", "partial", "order count description wrong"));

        // Stage 1: update metric -> publish v2 via assistant mcp_publish
        var metricDraft = registry.propose("metric", metricId,
                JsonUtils.parseJson("""
                    {"field":"description","value":"Count of valid orders"}
                    """), "clarify metric description");
        proposalService.decide(OWNER, store(metricDraft), true, null);

        var pubV2 = registry.propose("mcp_publish", serviceId,
                JsonUtils.parseJson("""
                    {"release_note":"v2 fix metric"}
                    """), "publish v2");
        String snapV2Id = proposalService.decide(OWNER, store(pubV2), true, null).resultId();
        assertThat(snapV2Id).isNotBlank();

        // Unrelated v3 publish (toggle a prebuilt tool)
        var toggle = registry.propose("mcp_tool_toggle", serviceId,
                JsonUtils.parseJson("""
                    {"tool_type":"EXECUTE_SQL","enabled":true}
                    """), "enable sql");
        proposalService.decide(OWNER, store(toggle), true, null);
        McpServiceSnapshot v3 = publisher.publish(serviceId, "v3 unrelated tool change");
        assertThat(v3.getVersionNumber()).isEqualTo(3);

        // Stage 3: verify on active v3 and close QA log
        var triageDraft = registry.propose("qa_log_triage", log.getId(),
                JsonUtils.parseJson("""
                    {"target_status":"RESOLVED",
                     "changes":[{"object_type":"METRIC","object_id":"%s"}],
                     "verified_snapshot_id":"%s",
                     "check_entry":"query_metric"}
                    """.formatted(metricId, v3.getId())), "verified on v3");
        proposalService.decide(OWNER, store(triageDraft), true, null);

        McpQaLogPO closed = qaLogDAO.findById(log.getId()).orElseThrow();
        assertThat(closed.getTriageStatus()).isEqualTo(McpQaTriageStatus.RESOLVED);
        assertThat(closed.getResolutionMode()).isEqualTo(McpQaResolutionMode.PUBLISHED_SNAPSHOT);
        assertThat(closed.getResolvedInVersion()).isEqualTo(2);
        assertThat(closed.getVerifiedInVersion()).isEqualTo(3);
        var evidenceJson = JsonUtils.parseJson(closed.getResolutionEvidence());
        assertThat(evidenceJson.path("changes").get(0).path("fixed_snapshot_id").asText()).isEqualTo(snapV2Id);
        assertThat(evidenceJson.path("changes").get(0).path("fixed_version").asInt()).isEqualTo(2);
        assertThat(evidenceJson.path("verification").path("verified_snapshot_id").asText()).isEqualTo(v3.getId());
        assertThat(evidenceJson.path("verification").path("verified_version").asInt()).isEqualTo(3);
        assertThat(evidenceJson.path("verification").path("check_entry").asText()).isEqualTo("query_metric");
    }

    @Test
    @DisplayName("concurrent disable committed before the service lock rejects live metadata closure and keeps QA log OPEN")
    void concurrentDisableBeforeServiceLockIsRejected() {
        McpQaLogPO log = qaLogService.record(serviceId, 1, "10.0.0.1", "10.0.0.1", "Cursor", null, "Cursor/1.0",
                new ReportQuerySessionArgs("What is status 3?", "Unknown status 3", "Cursor", "partial", "status=3 undefined"));

        var upsertDraft = registry.propose("column_value_upsert", columnId,
                JsonUtils.parseJson("""
                    {"value":"3","synonyms":["rework pending inspection"]}
                    """), "document status 3");
        proposalService.decide(OWNER, store(upsertDraft), true, null);

        var triageDraft = registry.propose("qa_log_triage", log.getId(),
                JsonUtils.parseJson("""
                    {"target_status":"RESOLVED",
                     "changes":[{"object_type":"COLUMN_VALUE","object_id":"%s"}],
                     "check_entry":"search_tables_and_terms"}
                    """.formatted(columnId)), "verified live enum");
        String triageProposalId = store(triageDraft);

        AtomicBoolean fired = new AtomicBoolean(false);
        MethodInterceptor interceptor = invocation -> {
            if ("lockById".equals(invocation.getMethod().getName()) && fired.compareAndSet(false, true)) {
                runRequiresNew(() -> publisher.disable(serviceId));
            }
            return invocation.proceed();
        };
        Advised advised = (Advised) serviceDAO;
        advised.addAdvice(0, interceptor);
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> proposalService.decide(OWNER, triageProposalId, true, null))
                    .isInstanceOf(DatiException.class)
                    .hasMessageContaining("PUBLISHED");
        } finally {
            advised.removeAdvice(interceptor);
        }

        assertThat(fired.get()).isTrue();
        assertThat(serviceDAO.findById(serviceId).orElseThrow().getStatus()).isEqualTo(McpServiceStatus.DISABLED);
        assertThat(qaLogDAO.findById(log.getId()).orElseThrow().getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(proposalDAO.findById(triageProposalId).orElseThrow().getStatus())
                .isEqualTo(AssistantProposalPO.Status.PENDING);
    }

    @Test
    @DisplayName("concurrent publish committed before the service lock rejects a stale verified_snapshot_id and keeps QA log OPEN")
    void concurrentPublishBeforeServiceLockIsRejected() {
        McpQaLogPO log = qaLogService.record(serviceId, 1, "10.0.0.1", "10.0.0.1", "Cursor", null, "Cursor/1.0",
                new ReportQuerySessionArgs("Order count?", "Wrong desc", "Cursor", "partial", "order count description wrong"));

        var metricDraft = registry.propose("metric", metricId,
                JsonUtils.parseJson("""
                    {"field":"description","value":"Count of valid orders"}
                    """), "clarify metric description");
        proposalService.decide(OWNER, store(metricDraft), true, null);

        var pubV2 = registry.propose("mcp_publish", serviceId,
                JsonUtils.parseJson("""
                    {"release_note":"v2 fix metric"}
                    """), "publish v2");
        String snapV2Id = proposalService.decide(OWNER, store(pubV2), true, null).resultId();
        assertThat(snapV2Id).isNotBlank();

        var triageDraft = registry.propose("qa_log_triage", log.getId(),
                JsonUtils.parseJson("""
                    {"target_status":"RESOLVED",
                     "changes":[{"object_type":"METRIC","object_id":"%s"}],
                     "verified_snapshot_id":"%s",
                     "check_entry":"query_metric"}
                    """.formatted(metricId, snapV2Id)), "verified on v2");
        String triageProposalId = store(triageDraft);

        var toggle = registry.propose("mcp_tool_toggle", serviceId,
                JsonUtils.parseJson("""
                    {"tool_type":"EXECUTE_SQL","enabled":true}
                    """), "enable sql");
        String toggleProposalId = store(toggle);

        AtomicBoolean fired = new AtomicBoolean(false);
        MethodInterceptor interceptor = invocation -> {
            if ("lockById".equals(invocation.getMethod().getName()) && fired.compareAndSet(false, true)) {
                runRequiresNew(() -> {
                    proposalService.decide(OWNER, toggleProposalId, true, null);
                    publisher.publish(serviceId, "v3 concurrent");
                });
            }
            return invocation.proceed();
        };
        Advised advised = (Advised) serviceDAO;
        advised.addAdvice(0, interceptor);
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> proposalService.decide(OWNER, triageProposalId, true, null))
                    .isInstanceOf(DatiException.class)
                    .hasMessageContaining("verified_snapshot_id");
        } finally {
            advised.removeAdvice(interceptor);
        }

        assertThat(fired.get()).isTrue();
        McpServicePO service = serviceDAO.findById(serviceId).orElseThrow();
        assertThat(service.getActiveVersionNumber()).isEqualTo(3);
        assertThat(qaLogDAO.findById(log.getId()).orElseThrow().getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(proposalDAO.findById(triageProposalId).orElseThrow().getStatus())
                .isEqualTo(AssistantProposalPO.Status.PENDING);
    }

    private void runRequiresNew(Runnable work) {
        TransactionTemplate requiresNew = new TransactionTemplate(txManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        requiresNew.executeWithoutResult(status -> work.run());
    }

    private String store(com.dati.semantic.domain.service.AssistantChatService.Proposal draft) {
        AssistantProposalPO po = new AssistantProposalPO();
        po.setCreatedBy(OWNER);
        po.setConversationId("conv-" + suffix());
        po.setTurnId("turn-" + suffix());
        po.setStatus(AssistantProposalPO.Status.PENDING);
        po.setDraft(JsonUtils.toJson(draft));
        return proposalDAO.save(po).getId();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
