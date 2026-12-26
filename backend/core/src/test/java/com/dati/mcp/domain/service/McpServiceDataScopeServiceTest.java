package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceDataScopeDAO;
import com.dati.mcp.repository.mapper.McpServiceDataScopeMapper;
import com.dati.mcp.repository.po.McpServiceDataScopePO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.service.SubjectService;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("McpServiceDataScopeService unit tests")
class McpServiceDataScopeServiceTest {

    @Mock
    private McpServiceDataScopeDAO dataScopeDAO;

    @Mock
    private SubjectService subjectService;

    @Mock
    private McpServiceDAO mcpServiceDAO;

    @Mock
    private DataSourceDAO dataSourceDAO;

    @Mock
    private SubjectDAO subjectDAO;

    @Mock
    private PermissionService permissionService;

    @InjectMocks
    private McpServiceDataScopeService dataScopeService;

    @Captor
    ArgumentCaptor<List<McpServiceDataScopePO>> captor;

    private McpServiceDataScope testDataSourceScope;
    private McpServiceDataScope testSubjectScope;

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(TestFixtures.TEST_USER_ID);
        user.setName("qa-user");
        RequestContext.setUser(user);
        McpServicePO sampleService = TestFixtures.createTestMcpServicePO();
        sampleService.setId(TestFixtures.TEST_MCP_SERVICE_ID);
        sampleService.setCreatedBy(TestFixtures.TEST_USER_ID);
        lenient().when(mcpServiceDAO.findById(anyString())).thenReturn(Optional.of(sampleService));
        lenient().when(mcpServiceDAO.existsById(anyString())).thenReturn(true);
        testDataSourceScope = new McpServiceDataScope();
        testDataSourceScope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        testDataSourceScope.setScopeType(McpDataScopeType.DATA_SOURCE);
        testDataSourceScope.setReferenceId(TestFixtures.TEST_DATASOURCE_ID);

        testSubjectScope = new McpServiceDataScope();
        testSubjectScope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        testSubjectScope.setScopeType(McpDataScopeType.SUBJECT);
        testSubjectScope.setReferenceId("subject-001");
    }

    @AfterEach
    void tearDown() {
        RequestContext.getContext().clear();
    }


    private McpServiceDataScope schemaScope(String... schemas) {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(TestFixtures.TEST_DATASOURCE_ID);
        scope.setAccessMode(McpDataScopeAccessMode.SCHEMA_SCOPE);
        scope.setAllowedSchemas(List.of(schemas));
        return scope;
    }

    /** stub 默认 scope（ds-001 数据源 + subject-001 主题）的 owner 查询，owner = 当前用户。 */
    private void stubScopeOwners() {
        DataSourcePO ds = new DataSourcePO();
        ds.setId(TestFixtures.TEST_DATASOURCE_ID);
        ds.setCreatedBy(TestFixtures.TEST_USER_ID);
        lenient().when(dataSourceDAO.findById(TestFixtures.TEST_DATASOURCE_ID)).thenReturn(Optional.of(ds));
        SubjectPO subject = new SubjectPO();
        subject.setId("subject-001");
        subject.setCreatedBy(TestFixtures.TEST_USER_ID);
        lenient().when(subjectDAO.findById("subject-001")).thenReturn(Optional.of(subject));
    }

    @Test
    @DisplayName("Save data scope - inserts new scopes with the current operator")
    void saveDataScope_shouldInsertWithOperator() {
        List<McpServiceDataScope> scopes = List.of(testDataSourceScope, testSubjectScope);
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        stubScopeOwners();
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(List.of());

        dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID, scopes);

        verify(dataScopeDAO, never()).deleteAllByServiceId(anyString());
        verify(dataScopeDAO, never()).deleteAll(any());
        verify(dataScopeDAO).saveAll(captor.capture());
        List<McpServiceDataScopePO> saved = captor.getValue();
        assertThat(saved).hasSize(2);
        assertThat(saved.get(0).getScopeType()).isEqualTo(McpDataScopeType.DATA_SOURCE);
        assertThat(saved.get(1).getScopeType()).isEqualTo(McpDataScopeType.SUBJECT);
        assertThat(saved).allSatisfy(po -> {
            assertThat(po.getCreatedBy()).isEqualTo(TestFixtures.TEST_USER_ID);
            assertThat(po.getUpdatedBy()).isEqualTo(TestFixtures.TEST_USER_ID);
        });
    }

    @Test
    @DisplayName("Save data scope - keeps an unchanged row and inserts only new scopes")
    void saveDataScope_keepsUnchangedRowAudit() {
        McpServiceDataScopePO existing = McpServiceDataScopeMapper.toPO(testDataSourceScope);
        existing.setId("scope-1");
        existing.setCreatedBy("creator");
        existing.setUpdatedBy("editor");
        existing.setCreatedAt(java.time.Instant.parse("2026-01-01T00:00:00Z"));
        existing.setUpdatedAt(java.time.Instant.parse("2026-01-02T00:00:00Z"));
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        stubScopeOwners();
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new java.util.ArrayList<>(List.of(existing)));

        dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID,
                List.of(testDataSourceScope, testSubjectScope));

        verify(dataScopeDAO, never()).deleteAll(any());
        verify(dataScopeDAO).saveAll(captor.capture());
        assertThat(captor.getValue()).singleElement().satisfies(saved -> {
            assertThat(saved.getScopeType()).isEqualTo(McpDataScopeType.SUBJECT);
            assertThat(saved.getCreatedBy()).isEqualTo(TestFixtures.TEST_USER_ID);
        });
        assertThat(existing.getId()).isEqualTo("scope-1");
        assertThat(existing.getCreatedBy()).isEqualTo("creator");
        assertThat(existing.getUpdatedBy()).isEqualTo("editor");
        assertThat(existing.getCreatedAt()).isEqualTo(java.time.Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(existing.getUpdatedAt()).isEqualTo(java.time.Instant.parse("2026-01-02T00:00:00Z"));
    }

    @Test
    @DisplayName("Save data scope - reordering allowed schemas keeps the unchanged row and its audit")
    void saveDataScope_reorderedSchemas_keepsUnchangedRowAudit() {
        McpServiceDataScopePO existing = McpServiceDataScopeMapper.toPO(schemaScope("public", "sandbox"));
        existing.setId("scope-1");
        existing.setCreatedBy("creator");
        existing.setUpdatedBy("editor");
        existing.setCreatedAt(java.time.Instant.parse("2026-01-01T00:00:00Z"));
        existing.setUpdatedAt(java.time.Instant.parse("2026-01-02T00:00:00Z"));
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        stubScopeOwners();
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new java.util.ArrayList<>(List.of(existing)));

        dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID,
                List.of(schemaScope("sandbox", "public")));

        verify(dataScopeDAO, never()).deleteAll(any());
        verify(dataScopeDAO, never()).saveAll(any());
        assertThat(existing.getId()).isEqualTo("scope-1");
        assertThat(existing.getAllowedSchemas()).containsExactly("public", "sandbox");
        assertThat(existing.getCreatedBy()).isEqualTo("creator");
        assertThat(existing.getUpdatedBy()).isEqualTo("editor");
        assertThat(existing.getCreatedAt()).isEqualTo(java.time.Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(existing.getUpdatedAt()).isEqualTo(java.time.Instant.parse("2026-01-02T00:00:00Z"));
    }

    @Test
    @DisplayName("Save data scope - replaces a changed row with a new one")
    void saveDataScope_replacesChangedRowWithOperator() {
        McpServiceDataScopePO existing = McpServiceDataScopeMapper.toPO(testDataSourceScope);
        existing.setId("scope-1");
        existing.setCreatedBy("creator");
        existing.setUpdatedBy("editor");
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        stubScopeOwners();
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new java.util.ArrayList<>(List.of(existing)));

        dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID,
                List.of(schemaScope("public")));

        verify(dataScopeDAO).deleteAll(List.of(existing));
        verify(dataScopeDAO).saveAll(captor.capture());
        McpServiceDataScopePO saved = captor.getValue().getFirst();
        assertThat(saved.getAccessMode()).isEqualTo(McpDataScopeAccessMode.SCHEMA_SCOPE);
        assertThat(saved.getAllowedSchemas()).containsExactly("public");
        assertThat(saved.getCreatedBy()).isEqualTo(TestFixtures.TEST_USER_ID);
    }


    @Test
    @DisplayName("Save data scope - SCHEMA_SCOPE trims and deduplicates schemas")
    void saveDataScope_schemaScope_shouldNormalizeSchemas() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        stubScopeOwners();
        when(dataScopeDAO.saveAll(any())).thenReturn(List.of());

        dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID,
                List.of(schemaScope(" sandbox ", "sandbox", "public", " ")));

        verify(dataScopeDAO).saveAll(captor.capture());
        McpServiceDataScopePO saved = captor.getValue().getFirst();
        assertThat(saved.getAccessMode()).isEqualTo(McpDataScopeAccessMode.SCHEMA_SCOPE);
        assertThat(saved.getAllowedSchemas()).containsExactly("sandbox", "public");
    }

    @Test
    @DisplayName("Save data scope - SCHEMA_SCOPE requires at least one schema")
    void saveDataScope_schemaScopeWithoutSchemas_shouldThrow() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        stubScopeOwners();

        DatiException e = assertThrows(DatiException.class,
                () -> dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID,
                        List.of(schemaScope())));

        assertThat(e.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        verify(dataScopeDAO, never()).deleteAllByServiceId(anyString());
        verify(dataScopeDAO, never()).saveAll(any());
    }

    @Test
    @DisplayName("Save data scope - IMPORTED_TABLES clears allowed schemas")
    void saveDataScope_importedTables_shouldClearSchemas() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        stubScopeOwners();
        when(dataScopeDAO.saveAll(any())).thenReturn(List.of());
        testDataSourceScope.setAccessMode(McpDataScopeAccessMode.IMPORTED_TABLES);
        testDataSourceScope.setAllowedSchemas(List.of("public"));

        dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID,
                List.of(testDataSourceScope));

        verify(dataScopeDAO).saveAll(captor.capture());
        McpServiceDataScopePO saved = captor.getValue().getFirst();
        assertThat(saved.getAccessMode()).isEqualTo(McpDataScopeAccessMode.IMPORTED_TABLES);
        assertThat(saved.getAllowedSchemas()).isEmpty();
    }

    @Test
    @DisplayName("Save data scope - SUBJECT forces IMPORTED_TABLES and clears schemas")
    void saveDataScope_subject_shouldForceImportedTables() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        stubScopeOwners();
        when(dataScopeDAO.saveAll(any())).thenReturn(List.of());
        testSubjectScope.setAccessMode(McpDataScopeAccessMode.SCHEMA_SCOPE);
        testSubjectScope.setAllowedSchemas(List.of("public"));

        dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID,
                List.of(testSubjectScope));

        verify(dataScopeDAO).saveAll(captor.capture());
        McpServiceDataScopePO saved = captor.getValue().getFirst();
        assertThat(saved.getAccessMode()).isEqualTo(McpDataScopeAccessMode.IMPORTED_TABLES);
        assertThat(saved.getAllowedSchemas()).isEmpty();
    }

    @Test
    @DisplayName("Save data scope - empty list clears existing")
    void saveDataScope_empty_shouldDeleteAll() {
        McpServiceDataScopePO existing = McpServiceDataScopeMapper.toPO(testDataSourceScope);
        existing.setId("scope-1");
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(Optional.of(TestFixtures.createTestMcpServicePO()));
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(new java.util.ArrayList<>(List.of(existing)));

        dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID, List.of());

        verify(dataScopeDAO).deleteAll(List.of(existing));
        verify(dataScopeDAO, never()).deleteAllByServiceId(anyString());
        verify(dataScopeDAO, times(0)).saveAll(any());
    }

    @Test
    @DisplayName("Query data scope - throws MS_SERVICE_NOT_FOUND when service does not exist")
    void getDataScope_serviceNotFound_shouldThrow() {
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.empty());

        DatiException e = assertThrows(DatiException.class,
            () -> dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID));
        assertThat(e.getCode()).isEqualTo(ErrorCode.MS_SERVICE_NOT_FOUND);
    }

    @Test
    @DisplayName("Query data scope - returns plain model list (no names)")
    void getDataScope_shouldReturnModels() {
        McpServiceDataScopePO po1 = McpServiceDataScopeMapper.toPO(testDataSourceScope);
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(List.of(po1));

        List<McpServiceDataScope> result = dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().getScopeType()).isEqualTo(McpDataScopeType.DATA_SOURCE);
        assertThat(result.getFirst().getReferenceId()).isEqualTo(TestFixtures.TEST_DATASOURCE_ID);
    }

    @Test
    @DisplayName("Query data scope - returns empty list when no records")
    void getDataScope_noRecords_shouldReturnEmpty() {
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(List.of());

        List<McpServiceDataScope> result = dataScopeService.getDataScope(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("Resolve data source IDs - returns directly when only DATA_SOURCE")
    void getResolvedDataSourceIds_onlyDataSource_shouldReturnDirectIds() {
        McpServiceDataScopePO po1 = McpServiceDataScopeMapper.toPO(testDataSourceScope);
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(List.of(po1));

        Set<String> result = dataScopeService.getResolvedDataSourceIds(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(result).containsExactly(TestFixtures.TEST_DATASOURCE_ID);
        verify(subjectService, never()).getSubjectsByIds(any());
    }

    @Test
    @DisplayName("Resolve data source IDs - resolves datasourceId through SUBJECT")
    void getResolvedDataSourceIds_throughSubject_shouldResolve() {
        McpServiceDataScopePO subjectScopePO = McpServiceDataScopeMapper.toPO(testSubjectScope);
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(List.of(subjectScopePO));

        Subject subject = new Subject();
        subject.setId("subject-001");
        subject.setName("Sales Subject");
        subject.setDatasourceId(TestFixtures.TEST_DATASOURCE_ID);
        when(subjectService.getSubjectsByIds(List.of("subject-001"))).thenReturn(List.of(subject));

        Set<String> result = dataScopeService.getResolvedDataSourceIds(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(result).containsExactly(TestFixtures.TEST_DATASOURCE_ID);
    }

    @Test
    @DisplayName("Resolve data source IDs - deduplicates direct refs and subject resolution")
    void getResolvedDataSourceIds_shouldDeduplicate() {
        McpServiceDataScopePO dsScopePO = McpServiceDataScopeMapper.toPO(testDataSourceScope);
        McpServiceDataScopePO subjectScopePO = McpServiceDataScopeMapper.toPO(testSubjectScope);

        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(List.of(dsScopePO, subjectScopePO));

        Subject subject = new Subject();
        subject.setId("subject-001");
        subject.setName("Sales Subject");
        subject.setDatasourceId(TestFixtures.TEST_DATASOURCE_ID);
        when(subjectService.getSubjectsByIds(List.of("subject-001"))).thenReturn(List.of(subject));

        Set<String> result = dataScopeService.getResolvedDataSourceIds(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(result).hasSize(1);
        assertThat(result).contains(TestFixtures.TEST_DATASOURCE_ID);
    }

    @Test
    @DisplayName("Resolve data source IDs - empty scope returns empty set")
    void getResolvedDataSourceIds_empty_shouldReturnEmpty() {
        when(dataScopeDAO.findAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID))
                .thenReturn(List.of());

        Set<String> result = dataScopeService.getResolvedDataSourceIds(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("Save data scope - denies without service EDIT permission")
    void saveDataScope_requiresServiceEdit() {
        McpServicePO other = TestFixtures.createTestMcpServicePO();
        other.setCreatedBy("other-user");
        when(mcpServiceDAO.findById(TestFixtures.TEST_MCP_SERVICE_ID)).thenReturn(Optional.of(other));
        org.mockito.Mockito.doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
                .when(permissionService).requireMcpService(other, Permission.EDIT);

        DatiException ex = assertThrows(DatiException.class,
                () -> dataScopeService.saveDataScope(TestFixtures.TEST_MCP_SERVICE_ID, List.of(testDataSourceScope)));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    @DisplayName("Validate scope - rejects a missing data source")
    void validateScopePermission_rejectsMissingDataSource() {
        when(dataSourceDAO.findById(TestFixtures.TEST_DATASOURCE_ID)).thenReturn(Optional.empty());

        DatiException ex = assertThrows(DatiException.class,
                () -> dataScopeService.validateScopePermission(List.of(testDataSourceScope)));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.DS_NOT_FOUND);
    }

    @Test
    @DisplayName("Validate scope - accepts any existing data source regardless of creator")
    void validateScopePermission_acceptsExistingDataSource() {
        DataSourcePO ds = new DataSourcePO();
        ds.setId(TestFixtures.TEST_DATASOURCE_ID);
        ds.setCreatedBy("other-user");
        when(dataSourceDAO.findById(TestFixtures.TEST_DATASOURCE_ID)).thenReturn(Optional.of(ds));

        assertThatCode(() -> dataScopeService.validateScopePermission(List.of(testDataSourceScope)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Validate scope - rejects a missing subject")
    void validateScopePermission_rejectsMissingSubject() {
        when(subjectDAO.findById("subject-001")).thenReturn(Optional.empty());

        DatiException ex = assertThrows(DatiException.class,
                () -> dataScopeService.validateScopePermission(List.of(testSubjectScope)));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.SM_SUBJECT_NOT_FOUND);
    }
}

