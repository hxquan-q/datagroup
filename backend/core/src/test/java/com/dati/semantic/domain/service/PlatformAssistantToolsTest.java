package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.UserGroupService;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.datasource.domain.service.MetadataSyncService;
import com.dati.datasource.domain.service.TableService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableForeignKeyPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.DbType;
import com.dati.db.Table;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import com.dati.semantic.repository.po.TableRelationPO;
import jakarta.validation.Validation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PlatformAssistantTools tests")
class PlatformAssistantToolsTest {

    @Mock DataSourceDAO dataSourceDAO;
    @Mock TableInfoDAO tableInfoDAO;
    @Mock ColumnInfoDAO columnInfoDAO;
    @Mock TableForeignKeyDAO tableForeignKeyDAO;
    @Mock SubjectTableDAO subjectTableDAO;
    @Mock TableRelationDAO tableRelationDAO;
    @Mock AssistantProviderDAO providerDAO;
    @Mock AssistantModelDAO modelDAO;
    @Mock PermissionService permissionService;
    @Mock ConceptDAO conceptDAO;
    @Mock ConceptRelationDAO conceptRelationDAO;
    @Mock OntologyService ontology;
    @Mock OntologyGraphService graph;
    @Mock JdbcMetaService jdbcMetaService;
    @Mock UserGroupService userGroupService;
    @Mock TableService tableService;
    @Mock RowPolicyService rowPolicyService;
    @Mock ApplicationEventPublisher events;
    @Mock MetadataSyncService metadataSyncService;
    @Mock McpAssistantProposals mcpServices;
    @Mock AdminAuditService adminAuditService;
    @Mock PlatformTransactionManager transactionManager;

    private PlatformAssistantTools tools;
    private User user;

    @BeforeEach
    void setUp() {
        var datasources = new DatasourceAssistantProposals(dataSourceDAO, tableInfoDAO,
            new DataSourceService(dataSourceDAO, tableInfoDAO, jdbcMetaService, permissionService, userGroupService,
                tableService, rowPolicyService, events, adminAuditService, transactionManager),
            tableService, metadataSyncService, permissionService, Validation.buildDefaultValidatorFactory().getValidator());
        var registry = new AssistantProposalRegistry(List.of(
            new OntologyAssistantProposals(conceptDAO, conceptRelationDAO, ontology, permissionService), datasources));
        tools = new PlatformAssistantTools(
            dataSourceDAO, tableInfoDAO, columnInfoDAO, tableForeignKeyDAO,
            subjectTableDAO, tableRelationDAO, providerDAO, modelDAO, permissionService, graph, datasources,
            mcpServices, registry
        );
        user = new User();
        user.setId("u1");
        user.setName("admin");
        RequestContext.setUser(user);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("propose_platform_action offers every registered kind, describe_platform_action documents one, and only drafts the change")
    void proposePlatformActionDraftsRegisteredKinds() {
        var schema = tools.toolSchemas().stream()
            .map(tool -> (Map<?, ?>) tool.get("function"))
            .filter(function -> "propose_platform_action".equals(function.get("name")))
            .findFirst().orElseThrow();
        assertThat(JsonUtils.toJson(schema.get("parameters"))).contains("concept_create", "concept_relation_delete",
            "datasource_create", "tables_import", "metadata_sync");
        assertThat(schema.get("description").toString()).contains("describe_platform_action");
        assertThat(JsonUtils.parseJson(tools.describePlatformAction("concept_create")).path("usage").asText())
            .startsWith("target_id=subject_id");
        assertThatThrownBy(() -> tools.describePlatformAction("subject_drop")).isInstanceOf(DatiException.class);

        var proposals = new ArrayList<Proposal>();
        var args = JsonUtils.parseJson("""
            {"kind":"concept_create","target_id":"subject","reason":"catalog",
             "payload":{"code":"station","name":"Station","definition":"Production station",
                        "table_id":"stations","primary_key_column":"station_id"}}
            """);
        assertThat(tools.proposePlatformAction(args, proposals)).contains("proposal_created");
        assertThat(proposals).singleElement().satisfies(proposal -> {
            assertThat(proposal.kind()).isEqualTo("concept_create");
            assertThat(proposal.targetName()).isEqualTo("Station");
        });
        org.mockito.Mockito.verifyNoInteractions(ontology);

        var unknown = JsonUtils.parseJson("{\"kind\":\"subject_drop\",\"target_id\":\"s\",\"reason\":\"r\"}");
        assertThatThrownBy(() -> tools.proposePlatformAction(unknown, proposals)).isInstanceOf(DatiException.class);
        assertThat(proposals).hasSize(1);
    }

    @Test
    @DisplayName("listDatasources returns only datasources visible to current user")
    void listDatasourcesFiltersByPermission() {
        var ds1 = new DataSourcePO();
        ds1.setId("ds-1");
        ds1.setName("MES MySQL");
        ds1.setType(DbType.MYSQL);
        ds1.setDefaultSchema("mes");
        ds1.setCreatedBy("u1");

        var ds2 = new DataSourcePO();
        ds2.setId("ds-2");
        ds2.setName("Secret DB");
        ds2.setType(DbType.POSTGRESQL);
        ds2.setCreatedBy("u2");

        when(dataSourceDAO.findAll()).thenReturn(List.of(ds1, ds2));
        when(permissionService.can(user, ResourceType.DATA_SOURCE, "ds-1", Permission.VIEW, "u1"))
            .thenReturn(true);
        when(permissionService.can(user, ResourceType.DATA_SOURCE, "ds-2", Permission.VIEW, "u2"))
            .thenReturn(false);

        var result = JsonUtils.parseJson(tools.listDatasources());
        assertThat(result.path("datasources")).hasSize(1);
        assertThat(result.path("datasources").get(0).path("id").asText()).isEqualTo("ds-1");
        assertThat(result.path("datasources").get(0).path("name").asText()).isEqualTo("MES MySQL");
    }

    @Test
    @DisplayName("inspectTableSchema returns columns and foreign keys after permission check")
    void inspectTableSchemaReturnsColumnsAndForeignKeys() {
        var table = new TableInfoPO();
        table.setId("t-1");
        table.setDataSourceId("ds-1");
        table.setSchema("mes");
        table.setName("work_orders");
        table.setDescription("Work order header");

        var col = new ColumnInfoPO();
        col.setId("c-1");
        col.setTableId("t-1");
        col.setName("order_id");
        col.setColumnType("BIGINT");
        col.setPrimaryKey(true);
        col.setDescription("Primary key");

        var fk = new TableForeignKeyPO();
        fk.setTableId("t-1");
        fk.setColumnName("product_id");
        fk.setRefSchema("mes");
        fk.setRefTable("products");
        fk.setRefColumn("id");

        when(tableInfoDAO.findById("t-1")).thenReturn(Optional.of(table));
        when(columnInfoDAO.findByTableId("t-1")).thenReturn(List.of(col));
        when(tableForeignKeyDAO.findByTableId("t-1")).thenReturn(List.of(fk));

        var result = JsonUtils.parseJson(tools.inspectTableSchema("t-1"));
        verify(permissionService).requireDataSource("ds-1", Permission.VIEW);
        assertThat(result.path("table").path("name").asText()).isEqualTo("work_orders");
        assertThat(result.path("columns")).hasSize(1);
        assertThat(result.path("columns").get(0).path("primary_key").asBoolean()).isTrue();
        assertThat(result.path("foreign_keys")).hasSize(1);
        assertThat(result.path("foreign_keys").get(0).path("ref_table").asText()).isEqualTo("products");
    }

    @Test
    @DisplayName("listTableRelations returns subject relations with table names")
    void listTableRelationsReturnsSubjectRelations() {
        var rel = new TableRelationPO();
        rel.setId("r-1");
        rel.setSubjectId("s-1");
        rel.setFactTableId("t-1");
        rel.setFactColumn("product_id");
        rel.setDimensionTableId("t-2");
        rel.setDimensionColumn("id");
        rel.setCardinality("MANY_TO_ONE");

        var t1 = new TableInfoPO();
        t1.setId("t-1");
        t1.setName("work_orders");
        var t2 = new TableInfoPO();
        t2.setId("t-2");
        t2.setName("products");

        when(permissionService.canSubject("s-1", Permission.VIEW)).thenReturn(true);
        when(tableRelationDAO.findBySubjectId("s-1")).thenReturn(List.of(rel));
        when(tableInfoDAO.findAllById(any())).thenReturn(List.of(t1, t2));

        var result = JsonUtils.parseJson(tools.listTableRelations("s-1"));
        assertThat(result.path("relations")).hasSize(1);
        assertThat(result.path("relations").get(0).path("fact_table_name").asText()).isEqualTo("work_orders");
        assertThat(result.path("relations").get(0).path("dimension_table_name").asText()).isEqualTo("products");
    }

    @Test
    @DisplayName("listModelProviders requires admin and omits API key values")
    void listModelProvidersRequiresAdmin() {
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);
        assertThatThrownBy(() -> tools.listModelProviders()).isInstanceOf(DatiException.class);

        when(permissionService.isAdmin(any(User.class))).thenReturn(true);
        var provider = new AssistantProviderPO();
        provider.setId("p-1");
        provider.setName("CPA DeepSeek");
        provider.setBaseUrl("https://cpa.xquan.me:8111/v1");
        provider.setApiKey("encrypted-secret");
        provider.setEnabled(true);

        var model = new AssistantModelPO();
        model.setId("m-1");
        model.setProviderId("p-1");
        model.setModelName("deepseek-v4-1-flash-1017");
        model.setIsDefault(true);
        model.setEnabled(true);
        model.setChatCapable(true);

        when(providerDAO.findByDeletedFalseOrderByCreatedAtAsc()).thenReturn(List.of(provider));
        when(modelDAO.findByDeletedFalse()).thenReturn(List.of(model));

        var json = tools.listModelProviders();
        assertThat(json).doesNotContain("encrypted-secret");
        var parsed = JsonUtils.parseJson(json);
        assertThat(parsed.path("providers")).hasSize(1);
        assertThat(parsed.path("providers").get(0).path("models").get(0).path("model_name").asText())
            .isEqualTo("deepseek-v4-1-flash-1017");
    }

    @Test
    @DisplayName("listTables matches table aliases")
    void listTablesMatchesAliases() {
        var table = new TableInfoPO();
        table.setId("t-1");
        table.setDataSourceId("ds-1");
        table.setSchema("public");
        table.setName("fct_wo");
        table.setAliases(List.of("工单表"));
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(table));

        var json = tools.listTables(null, "ds-1", "工单");
        assertThat(json).contains("fct_wo");
    }

    @Test
    @DisplayName("listRemoteTables lists the default schema of the live database and marks imported tables")
    void listRemoteTablesMarksImportedTables() throws SQLException {
        var ds = new DataSourcePO();
        ds.setId("ds-1");
        ds.setDefaultSchema("mes");
        when(dataSourceDAO.findById("ds-1")).thenReturn(Optional.of(ds));
        when(jdbcMetaService.getSchemas("ds-1")).thenReturn(List.of("mes", "archive"));
        when(jdbcMetaService.getTables("ds-1", "mes")).thenReturn(List.of(
            new Table("orders", "订单"), new Table("order_items", null), new Table("customers", "客户")));
        var imported = new TableInfoPO();
        imported.setName("ORDERS");
        when(tableInfoDAO.findByDataSourceIdAndSchema("ds-1", "mes")).thenReturn(List.of(imported));

        assertThat(JsonUtils.parseJson(tools.listRemoteTables("ds-1", "", ""))).isEqualTo(JsonUtils.parseJson("""
            {"datasource_id":"ds-1","schema":"mes","schemas":["mes","archive"],
             "tables":[{"name":"orders","comment":"订单","imported":true},
                       {"name":"order_items","comment":"","imported":false},
                       {"name":"customers","comment":"客户","imported":false}],
             "truncated":false}
            """));
        assertThat(remoteNames(tools.listRemoteTables("ds-1", "mes", "ORDER"))).containsExactly("orders", "order_items");
        assertThat(remoteNames(tools.listRemoteTables("ds-1", "mes", "客户"))).containsExactly("customers");
    }

    @Test
    @DisplayName("listRemoteTables returns at most 50 tables and says so")
    void listRemoteTablesIsCapped() throws SQLException {
        when(jdbcMetaService.getSchemas("ds-1")).thenReturn(List.of("mes"));
        when(jdbcMetaService.getTables("ds-1", "mes")).thenReturn(IntStream.range(0, 60)
            .mapToObj(i -> new Table("t" + i, "")).toList());

        var result = JsonUtils.parseJson(tools.listRemoteTables("ds-1", "mes", ""));
        assertThat(result.path("tables")).hasSize(50);
        assertThat(result.path("truncated").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("listRemoteTables needs view permission and reports a failed connection as a datasource error")
    void listRemoteTablesNeedsViewAndAConnection() throws SQLException {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireDataSource("ds-2", Permission.VIEW);
        assertThatThrownBy(() -> tools.listRemoteTables("ds-2", "", ""))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verifyNoInteractions(jdbcMetaService);

        when(jdbcMetaService.getSchemas("ds-1")).thenThrow(new SQLException("Communications link failure", "08S01"));
        assertThatThrownBy(() -> tools.listRemoteTables("ds-1", "", ""))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.DS_SQL_ERROR));
    }

    private static List<String> remoteNames(String json) {
        return JsonUtils.parseJson(json).path("tables").values().stream().map(table -> table.path("name").asText()).toList();
    }
}
