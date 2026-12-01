package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.service.ColumnService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableForeignKeyPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.DbType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.AssistantModelDAO;
import com.dati.semantic.repository.dao.AssistantProviderDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.AssistantModelPO;
import com.dati.semantic.repository.po.AssistantProviderPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.semantic.repository.po.TermPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PlatformAssistantTools tests")
class PlatformAssistantToolsTest {

    @Mock DataSourceDAO dataSourceDAO;
    @Mock TableInfoDAO tableInfoDAO;
    @Mock ColumnInfoDAO columnInfoDAO;
    @Mock TableForeignKeyDAO tableForeignKeyDAO;
    @Mock SubjectDAO subjectDAO;
    @Mock SubjectTableDAO subjectTableDAO;
    @Mock TableRelationDAO tableRelationDAO;
    @Mock TermDAO termDAO;
    @Mock AssistantProviderDAO providerDAO;
    @Mock AssistantModelDAO modelDAO;
    @Mock SubjectService subjectService;
    @Mock TermService termService;
    @Mock TableRelationService tableRelationService;
    @Mock ColumnService columnService;
    @Mock PermissionService permissionService;
    @Mock OntologyAssistantProposals ontology;
    @Mock OntologyGraphService graph;

    private PlatformAssistantTools tools;
    private User user;

    @BeforeEach
    void setUp() {
        tools = new PlatformAssistantTools(
            dataSourceDAO, tableInfoDAO, columnInfoDAO, tableForeignKeyDAO,
            subjectDAO, subjectTableDAO, tableRelationDAO, termDAO,
            providerDAO, modelDAO, subjectService, termService,
            tableRelationService, columnService, permissionService, ontology, graph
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
    void dispatchesOntologyActionsThroughProposalAndConfirmation() {
        var proposals = new ArrayList<Proposal>();
        var args = JsonUtils.parseJson("""
            {"kind":"concept_create","target_id":"subject","payload":{"name":"Station"},"reason":"catalog"}
            """);
        var proposal = new Proposal("concept_create", "subject", "Station", "create",
            "", "{\"name\":\"Station\"}", "catalog", "new");
        when(ontology.propose("concept_create", "subject", args.path("payload"), "catalog")).thenReturn(proposal);

        assertThat(tools.proposePlatformAction(args, proposals)).contains("proposal_created");
        assertThat(proposals).containsExactly(proposal);
        org.mockito.Mockito.verify(ontology, org.mockito.Mockito.never()).apply(any());
        when(ontology.apply(proposal)).thenReturn("applied");
        assertThat(tools.applyProposal(proposal)).isEqualTo("applied");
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
        when(permissionService.can("u1", "admin", ResourceType.DATA_SOURCE, "ds-1", Permission.VIEW, "u1"))
            .thenReturn(true);
        when(permissionService.can("u1", "admin", ResourceType.DATA_SOURCE, "ds-2", Permission.VIEW, "u2"))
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
        when(permissionService.isAdmin("admin")).thenReturn(false);
        assertThatThrownBy(() -> tools.listModelProviders()).isInstanceOf(DatiException.class);

        when(permissionService.isAdmin("admin")).thenReturn(true);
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
    @DisplayName("propose and apply term_create creates term through TermService")
    void proposeAndApplyTermCreate() {
        var subject = new SubjectPO();
        subject.setId("s-1");
        subject.setName("Manufacturing");
        when(subjectDAO.findById("s-1")).thenReturn(Optional.of(subject));
        when(permissionService.canSubject("s-1", Permission.EDIT)).thenReturn(true);

        var proposals = new ArrayList<Proposal>();
        var args = JsonUtils.parseJson(JsonUtils.toJson(Map.of(
            "kind", "term_create",
            "target_id", "s-1",
            "payload", Map.of("name", "一次通过率", "description", "首次检验合格比率", "aliases", List.of("FPY")),
            "reason", "Add core quality term"
        )));
        var res = JsonUtils.parseJson(tools.proposePlatformAction(args, proposals));
        assertThat(res.path("status").asText()).isEqualTo("proposal_created");
        assertThat(proposals).hasSize(1);

        var applied = tools.applyProposal(proposals.get(0));
        assertThat(applied).isEqualTo("applied");
        var captor = ArgumentCaptor.forClass(Term.class);
        verify(termService).createTerm(captor.capture());
        assertThat(captor.getValue().getSubjectId()).isEqualTo("s-1");
        assertThat(captor.getValue().getName()).isEqualTo("一次通过率");
        assertThat(captor.getValue().getAliases()).containsExactly("FPY");
    }

    @Test
    @DisplayName("propose and apply relation_create creates table relation through TableRelationService")
    void proposeAndApplyRelationCreate() {
        var subject = new SubjectPO();
        subject.setId("s-1");
        subject.setName("Manufacturing");
        when(subjectDAO.findById("s-1")).thenReturn(Optional.of(subject));
        when(permissionService.canSubject("s-1", Permission.EDIT)).thenReturn(true);

        var proposals = new ArrayList<Proposal>();
        var args = JsonUtils.parseJson(JsonUtils.toJson(Map.of(
            "kind", "relation_create",
            "target_id", "s-1",
            "payload", Map.of(
                "fact_table_id", "t-1",
                "fact_column", "product_id",
                "dimension_table_id", "t-2",
                "dimension_column", "id",
                "cardinality", "MANY_TO_ONE"
            ),
            "reason", "Link work orders to products"
        )));
        tools.proposePlatformAction(args, proposals);
        assertThat(proposals).hasSize(1);

        tools.applyProposal(proposals.get(0));
        var captor = ArgumentCaptor.forClass(TableRelation.class);
        verify(tableRelationService).createRelation(eq("s-1"), captor.capture());
        assertThat(captor.getValue().getFactColumn()).isEqualTo("product_id");
        assertThat(captor.getValue().getDimensionColumn()).isEqualTo("id");
    }

    @Test
    @DisplayName("propose and apply provider_model_create adds model under existing provider")
    void proposeAndApplyProviderModelCreate() {
        when(permissionService.isAdmin("admin")).thenReturn(true);
        var provider = new AssistantProviderPO();
        provider.setId("p-1");
        provider.setName("CPA DeepSeek");
        provider.setEnabled(true);
        provider.setDeleted(false);
        when(providerDAO.findById("p-1")).thenReturn(Optional.of(provider));
        when(modelDAO.findByDeletedFalse()).thenReturn(List.of());
        when(modelDAO.save(any(AssistantModelPO.class))).thenAnswer(inv -> inv.getArgument(0));

        var proposals = new ArrayList<Proposal>();
        var args = JsonUtils.parseJson(JsonUtils.toJson(Map.of(
            "kind", "provider_model_create",
            "target_id", "p-1",
            "payload", Map.of("model_name", "deepseek-v4-pro", "is_default", false),
            "reason", "Add pro model"
        )));
        tools.proposePlatformAction(args, proposals);
        assertThat(proposals).hasSize(1);

        assertThat(tools.applyProposal(proposals.get(0))).isEqualTo("applied");
        var captor = ArgumentCaptor.forClass(AssistantModelPO.class);
        verify(modelDAO).save(captor.capture());
        assertThat(captor.getValue().getId()).isNull();
        assertThat(captor.getValue().getProviderId()).isEqualTo("p-1");
        assertThat(captor.getValue().getModelName()).isEqualTo("deepseek-v4-pro");
        assertThat(captor.getValue().getChatCapable()).isTrue();
    }

    @Test
    @DisplayName("subject_create requires datasource_id and sets owner; subject_update preserves aliases")
    void subjectCreateAndUpdatePreserveInvariants() {
        var proposals = new ArrayList<Proposal>();
        var missingDs = JsonUtils.parseJson(JsonUtils.toJson(Map.of(
            "kind", "subject_create",
            "target_id", "",
            "payload", Map.of("name", "Sales"),
            "reason", "Create sales subject"
        )));
        assertThat(tools.proposePlatformAction(missingDs, proposals)).contains("error");
        assertThat(proposals).isEmpty();

        var validCreate = JsonUtils.parseJson(JsonUtils.toJson(Map.of(
            "kind", "subject_create",
            "target_id", "ds-1",
            "payload", Map.of("name", "Sales", "description", "Sales analytics"),
            "reason", "Create sales subject"
        )));
        tools.proposePlatformAction(validCreate, proposals);
        assertThat(proposals).hasSize(1);
        assertThat(tools.applyProposal(proposals.get(0))).isEqualTo("applied");
        var createCaptor = ArgumentCaptor.forClass(com.dati.semantic.domain.model.Subject.class);
        verify(subjectService).createSubject(createCaptor.capture());
        assertThat(createCaptor.getValue().getDatasourceId()).isEqualTo("ds-1");
        assertThat(createCaptor.getValue().getCreatedBy()).isEqualTo("u1");

        var subjectPo = new SubjectPO();
        subjectPo.setId("sub-1");
        subjectPo.setName("Sales");
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subjectPo));
        when(permissionService.canSubject("sub-1", Permission.EDIT)).thenReturn(true);

        var updateProposals = new ArrayList<Proposal>();
        var updateArgs = JsonUtils.parseJson(JsonUtils.toJson(Map.of(
            "kind", "subject_update",
            "target_id", "sub-1",
            "payload", Map.of("field", "description", "value", "Updated desc"),
            "reason", "Clarify subject"
        )));
        tools.proposePlatformAction(updateArgs, updateProposals);
        assertThat(tools.applyProposal(updateProposals.get(0))).isEqualTo("applied");
        var updateCaptor = ArgumentCaptor.forClass(com.dati.semantic.domain.model.Subject.class);
        verify(subjectService).updateSubject(eq("sub-1"), updateCaptor.capture());
        assertThat(updateCaptor.getValue().getAliases()).isNull();
        assertThat(updateCaptor.getValue().getDescription()).isEqualTo("Updated desc");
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
    @DisplayName("propose and apply column_update updates column description through ColumnService")
    void proposeAndApplyColumnUpdate() {
        var col = new ColumnInfoPO();
        col.setId("c-1");
        col.setTableId("t-1");
        col.setName("status");
        col.setDescription("old");
        var table = new TableInfoPO();
        table.setId("t-1");
        table.setDataSourceId("ds-1");
        table.setName("work_orders");

        when(columnInfoDAO.findById("c-1")).thenReturn(Optional.of(col));
        when(tableInfoDAO.findById("t-1")).thenReturn(Optional.of(table));

        var proposals = new ArrayList<Proposal>();
        var args = JsonUtils.parseJson(JsonUtils.toJson(Map.of(
            "kind", "column_update",
            "target_id", "c-1",
            "payload", Map.of("field", "description", "value", "工单状态：0待产 1生产中 2完工"),
            "reason", "Document work order status values"
        )));
        tools.proposePlatformAction(args, proposals);
        assertThat(proposals).hasSize(1);

        assertThat(tools.applyProposal(proposals.get(0))).isEqualTo("applied");
        var captor = ArgumentCaptor.forClass(ColumnInfo.class);
        verify(columnService).updateColumn(eq("ds-1"), eq("t-1"), eq("c-1"), captor.capture());
        assertThat(captor.getValue().getDescription()).isEqualTo("工单状态：0待产 1生产中 2完工");
    }
}
