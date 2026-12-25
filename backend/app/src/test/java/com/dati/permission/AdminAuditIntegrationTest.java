package com.dati.permission;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.db.DbType;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.RowPermissionChangedEvent;
import com.dati.permission.domain.service.RowPermissionAuditService;
import com.dati.permission.repository.dao.AdminAuditLogDAO;
import com.dati.permission.repository.po.AdminAuditLogPO;
import com.dati.semantic.domain.service.SemanticPackageExportService;
import com.dati.semantic.domain.service.SemanticWorkbookExportService;
import com.dati.semantic.domain.service.SemanticWorkbookSigningKey;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:admin-audit;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
    "dati.network.trusted-proxies=127.0.0.1"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@RecordApplicationEvents
@DisplayName("Admin audit log integration tests")
class AdminAuditIntegrationTest {

    private static final String PROXIED_CLIENT = "203.0.113.7";
    private static final String PROXY_PEER = "127.0.0.1";

    @MockitoBean
    private JdbcMetaService jdbcMetaService;

    @Autowired
    private MockMvc http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private DataSourceService dataSources;

    @MockitoSpyBean
    private AdminAuditLogDAO auditLogDAO;

    @Autowired
    private RowPermissionAuditService rowPermissionAuditService;

    @Autowired
    private SemanticPackageExportService semanticPackageExports;

    @Autowired
    private SemanticWorkbookExportService semanticWorkbookExports;

    @Autowired
    private SemanticWorkbookSigningKey workbookSigningKey;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ApplicationEvents applicationEvents;

    @BeforeEach
    void clearAuditRows() {
        jdbc.update("delete from admin_audit_log");
        RequestContext.clear();
    }

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
        reset(auditLogDAO);
    }

    @Test
    @DisplayName("Semantic package export records one audit entry from its read-only transaction")
    void semanticPackageExportWritesAuditRow() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String sourceId = id("pkg-ds");
        insertDataSource(sourceId, "Audit Package Source", "Package source description");

        http.perform(get("/v1/data-sources/{id}/semantic-package", sourceId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .header("X-Forwarded-For", "203.0.113.21"))
            .andExpect(status().isOk());

        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(1);
        AdminAuditLogPO row = rows.getFirst();
        assertThat(row.getTargetType()).isEqualTo(AuditTargetType.DATA_SOURCE);
        assertThat(row.getTargetId()).isEqualTo(sourceId);
        assertThat(row.getTargetKey()).isEqualTo("Audit Package Source");
        assertThat(row.getAction()).isEqualTo(AuditAction.EXPORT);
        assertThat(row.getOldValue()).isNull();
        assertThat(JsonUtils.toMap(row.getNewValue())).containsEntry("format", "xiaoai.semantic-package");
        assertThat(row.getOperatorId()).isEqualTo(admin.userId());
        assertThat(row.getOperatorName()).isEqualTo(admin.login());
        assertThat(row.getClientIp()).isEqualTo("203.0.113.21");
        assertThat(row.getPeerIp()).isEqualTo(PROXY_PEER);
    }

    @Test
    @DisplayName("Semantic workbook export records one audit entry from its read-only transaction")
    void semanticWorkbookExportWritesAuditRow() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String sourceId = id("wb-ds");
        String subjectId = id("wb-sub");
        insertDataSource(sourceId, "Audit Workbook Source", "Workbook source description");
        insertSubject(subjectId, sourceId, "Audit Workbook Subject");

        http.perform(get("/v1/subjects/{id}/semantic-workbook", subjectId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .header("X-Forwarded-For", "203.0.113.22"))
            .andExpect(status().isOk());

        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(1);
        AdminAuditLogPO row = rows.getFirst();
        assertThat(row.getTargetType()).isEqualTo(AuditTargetType.SUBJECT);
        assertThat(row.getTargetId()).isEqualTo(subjectId);
        assertThat(row.getTargetKey()).isEqualTo("Audit Workbook Subject");
        assertThat(row.getAction()).isEqualTo(AuditAction.EXPORT);
        assertThat(row.getOldValue()).isNull();
        assertThat(JsonUtils.toMap(row.getNewValue())).containsEntry("format", "semantic-workbook");
        assertThat(row.getOperatorId()).isEqualTo(admin.userId());
        assertThat(row.getOperatorName()).isEqualTo(admin.login());
        assertThat(row.getClientIp()).isEqualTo("203.0.113.22");
        assertThat(row.getPeerIp()).isEqualTo(PROXY_PEER);
    }

    @Test
    @DisplayName("Metric YAML export records one audit entry")
    void metricYamlExportWritesAuditRow() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String sourceId = id("yaml-ds");
        String subjectId = id("yaml-sub");
        insertDataSource(sourceId, "Audit YAML Source", "YAML source description");
        insertSubject(subjectId, sourceId, "Audit YAML Subject");

        http.perform(get("/v1/subjects/{id}/metrics/gitops-export", subjectId)
                        .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                        .header("X-Forwarded-For", "203.0.113.23"))
            .andExpect(status().isOk());

        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(1);
        AdminAuditLogPO row = rows.getFirst();
        assertThat(row.getTargetType()).isEqualTo(AuditTargetType.SUBJECT);
        assertThat(row.getTargetId()).isEqualTo(subjectId);
        assertThat(row.getTargetKey()).isEqualTo("Audit YAML Subject");
        assertThat(row.getAction()).isEqualTo(AuditAction.EXPORT);
        assertThat(row.getOldValue()).isNull();
        assertThat(JsonUtils.toMap(row.getNewValue())).containsEntry("format", "metric-yaml");
        assertThat(row.getOperatorId()).isEqualTo(admin.userId());
        assertThat(row.getOperatorName()).isEqualTo(admin.login());
        assertThat(row.getClientIp()).isEqualTo("203.0.113.23");
        assertThat(row.getPeerIp()).isEqualTo(PROXY_PEER);
    }

    @Test
    @DisplayName("Exports inside an active transaction are rejected by the audit guard without an audit row")
    void exportsInsideActiveTransactionAreRejectedByAuditGuard() {
        String sourceId = id("tx-export-ds");
        String subjectId = id("tx-export-sub");
        insertDataSource(sourceId, "Transaction Export Source", "description");
        insertSubject(subjectId, sourceId, "Transaction Export Subject");
        RequestContext.setUser(operator());

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status ->
            semanticPackageExports.export(sourceId)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("recordInNewTransaction cannot run inside an active transaction")
            .hasMessageContaining("record()");
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status ->
            semanticWorkbookExports.export(subjectId, workbookSigningKey.get())))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("recordInNewTransaction cannot run inside an active transaction")
            .hasMessageContaining("record()");

        assertThat(auditRows()).isEmpty();
    }

    @Test
    @DisplayName("Semantic and workbook exports outside a transaction commit one audit row each")
    void exportsOutsideTransactionWriteAuditRows() {
        String sourceId = id("plain-export-ds");
        String subjectId = id("plain-export-sub");
        insertDataSource(sourceId, "Plain Export Source", "description");
        insertSubject(subjectId, sourceId, "Plain Export Subject");
        User operator = operator();
        RequestContext.setUser(operator);

        assertThat(semanticPackageExports.export(sourceId)).isNotNull();
        assertThat(semanticWorkbookExports.export(subjectId, workbookSigningKey.get())).isNotEmpty();

        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(AdminAuditLogPO::getTargetType)
            .containsExactlyInAnyOrder(AuditTargetType.DATA_SOURCE, AuditTargetType.SUBJECT);
        assertThat(rows).extracting(AdminAuditLogPO::getTargetId)
            .containsExactlyInAnyOrder(sourceId, subjectId);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.getAction()).isEqualTo(AuditAction.EXPORT);
            assertThat(row.getOperatorId()).isEqualTo(operator.getId());
        });
    }

    @Test
    @DisplayName("Data source create, update and delete audit entries hold operator, addresses and no secrets")
    void dataSourceLifecycleAuditsWithoutCredentials() throws Exception {
        when(jdbcMetaService.resolveCurrentSchema(any(), any())).thenReturn("public");
        Session admin = account(UserRole.ADMIN);
        String name = "Audit Source " + shortId();
        String updatedName = name + " Renamed";

        MvcResult created = http.perform(post("/v1/data-sources")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                .header("X-Forwarded-For", "203.0.113.31")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","description":"original description","type":"MYSQL",
                     "jdbc_url":"jdbc:mysql://first-host.example:3306/mes","username":"first-reader-71c3",
                     "password":"first-secret-9a2e"}
                    """.formatted(name)))
            .andExpect(status().isOk())
            .andReturn();
        String sourceId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        http.perform(put("/v1/data-sources/{id}", sourceId)
                .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                .header("X-Forwarded-For", "203.0.113.32")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","description":"updated description","type":"MYSQL",
                     "jdbc_url":"jdbc:mysql://second-host.example:3306/mes","username":"second-reader-55d8",
                     "password":"second-secret-4b17"}
                    """.formatted(updatedName)))
            .andExpect(status().isOk());

        http.perform(delete("/v1/data-sources/{id}", sourceId)
                .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                .header("X-Forwarded-For", "203.0.113.33"))
            .andExpect(status().isOk());

        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(3);
        Map<AuditAction, AdminAuditLogPO> byAction = rows.stream()
            .collect(java.util.stream.Collectors.toMap(AdminAuditLogPO::getAction, row -> row));

        AdminAuditLogPO createRow = byAction.get(AuditAction.CREATE);
        assertThat(createRow.getTargetType()).isEqualTo(AuditTargetType.DATA_SOURCE);
        assertThat(createRow.getTargetId()).isEqualTo(sourceId);
        assertThat(createRow.getTargetKey()).isEqualTo(name);
        assertThat(createRow.getOldValue()).isNull();
        assertThat(createRow.getOperatorId()).isEqualTo(admin.userId());
        assertThat(createRow.getOperatorName()).isEqualTo(admin.login());
        assertThat(createRow.getClientIp()).isEqualTo("203.0.113.31");
        assertThat(createRow.getPeerIp()).isEqualTo(PROXY_PEER);
        assertThat(JsonUtils.toMap(createRow.getNewValue())).containsOnlyKeys(
            "name", "description", "type", "default_schema");
        assertThat(JsonUtils.toMap(createRow.getNewValue()))
            .containsEntry("name", name)
            .containsEntry("description", "original description")
            .containsEntry("type", "MYSQL")
            .containsEntry("default_schema", "public");

        AdminAuditLogPO updateRow = byAction.get(AuditAction.UPDATE);
        assertThat(updateRow.getTargetType()).isEqualTo(AuditTargetType.DATA_SOURCE);
        assertThat(updateRow.getTargetId()).isEqualTo(sourceId);
        assertThat(updateRow.getTargetKey()).isEqualTo(updatedName);
        assertThat(updateRow.getOperatorId()).isEqualTo(admin.userId());
        assertThat(updateRow.getClientIp()).isEqualTo("203.0.113.32");
        assertThat(updateRow.getPeerIp()).isEqualTo(PROXY_PEER);
        assertThat(JsonUtils.toMap(updateRow.getOldValue()))
            .containsEntry("name", name)
            .containsEntry("description", "original description");
        assertThat(JsonUtils.toMap(updateRow.getNewValue()))
            .containsEntry("name", updatedName)
            .containsEntry("description", "updated description");
        assertThat(JsonUtils.toMap(updateRow.getOldValue())).containsOnlyKeys(
            "name", "description", "type", "default_schema");
        assertThat(JsonUtils.toMap(updateRow.getNewValue())).containsOnlyKeys(
            "name", "description", "type", "default_schema");

        AdminAuditLogPO deleteRow = byAction.get(AuditAction.DELETE);
        assertThat(deleteRow.getTargetType()).isEqualTo(AuditTargetType.DATA_SOURCE);
        assertThat(deleteRow.getTargetId()).isEqualTo(sourceId);
        assertThat(deleteRow.getTargetKey()).isEqualTo(updatedName);
        assertThat(deleteRow.getNewValue()).isNull();
        assertThat(deleteRow.getOperatorId()).isEqualTo(admin.userId());
        assertThat(deleteRow.getClientIp()).isEqualTo("203.0.113.33");
        assertThat(deleteRow.getPeerIp()).isEqualTo(PROXY_PEER);
        assertThat(JsonUtils.toMap(deleteRow.getOldValue()))
            .containsEntry("name", updatedName)
            .containsEntry("description", "updated description");

        assertNoSecrets(rows, "first-host.example", "second-host.example", "jdbc:",
            "first-reader-71c3", "second-reader-55d8", "first-secret-9a2e", "second-secret-4b17");
        assertThat(applicationEvents.stream(RowPermissionChangedEvent.class).count()).isZero();
    }

    @Test
    @DisplayName("Data source probes run outside the short write transaction and both save and audit commit")
    void dataSourceProbesRunOutsideWriteTransaction() throws Exception {
        AtomicInteger probes = new AtomicInteger();
        when(jdbcMetaService.resolveCurrentSchema(any(), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            probes.incrementAndGet();
            return "public";
        });
        Session admin = account(UserRole.ADMIN);
        String name = "Probe Source " + shortId();

        MvcResult created = http.perform(post("/v1/data-sources")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"name":"%s","type":"MYSQL","jdbc_url":"jdbc:mysql://probe-host.example:3306/mes",
                     "username":"probe-reader","password":"probe-secret"}
                    """.formatted(name)))
            .andExpect(status().isOk())
            .andReturn();
        String sourceId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        http.perform(put("/v1/data-sources/{id}", sourceId)
                .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"jdbc_url":"jdbc:mysql://probe-host-2.example:3306/mes",
                     "username":"probe-reader-2","password":"probe-secret-2"}
                    """))
            .andExpect(status().isOk());

        assertThat(probes).hasValue(2);
        assertThat(jdbc.queryForObject("select count(*) from data_source where id = ?", Long.class, sourceId))
            .isOne();
        assertThat(auditRows()).extracting(AdminAuditLogPO::getAction)
            .containsExactlyInAnyOrder(AuditAction.CREATE, AuditAction.UPDATE);
    }

    @Test
    @DisplayName("Test connection inside an active transaction is rejected by the audit guard without an audit row")
    void testConnectionInsideActiveTransactionIsRejectedByAuditGuard() throws Exception {
        when(jdbcMetaService.resolveCurrentSchema(any(), any())).thenReturn("public");
        RequestContext.setUser(operator());
        DataSource request = probeRequest("jdbc:mysql://guarded.example:3306/app",
            "probe-reader-7", "probe-secret-7");

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status ->
            dataSources.testConnection(request, null)))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("recordInNewTransaction cannot run inside an active transaction")
            .hasMessageContaining("record()");

        assertThat(auditRows()).isEmpty();
    }

    @Test
    @DisplayName("Test connection failure outside a transaction records an audit row and throws the probe failure")
    void testConnectionFailureOutsideTransactionWritesAuditRowAndKeepsProbeFailure() throws Exception {
        when(jdbcMetaService.resolveCurrentSchema(any(), any()))
            .thenThrow(new SQLException("Connection refused", "08001"));
        User operator = operator();
        RequestContext.setUser(operator);
        RequestContext.setClientCall(new RequestContext.ClientCall(
            "203.0.113.41", "JUnit", null, null, PROXY_PEER, null));
        DataSource request = probeRequest("jdbc:mysql://unreachable.example:3306/app",
            "probe-reader-9", "probe-secret-9");

        assertThatThrownBy(() -> dataSources.testConnection(request, null))
            .isInstanceOf(DatiException.class)
            .satisfies(error -> assertThat(((DatiException) error).getCode())
                .isEqualTo(ErrorCode.DS_CONNECT_REFUSED));

        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(1);
        AdminAuditLogPO row = rows.getFirst();
        assertThat(row.getTargetType()).isEqualTo(AuditTargetType.DATA_SOURCE);
        assertThat(row.getTargetId()).isNull();
        assertThat(row.getAction()).isEqualTo(AuditAction.TEST_CONNECTION);
        assertThat(JsonUtils.toMap(row.getNewValue())).containsEntry("success", false);
        assertThat(row.getOperatorId()).isEqualTo(operator.getId());
        assertThat(row.getOperatorName()).isEqualTo(operator.getName());
        assertThat(row.getClientIp()).isEqualTo("203.0.113.41");
        assertThat(row.getPeerIp()).isEqualTo(PROXY_PEER);
        assertNoSecrets(rows, "unreachable.example", "jdbc:", "probe-reader-9", "probe-secret-9");
    }

    @Test
    @DisplayName("Successful test connection records one audit entry with request operator and address")
    void testConnectionSuccessWritesAuditRow() throws Exception {
        when(jdbcMetaService.resolveCurrentSchema(any(), any())).thenReturn("public");
        Session admin = account(UserRole.ADMIN);

        http.perform(post("/v1/data-sources/test-connection")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                .header("X-Forwarded-For", "203.0.113.42")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"type":"MYSQL","jdbc_url":"jdbc:mysql://probe-ok.example:3306/app",
                     "username":"probe-reader-8","password":"probe-secret-8"}
                    """))
            .andExpect(status().isOk());

        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(1);
        AdminAuditLogPO row = rows.getFirst();
        assertThat(row.getTargetType()).isEqualTo(AuditTargetType.DATA_SOURCE);
        assertThat(row.getTargetId()).isNull();
        assertThat(row.getAction()).isEqualTo(AuditAction.TEST_CONNECTION);
        assertThat(JsonUtils.toMap(row.getNewValue())).containsEntry("success", true);
        assertThat(row.getOperatorId()).isEqualTo(admin.userId());
        assertThat(row.getOperatorName()).isEqualTo(admin.login());
        assertThat(row.getClientIp()).isEqualTo("203.0.113.42");
        assertThat(row.getPeerIp()).isEqualTo(PROXY_PEER);
        assertNoSecrets(rows, "probe-ok.example", "jdbc:", "probe-reader-8", "probe-secret-8");
    }

    @Test
    @DisplayName("Update rolled back by its caller keeps the stored row and leaves no audit entry")
    void updateRollbackLeavesNoAuditRow() {
        String sourceId = id("rollback-upd");
        insertDataSource(sourceId, "Before Update", "before");
        RequestContext.setUser(operator());

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            DataSource update = new DataSource();
            update.setName("After Update");
            dataSources.updateDataSource(sourceId, update);
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(jdbc.queryForObject("select name from data_source where id = ?", String.class, sourceId))
            .isEqualTo("Before Update");
        assertThat(auditRows()).isEmpty();
    }

    @Test
    @DisplayName("Delete rolled back by its caller keeps the stored row and leaves no audit entry")
    void deleteRollbackLeavesNoAuditRow() {
        String sourceId = id("rollback-del");
        insertDataSource(sourceId, "Before Delete", "before");
        RequestContext.setUser(operator());

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            dataSources.deleteDataSource(sourceId);
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(jdbc.queryForObject("select count(*) from data_source where id = ?", Long.class, sourceId))
            .isOne();
        assertThat(auditRows()).isEmpty();
    }

    @Test
    @DisplayName("Row permission audit writes client addresses and still publishes the cache-clearing event")
    void rowPermissionAuditPublishesCacheClearEvent() {
        User operator = operator();
        RequestContext.setUser(operator);
        RequestContext.setClientCall(new RequestContext.ClientCall(
            PROXIED_CLIENT, "JUnit", null, null, PROXY_PEER, null));

        rowPermissionAuditService.record(AuditTargetType.ROW_POLICY, "policy-audit-1", "orders",
            AuditAction.UPDATE, Map.of("enabled", true), Map.of("enabled", false));

        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(1);
        AdminAuditLogPO row = rows.getFirst();
        assertThat(row.getTargetType()).isEqualTo(AuditTargetType.ROW_POLICY);
        assertThat(row.getTargetId()).isEqualTo("policy-audit-1");
        assertThat(row.getTargetKey()).isEqualTo("orders");
        assertThat(row.getAction()).isEqualTo(AuditAction.UPDATE);
        assertThat(row.getOldValue()).contains("\"enabled\":true");
        assertThat(row.getNewValue()).contains("\"enabled\":false");
        assertThat(row.getClientIp()).isEqualTo(PROXIED_CLIENT);
        assertThat(row.getPeerIp()).isEqualTo(PROXY_PEER);
        assertThat(applicationEvents.stream(RowPermissionChangedEvent.class).count()).isOne();
    }

    @Test
    @DisplayName("Service access key rotation is audited without key material")
    void rotateAccessKeyAuditsWithoutKeyMaterial() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String serviceId = id("svc");
        insertMcpService(serviceId, "Audit Service " + shortId());

        MvcResult firstRotation = http.perform(post("/v1/mcp-services/{id}/access/key/rotate", serviceId)
                .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                .header("X-Forwarded-For", "203.0.113.51"))
            .andExpect(status().isOk())
            .andReturn();
        String firstKey = JsonPath.read(firstRotation.getResponse().getContentAsString(), "$.access_key");

        MvcResult secondRotation = http.perform(post("/v1/mcp-services/{id}/access/key/rotate", serviceId)
                .header(HttpHeaders.AUTHORIZATION, admin.authorization())
                .header("X-Forwarded-For", "203.0.113.52"))
            .andExpect(status().isOk())
            .andReturn();
        String secondKey = JsonPath.read(secondRotation.getResponse().getContentAsString(), "$.access_key");

        assertThat(firstKey).isNotBlank().isNotEqualTo(secondKey);
        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.getTargetType()).isEqualTo(AuditTargetType.MCP_SERVICE);
            assertThat(row.getTargetId()).isEqualTo(serviceId);
            assertThat(row.getTargetKey()).startsWith("Audit Service ");
            assertThat(row.getAction()).isEqualTo(AuditAction.ROTATE_ACCESS_KEY);
            assertThat(row.getOldValue()).isNull();
            assertThat(row.getNewValue()).isNull();
            assertThat(row.getOperatorId()).isEqualTo(admin.userId());
            assertThat(row.getOperatorName()).isEqualTo(admin.login());
            assertThat(row.getPeerIp()).isEqualTo(PROXY_PEER);
        });
        assertThat(rows).extracting(AdminAuditLogPO::getClientIp)
            .containsExactlyInAnyOrder("203.0.113.51", "203.0.113.52");
        assertNoSecrets(rows, firstKey, secondKey);
    }

    @Test
    @DisplayName("Oversized audit target names are truncated to the column width")
    void oversizedTargetNameIsTruncatedInAuditRow() throws Exception {
        when(jdbcMetaService.resolveCurrentSchema(any(), any())).thenReturn("public");
        RequestContext.setUser(operator());
        DataSource request = probeRequest("jdbc:mysql://long-name.example:3306/app", "reader", "secret");
        request.setName("n".repeat(255) + "😀tail");

        assertThat(dataSources.testConnection(request, null)).isTrue();

        List<AdminAuditLogPO> rows = auditRows();
        assertThat(rows).hasSize(1);
        AdminAuditLogPO row = rows.getFirst();
        assertThat(row.getTargetKey()).isEqualTo("n".repeat(255));
        assertThat(row.getAction()).isEqualTo(AuditAction.TEST_CONNECTION);
        assertThat(JsonUtils.toMap(row.getNewValue())).containsEntry("success", true);
    }

    @Test
    @DisplayName("Audit query treats %, _ and ! in the keyword as literal characters")
    void auditLogKeywordEscapesLikeWildcards() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Instant at = Instant.parse("2026-12-05T10:00:00Z");
        insertAuditRow("esc-a", at, "DATA_SOURCE", "esc-1", "100% done", "CREATE", "u-1", "alice",
            "203.0.113.9", PROXY_PEER, null, null);
        insertAuditRow("esc-b", at, "DATA_SOURCE", "esc-2", "100X done", "CREATE", "u-1", "alice",
            "203.0.113.9", PROXY_PEER, null, null);
        insertAuditRow("esc-c", at, "DATA_SOURCE", "esc-3", "a_b", "CREATE", "u-1", "alice",
            "203.0.113.9", PROXY_PEER, null, null);
        insertAuditRow("esc-d", at, "DATA_SOURCE", "esc-4", "axb", "CREATE", "u-1", "alice",
            "203.0.113.9", PROXY_PEER, null, null);
        insertAuditRow("esc-e", at, "DATA_SOURCE", "esc-5", "bang!", "CREATE", "u-1", "alice",
            "203.0.113.9", PROXY_PEER, null, null);
        insertAuditRow("esc-f", at, "DATA_SOURCE", "esc-6", "bangX", "CREATE", "u-1", "alice",
            "203.0.113.9", PROXY_PEER, null, null);

        for (String keyword : List.of("%", "_", "!")) {
            String expectedId = switch (keyword) {
                case "%" -> "esc-a";
                case "_" -> "esc-c";
                default -> "esc-e";
            };
            http.perform(get("/v1/admin-audit-logs").param("keyword", keyword)
                    .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.data[0].id").value(expectedId));
        }
    }

    @Test
    @DisplayName("Pagination over rows with the same timestamp returns every row once in stable order")
    void paginationOrdersRowsWithEqualTimestampsStably() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Instant same = Instant.parse("2026-12-06T12:00:00Z");
        for (int i = 1; i <= 5; i++) {
            insertAuditRow("same-" + i, same, "DATA_SOURCE", "same-ds-" + i, "Same " + i, "CREATE",
                "u-1", "alice", "203.0.113.9", PROXY_PEER, null, null);
        }

        List<String> seen = new ArrayList<>();
        for (int page = 1; page <= 3; page++) {
            MvcResult result = http.perform(get("/v1/admin-audit-logs")
                    .param("page", String.valueOf(page)).param("size", "2")
                    .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(5))
                .andReturn();
            List<String> pageIds = JsonPath.read(result.getResponse().getContentAsString(), "$.data[*].id");
            seen.addAll(pageIds);
        }

        assertThat(seen).containsExactly("same-5", "same-4", "same-3", "same-2", "same-1");
    }

    @Test
    @DisplayName("Audit query time range includes both equal endpoints and rejects an inverted range")
    void auditLogQueryTimeRangeIncludesEqualEndpoints() throws Exception {
        Session admin = account(UserRole.ADMIN);
        insertAuditRow("range-a", Instant.parse("2026-12-07T08:00:00Z"), "DATA_SOURCE", "range-ds-1",
            "Range One", "CREATE", "u-1", "alice", "203.0.113.9", PROXY_PEER, null, null);
        insertAuditRow("range-b", Instant.parse("2026-12-07T08:00:01Z"), "DATA_SOURCE", "range-ds-2",
            "Range Two", "CREATE", "u-1", "alice", "203.0.113.9", PROXY_PEER, null, null);

        http.perform(get("/v1/admin-audit-logs")
                .param("from", "2026-12-07T08:00:00Z")
                .param("to", "2026-12-07T08:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.data[0].id").value("range-a"));

        http.perform(get("/v1/admin-audit-logs")
                .param("from", "2026-12-07T08:00:01Z")
                .param("to", "2026-12-07T08:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"));
    }

    @Test
    @DisplayName("Creating a data source rolls back when its audit row cannot be written")
    void createDataSourceRollsBackWhenAuditWriteFails() throws Exception {
        when(jdbcMetaService.resolveCurrentSchema(any(), any())).thenReturn("public");
        RequestContext.setUser(operator());
        doThrow(new IllegalStateException("audit storage unavailable"))
            .when(auditLogDAO).save(any(AdminAuditLogPO.class));
        DataSource request = new DataSource();
        request.setName("Rollback Create Source");
        request.setDescription("description");
        request.setType(DbType.MYSQL);
        request.setJdbcUrl("jdbc:mysql://rollback-create.example:3306/app");
        request.setUsername("rollback-reader");
        request.setPassword("rollback-secret");

        assertThatThrownBy(() -> dataSources.addDataSource(request))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("audit storage unavailable");

        assertThat(jdbc.queryForObject("select count(*) from data_source where name = ?", Long.class,
            "Rollback Create Source")).isZero();
        assertThat(auditRows()).isEmpty();
    }

    @Test
    @DisplayName("Admin audit log query filters by action, target, operator and time and is admin-only")
    void adminAuditLogQueryFiltersAndPermission() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session user = account(UserRole.USER);
        insertAuditRow("audit-a1", Instant.parse("2026-12-01T10:00:00Z"), "DATA_SOURCE", "ds-1", "Source One",
            "CREATE", "u-1", "alice", "203.0.113.1", PROXY_PEER, null, "{\"name\":\"Source One\"}");
        insertAuditRow("audit-a2", Instant.parse("2026-12-02T10:00:00Z"), "SUBJECT", "sub-1", "Subject One",
            "EXPORT", "u-2", "bob", "203.0.113.2", PROXY_PEER, null, "{\"format\":\"metric-yaml\"}");
        insertAuditRow("audit-a3", Instant.parse("2026-12-03T10:00:00Z"), "DATA_SOURCE", "ds-2", "Source Two",
            "TEST_CONNECTION", "u-1", "alice", "203.0.113.3", PROXY_PEER, null, "{\"success\":false}");
        insertAuditRow("audit-a4", Instant.parse("2026-12-04T10:00:00Z"), "MCP_SERVICE", "svc-1", "Service One",
            "ROTATE_ACCESS_KEY", "u-2", "bob", "203.0.113.4", PROXY_PEER, null, null);

        http.perform(get("/v1/admin-audit-logs").header(HttpHeaders.AUTHORIZATION, user.authorization()))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));

        http.perform(get("/v1/admin-audit-logs").header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(4))
            .andExpect(jsonPath("$.data.length()").value(4))
            .andExpect(jsonPath("$.data[0].id").value("audit-a4"))
            .andExpect(jsonPath("$.data[0].action").value("ROTATE_ACCESS_KEY"))
            .andExpect(jsonPath("$.data[0].target_type").value("MCP_SERVICE"))
            .andExpect(jsonPath("$.data[0].operator_name").value("bob"))
            .andExpect(jsonPath("$.data[0].client_ip").value("203.0.113.4"))
            .andExpect(jsonPath("$.data[0].peer_ip").value(PROXY_PEER))
            .andExpect(jsonPath("$.data[3].id").value("audit-a1"));

        http.perform(get("/v1/admin-audit-logs").param("action", "EXPORT")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.data[0].id").value("audit-a2"))
            .andExpect(jsonPath("$.data[0].new_value").value("{\"format\":\"metric-yaml\"}"));

        http.perform(get("/v1/admin-audit-logs").param("target_type", "DATA_SOURCE")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(2))
            .andExpect(jsonPath("$.data[0].id").value("audit-a3"))
            .andExpect(jsonPath("$.data[1].id").value("audit-a1"));

        http.perform(get("/v1/admin-audit-logs").param("target_id", "ds-1")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.data[0].id").value("audit-a1"));

        http.perform(get("/v1/admin-audit-logs").param("operator", "alice")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(2))
            .andExpect(jsonPath("$.data[0].id").value("audit-a3"))
            .andExpect(jsonPath("$.data[1].id").value("audit-a1"));

        http.perform(get("/v1/admin-audit-logs").param("keyword", "Source")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(2))
            .andExpect(jsonPath("$.data[0].id").value("audit-a3"))
            .andExpect(jsonPath("$.data[1].id").value("audit-a1"));

        http.perform(get("/v1/admin-audit-logs")
                .param("from", "2026-12-02T00:00:00Z")
                .param("to", "2026-12-03T23:59:59Z")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(2))
            .andExpect(jsonPath("$.data[0].id").value("audit-a3"))
            .andExpect(jsonPath("$.data[1].id").value("audit-a2"));

        http.perform(get("/v1/admin-audit-logs").param("page", "2").param("size", "2")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(4))
            .andExpect(jsonPath("$.page").value(2))
            .andExpect(jsonPath("$.total_pages").value(2))
            .andExpect(jsonPath("$.data[0].id").value("audit-a2"))
            .andExpect(jsonPath("$.data[1].id").value("audit-a1"));

        http.perform(get("/v1/admin-audit-logs")
                .param("from", "2026-12-03T00:00:00Z")
                .param("to", "2026-12-02T00:00:00Z")
                .header(HttpHeaders.AUTHORIZATION, admin.authorization()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"));
    }

    private Session account(UserRole role) {
        String login = "audit-" + role.name().toLowerCase() + "-" + shortId();
        User user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        UserPO saved = users.save(UserMapper.toUserPO(user, "unused"));
        String plaintext = apiKeys.create(saved.getId(), "admin audit test", null).plaintext();
        return new Session(saved.getId(), login, "Bearer " + plaintext);
    }

    private static User operator() {
        User user = new User();
        user.setId("audit-operator-" + shortId());
        user.setName("audit-operator");
        user.setRole(UserRole.ADMIN);
        return user;
    }

    private static DataSource probeRequest(String jdbcUrl, String username, String password) {
        DataSource dataSource = new DataSource();
        dataSource.setType(DbType.MYSQL);
        dataSource.setJdbcUrl(jdbcUrl);
        dataSource.setUsername(username);
        dataSource.setPassword(password);
        return dataSource;
    }

    private void insertDataSource(String id, String name, String description) {
        jdbc.update("""
            insert into data_source (id, created_at, updated_at, name, description, jdbc_url, type,
                user_name, default_schema, deleted)
            values (?, current_timestamp, current_timestamp, ?, ?, ?, 'MYSQL', ?, ?, false)
            """, id, name, description, "jdbc:mysql://" + id + ".example:3306/app",
            "fixture-reader-" + id, "public");
    }

    private void insertSubject(String id, String dataSourceId, String name) {
        jdbc.update("""
            insert into subject (id, created_at, updated_at, datasource_id, name, description, deleted)
            values (?, current_timestamp, current_timestamp, ?, ?, ?, false)
            """, id, dataSourceId, name, "Subject description");
    }

    private void insertMcpService(String id, String name) {
        jdbc.update("""
            insert into mcp_service (id, code, name, description, status, deleted, created_at, updated_at)
            values (?, ?, ?, ?, 'DRAFT', false, current_timestamp, current_timestamp)
            """, id, "code-" + id, name, "Service description");
    }

    private void insertAuditRow(String id, Instant createdAt, String targetType, String targetId,
                                String targetKey, String action, String operatorId, String operatorName,
                                String clientIp, String peerIp, String oldValue, String newValue) {
        jdbc.update("""
            insert into admin_audit_log (id, created_at, updated_at, target_type, target_id, target_key, action,
                old_value, new_value, operator_id, operator_name, client_ip, peer_ip)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, id, Timestamp.from(createdAt), Timestamp.from(createdAt), targetType, targetId, targetKey,
            action, oldValue, newValue, operatorId, operatorName, clientIp, peerIp);
    }

    private List<AdminAuditLogPO> auditRows() {
        return auditLogDAO.findAll().stream()
            .sorted(Comparator.comparing(AdminAuditLogPO::getCreatedAt).thenComparing(AdminAuditLogPO::getId))
            .toList();
    }

    private static void assertNoSecrets(List<AdminAuditLogPO> rows, String... secrets) {
        for (AdminAuditLogPO row : rows) {
            String text = String.join("|",
                String.valueOf(row.getTargetId()),
                String.valueOf(row.getTargetKey()),
                String.valueOf(row.getOldValue()),
                String.valueOf(row.getNewValue()),
                String.valueOf(row.getOperatorName()));
            for (String secret : secrets) {
                assertThat(text).doesNotContain(secret);
            }
        }
    }

    private static String id(String prefix) {
        return prefix + "-" + shortId();
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record Session(String userId, String login, String authorization) {
    }
}
