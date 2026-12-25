package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserGroupService;
import com.dati.base.EncryptionUtils;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.datasource.domain.service.MetadataSyncService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.MetadataSyncLogPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.datasource.server.pojo.AddTableRequest;
import com.dati.db.DbType;
import com.dati.db.JdbcConnector;
import com.dati.db.Table;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.model.AssistantSecret;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DatasourceAssistantProposals tests")
class DatasourceAssistantProposalsTest {

    private static final String CARD_SECRET = "typed in the card";

    @Mock DataSourceDAO dataSourceDAO;
    @Mock TableInfoDAO tableInfoDAO;
    @Mock JdbcMetaService jdbcMetaService;
    @Mock PermissionService permissionService;
    @Mock UserGroupService userGroupService;
    @Mock TableService tableService;
    @Mock RowPolicyService rowPolicyService;
    @Mock ApplicationEventPublisher events;
    @Mock MetadataSyncService metadataSyncService;
    @Mock AdminAuditService adminAuditService;
    @Mock PlatformTransactionManager transactionManager;

    private AssistantProposalRegistry registry;
    private DataSourcePO mes;

    @BeforeEach
    void setUp() throws SQLException {
        var dataSourceService = new DataSourceService(dataSourceDAO, tableInfoDAO, jdbcMetaService, permissionService,
            userGroupService, tableService, rowPolicyService, events, adminAuditService, transactionManager);
        registry = new AssistantProposalRegistry(List.of(new DatasourceAssistantProposals(dataSourceDAO,
            tableInfoDAO, dataSourceService, tableService, metadataSyncService, permissionService,
            Validation.buildDefaultValidatorFactory().getValidator())));
        var user = new User();
        user.setId("u1");
        user.setName("alice");
        RequestContext.setUser(user);

        mes = new DataSourcePO();
        mes.setId("ds-1");
        mes.setName("MES");
        mes.setType(DbType.MYSQL);
        mes.setDefaultSchema("mes");
        mes.setUpdatedAt(Instant.parse("2026-12-01T08:00:00Z"));
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(mes));
        when(jdbcMetaService.getTables("ds-1", "mes")).thenReturn(List.of(
            new Table("orders", "订单"), new Table("order_items", null), new Table("customers", "客户")));
        var imported = new TableInfoPO();
        imported.setDataSourceId("ds-1");
        imported.setSchema("mes");
        imported.setName("Customers");
        when(tableInfoDAO.findByDataSourceIdAndSchema("ds-1", "mes")).thenReturn(List.of(imported));
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    private Proposal propose(String kind, String targetId, Map<String, Object> payload) {
        return registry.propose(kind, targetId, JsonUtils.parseJson(JsonUtils.toJson(payload)), "reason");
    }

    private static Map<String, Object> connection(String type, String jdbcUrl) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", "MES replica");
        payload.put("description", "read replica");
        payload.put("type", type);
        payload.put("jdbc_url", jdbcUrl);
        payload.put("username", "reader");
        return payload;
    }

    private static ErrorCode codeOf(Runnable call) {
        try {
            call.run();
        } catch (DatiException error) {
            return error.getCode();
        }
        throw new AssertionError("expected a DatiException");
    }

    @Test
    @DisplayName("datasource_create drafts the connection without a password and stores the card's password encrypted")
    void datasourceCreateTakesThePasswordFromTheCard() throws SQLException {
        var proposal = propose("datasource_create", "datasources", connection("MYSQL", "jdbc:mysql://db.example:3306/mes"));

        assertThat(registry.secret("datasource_create")).isEqualTo(AssistantSecret.database_password);
        assertThat(proposal.targetId()).isEqualTo("datasources");
        assertThat(proposal.field()).isEqualTo("create");
        assertThat(proposal.currentValue()).isEmpty();
        assertThat(proposal.objectVersion()).isEqualTo("new");
        assertThat(JsonUtils.parseJson(proposal.proposedValue())).isEqualTo(JsonUtils.parseJson("""
            {"name":"MES replica","description":"read replica","type":"MYSQL",
             "jdbc_url":"jdbc:mysql://db.example:3306/mes","username":"reader"}
            """));
        assertThat(JsonUtils.toJson(proposal).toLowerCase()).doesNotContain("password");
        verifyNoInteractions(jdbcMetaService);

        when(jdbcMetaService.resolveCurrentSchema(any(JdbcConnector.class), eq(DbType.MYSQL))).thenReturn("mes");
        var saved = ArgumentCaptor.forClass(DataSourcePO.class);
        when(dataSourceDAO.save(saved.capture())).thenAnswer(call -> {
            DataSourcePO po = call.getArgument(0);
            po.setId("ds-new");
            return po;
        });

        assertThat(registry.apply(proposal, CARD_SECRET)).isEqualTo("ds-new");
        var stored = saved.getValue();
        assertThat(stored.getName()).isEqualTo("MES replica");
        assertThat(stored.getType()).isEqualTo(DbType.MYSQL);
        assertThat(stored.getJdbcUrl()).isEqualTo("jdbc:mysql://db.example:3306/mes");
        assertThat(stored.getUserName()).isEqualTo("reader");
        assertThat(stored.getDefaultSchema()).isEqualTo("mes");
        assertThat(stored.getCreatedBy()).isEqualTo("u1");
        assertThat(stored.getUpdatedBy()).isEqualTo("u1");
        assertThat(stored.getEncryptedPassword()).isNotEqualTo(CARD_SECRET);
        assertThat(EncryptionUtils.decrypt(stored.getEncryptedPassword())).isEqualTo(CARD_SECRET);
        assertThat(JsonUtils.toJson(proposal)).doesNotContain(CARD_SECRET);
    }

    @Test
    @DisplayName("a datasource whose connection probe fails is not saved")
    void failedProbeSavesNothing() throws SQLException {
        var proposal = propose("datasource_create", "datasources", connection("MYSQL", "jdbc:mysql://db.example:3306/mes"));
        when(jdbcMetaService.resolveCurrentSchema(any(JdbcConnector.class), eq(DbType.MYSQL)))
            .thenThrow(new SQLException("Access denied for user 'reader'", "28000", 1045));

        assertThatThrownBy(() -> registry.apply(proposal, "wrong")).isInstanceOf(DatiException.class);
        verify(dataSourceDAO, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "jdbc:mysql://db.example:3306/mes?useSSL=false&Password=x",
        "jdbc:mysql://db.example:3306/mes?PWD=x",
        "jdbc:mysql://db.example:3306/mes?user=reader&passwd=x",
        "jdbc:mysql://reader:x@db.example:3306/mes"})
    @DisplayName("a JDBC URL that carries a credential is rejected")
    void credentialInUrlIsRejected(String jdbcUrl) {
        assertThat(codeOf(() -> propose("datasource_create", "datasources", connection("MYSQL", jdbcUrl))))
            .isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
    }

    @Test
    @DisplayName("a password in the chat payload is rejected")
    void passwordInPayloadIsRejected() {
        var payload = connection("MYSQL", "jdbc:mysql://db.example:3306/mes");
        payload.put("password", "in-chat");

        assertThat(codeOf(() -> propose("datasource_create", "datasources", payload)))
            .isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
    }

    @Test
    @DisplayName("a JDBC URL that does not fit the type is rejected before connecting")
    void urlIsCheckedAgainstTheType() {
        assertThat(codeOf(() -> propose("datasource_create", "datasources",
            connection("POSTGRESQL", "jdbc:mysql://db.example:3306/mes")))).isEqualTo(ErrorCode.DS_JDBC_TYPE_MISMATCH);
        assertThat(codeOf(() -> propose("datasource_create", "datasources",
            connection("MYSQL", "jdbc:mysql://db.example:3306")))).isEqualTo(ErrorCode.DS_DATABASE_NOT_SPECIFIED);
        verifyNoInteractions(jdbcMetaService);
    }

    @Test
    @DisplayName("a draft that breaks the create request's rules is rejected")
    void createRequestRulesApply() {
        var missingUser = connection("MYSQL", "jdbc:mysql://db.example:3306/mes");
        missingUser.remove("username");
        var longName = connection("MYSQL", "jdbc:mysql://db.example:3306/mes");
        longName.put("name", "n".repeat(65));
        var unknownField = connection("MYSQL", "jdbc:mysql://db.example:3306/mes");
        unknownField.put("host", "db.example");
        var unknownType = connection("ORACLE", "jdbc:oracle:thin:@db.example:1521/mes");

        for (var payload : List.of(missingUser, longName, unknownField, unknownType)) {
            assertThat(codeOf(() -> propose("datasource_create", "datasources", payload)))
                .isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
        }
    }

    @Test
    @DisplayName("tables_import drafts only the tables not yet imported and imports them on confirmation")
    void tablesImportSkipsImportedTables() {
        var proposal = propose("tables_import", "ds-1",
            Map.of("schema", "mes", "tables", List.of("orders", "customers", "order_items")));

        assertThat(proposal.targetName()).isEqualTo("MES");
        assertThat(proposal.field()).isEqualTo("import_tables");
        assertThat(proposal.currentValue()).isEmpty();
        assertThat(proposal.objectVersion()).isEqualTo("2026-12-01T08:00:00Z");
        assertThat(JsonUtils.parseJson(proposal.proposedValue()))
            .isEqualTo(JsonUtils.parseJson("{\"schema\":\"mes\",\"tables\":[\"orders\",\"order_items\"]}"));
        verifyNoInteractions(tableService);

        assertThat(registry.apply(proposal, null)).isNull();
        verify(tableService).batchAddTables("ds-1", List.of(table("mes", "orders"), table("mes", "order_items")));
    }

    @Test
    @DisplayName("tables_import names the tables the schema does not have")
    void unknownTablesAreNamed() {
        assertThatThrownBy(() -> propose("tables_import", "ds-1",
                Map.of("schema", "mes", "tables", List.of("orders", "ghost", "phantom"))))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
                assertThat(error.getMessage()).contains("ghost", "phantom").doesNotContain("orders");
            });
    }

    @Test
    @DisplayName("tables_import of tables that are all imported is rejected")
    void allImportedIsRejected() {
        assertThat(codeOf(() -> propose("tables_import", "ds-1", Map.of("schema", "mes", "tables", List.of("customers")))))
            .isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
    }

    @Test
    @DisplayName("tables_import needs datasource edit permission")
    void tablesImportNeedsEdit() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireDataSource(mes, Permission.EDIT);

        assertThat(codeOf(() -> propose("tables_import", "ds-1", Map.of("schema", "mes", "tables", List.of("orders")))))
            .isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    @DisplayName("tables_import fails without importing when the datasource changed or was deleted after the draft")
    void tablesImportChecksTheDatasourceAtConfirmation() {
        var proposal = propose("tables_import", "ds-1", Map.of("schema", "mes", "tables", List.of("orders")));

        mes.setUpdatedAt(Instant.parse("2026-12-02T08:00:00Z"));
        assertThat(codeOf(() -> registry.apply(proposal, null))).isEqualTo(ErrorCode.SM_ASSISTANT_CONFLICT);

        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.empty());
        assertThat(codeOf(() -> registry.apply(proposal, null))).isEqualTo(ErrorCode.DS_NOT_FOUND);
        verifyNoInteractions(tableService);
    }

    @Test
    @DisplayName("metadata_sync re-syncs the datasource only on confirmation")
    void metadataSyncRunsOnConfirmation() {
        var proposal = propose("metadata_sync", "ds-1", Map.of());

        assertThat(proposal.targetName()).isEqualTo("MES");
        assertThat(proposal.field()).isEqualTo("sync");
        assertThat(proposal.currentValue()).isEmpty();
        assertThat(proposal.proposedValue()).isEqualTo("MES");
        verifyNoInteractions(metadataSyncService);

        when(metadataSyncService.syncDataSourceManually("ds-1")).thenReturn(syncLog("CHANGED", null));
        assertThat(registry.apply(proposal, null)).isNull();
        verify(metadataSyncService).syncDataSourceManually("ds-1");
    }

    @Test
    @DisplayName("a metadata_sync whose log reports FAILED fails the confirmation")
    void failedSyncFailsTheConfirmation() {
        var proposal = propose("metadata_sync", "ds-1", Map.of());
        when(metadataSyncService.syncDataSourceManually("ds-1")).thenReturn(syncLog("FAILED", "orders: connection refused"));

        assertThatThrownBy(() -> registry.apply(proposal, null)).isInstanceOfSatisfying(DatiException.class, error -> {
            assertThat(error.getCode()).isEqualTo(ErrorCode.DS_SYNC_FAILED);
            assertThat(error.getMessage()).contains("orders: connection refused");
        });
    }

    @Test
    @DisplayName("metadata_sync needs datasource edit permission")
    void metadataSyncNeedsEdit() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireDataSource(mes, Permission.EDIT);

        assertThat(codeOf(() -> propose("metadata_sync", "ds-1", Map.of()))).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    private static AddTableRequest table(String schema, String name) {
        var request = new AddTableRequest();
        request.setSchema(schema);
        request.setName(name);
        return request;
    }

    private static MetadataSyncLogPO syncLog(String status, String error) {
        var log = new MetadataSyncLogPO();
        log.setDatasourceId("ds-1");
        log.setStatus(status);
        log.setErrorMessage(error);
        return log;
    }
}
