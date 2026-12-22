package com.dati.datasource.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.PageReq;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.domain.service.TableStructureSyncService;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.datasource.server.pojo.AddTableRequest;
import com.dati.db.Column;
import com.dati.db.Table;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.ToolResultCache;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.mcp.server.pojo.TableListData;
import com.dati.mcp.server.pojo.ToolTestData;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import com.dati.semantic.domain.service.IndexSyncWarningContext;
import com.dati.semantic.domain.service.SemanticRevisionRegistry;
import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;

import java.sql.SQLException;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

@ExtendWith(MockitoExtension.class)
@DisplayName("TableService unit tests")
class TableServiceTest {

    @Mock
    private TableInfoDAO tableInfoDAO;

    @Mock
    private ColumnInfoDAO columnInfoDAO;

    @Mock
    private JdbcMetaService jdbcMetaService;

    @Mock
    private SemanticSearchEngine semanticIndexService;

    @Mock
    private PermissionService permissionService;

    @Mock
    private TermRelationDAO termRelationDAO;

    @Mock
    private TableRelationDAO tableRelationDAO;

    @Mock
    private SubjectTableDAO subjectTableDAO;

    @Mock
    private TableForeignKeyDAO tableForeignKeyDAO;

    @Mock
    private TableStructureSyncService tableStructureSyncService;

    @Mock
    private org.springframework.context.ApplicationEventPublisher events;

    @InjectMocks
    private TableService tableService;

    private TableInfoPO testTableInfoPO;

    @BeforeEach
    void setUp() {
        testTableInfoPO = TestFixtures.createTestTableInfoPO();
    }

    @Test
    @DisplayName("Paged query tables - without keyword")
    void getTables_withoutKeyword() {
        // given
        PageReq pageReq = new PageReq();
        pageReq.setPage(1);
        pageReq.setSize(10);

        Page<TableInfoPO> page = new PageImpl<>(List.of(testTableInfoPO));
        when(tableInfoDAO.findByDataSourceId(eq(TestFixtures.TEST_DATASOURCE_ID), any()))
            .thenReturn(page);

        // when
        Page<TableInfo> result = tableService.getTables(pageReq, TestFixtures.TEST_DATASOURCE_ID, null);

        // then
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().getFirst().getId()).isEqualTo(TestFixtures.TEST_TABLE_ID);
    }

    @Test
    @DisplayName("Paged query tables - with keyword")
    void getTables_withKeyword() {
        // given
        PageReq pageReq = new PageReq();
        pageReq.setPage(1);
        pageReq.setSize(10);

        Page<TableInfoPO> page = new PageImpl<>(List.of(testTableInfoPO));
        when(tableInfoDAO.findByDataSourceIdAndKeyword(
            eq(TestFixtures.TEST_DATASOURCE_ID), eq("test"), any()))
            .thenReturn(page);

        // when
        Page<TableInfo> result = tableService.getTables(pageReq, TestFixtures.TEST_DATASOURCE_ID, "test");

        // then
        assertThat(result.getContent()).hasSize(1);
    }

    @Test
    @DisplayName("Get added tables - returns schema and name")
    void getAddedTables_shouldReturnSchemaAndName() {
        // given
        when(tableInfoDAO.findByDataSourceId(TestFixtures.TEST_DATASOURCE_ID))
            .thenReturn(List.of(testTableInfoPO));

        // when
        List<TableInfo> result = tableService.getAddedTables(TestFixtures.TEST_DATASOURCE_ID);

        // then
        assertThat(result).hasSize(1);
        assertThat(result.getFirst().getSchema()).isEqualTo("public");
        assertThat(result.getFirst().getName()).isEqualTo("test_table");
    }

    @Test
    @DisplayName("Batch add tables - success")
    void batchAddTables_shouldAddTablesWithColumns() throws SQLException {
        // given
        when(jdbcMetaService.getTables(TestFixtures.TEST_DATASOURCE_ID, "public"))
            .thenReturn(List.of(new Table("new_table", "")));
        // given
        AddTableRequest request = new AddTableRequest();
        request.setName("new_table");
        request.setSchema("public");
        
        Column mockColumn = mock(Column.class);
        when(mockColumn.name()).thenReturn("col1");
        when(mockColumn.type()).thenReturn("VARCHAR");
        when(mockColumn.comment()).thenReturn("Column comment");
        
        when(jdbcMetaService.getColumns(TestFixtures.TEST_DATASOURCE_ID, "public", "new_table"))
            .thenReturn(List.of(mockColumn));
        when(tableInfoDAO.save(any(TableInfoPO.class))).thenReturn(testTableInfoPO);
        when(columnInfoDAO.save(any(ColumnInfoPO.class))).thenReturn(TestFixtures.createTestColumnInfoPO());

        User mockUser = mock(User.class);
        when(mockUser.getId()).thenReturn(TestFixtures.TEST_USER_ID);

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(mockUser);

            // when
            List<String> result = tableService.batchAddTables(TestFixtures.TEST_DATASOURCE_ID, List.of(request));

            // then
            assertThat(result).hasSize(1);
            verify(tableInfoDAO).save(any(TableInfoPO.class));
            verify(columnInfoDAO).save(any(ColumnInfoPO.class));
            verify(semanticIndexService).saveBatch(anyList());
        }
    }

    @Test
    @DisplayName("Batch add tables - throws when column sync fails")
    void batchAddTables_shouldThrowWhenSyncColumnsFails() throws SQLException {
        // given
        AddTableRequest request = new AddTableRequest();
        request.setName("new_table");
        request.setSchema("public");

        when(jdbcMetaService.getTables(TestFixtures.TEST_DATASOURCE_ID, "public"))
            .thenReturn(List.of(new Table("new_table", "")));
        when(jdbcMetaService.getColumns(TestFixtures.TEST_DATASOURCE_ID, "public", "new_table"))
            .thenThrow(new SQLException("Connection failed"));
        when(tableInfoDAO.save(any(TableInfoPO.class))).thenReturn(testTableInfoPO);

        User mockUser = mock(User.class);
        when(mockUser.getId()).thenReturn(TestFixtures.TEST_USER_ID);

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(mockUser);

            // when & then
            RuntimeException exception = assertThrows(RuntimeException.class, () ->
                tableService.batchAddTables(TestFixtures.TEST_DATASOURCE_ID, List.of(request))
            );
            assertThat(exception.getMessage()).contains("Failed to sync metadata");
        }
    }

    @Test
    @DisplayName("Batch add tables - empty list returns empty result")
    void batchAddTables_withEmptyList_shouldReturnEmpty() {
        // when
        List<String> result = tableService.batchAddTables(TestFixtures.TEST_DATASOURCE_ID, Collections.emptyList());

        // then
        assertThat(result).isEmpty();
        verify(tableInfoDAO, never()).save(any());
    }

    @Test
    @DisplayName("Batch add tables - table not in datasource throws DS_TABLE_NOT_FOUND")
    void batchAddTables_tableNotInDatasource_throwsTableNotFound() throws SQLException {
        AddTableRequest request = new AddTableRequest();
        request.setName("ghost_table");
        request.setSchema("public");

        when(jdbcMetaService.getTables(TestFixtures.TEST_DATASOURCE_ID, "public"))
                .thenReturn(List.of(new Table("other_table", "")));

        assertThatThrownBy(() -> tableService.batchAddTables(TestFixtures.TEST_DATASOURCE_ID, List.of(request)))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode()).isEqualTo(ErrorCode.DS_TABLE_NOT_FOUND));
    }

    @Test
    @DisplayName("Batch add tables - validates each request against its own schema")
    void batchAddTables_shouldValidatePerRequestSchema() throws SQLException {
        // given
        AddTableRequest publicTable = new AddTableRequest();
        publicTable.setName("artist");
        publicTable.setSchema("public");

        AddTableRequest auditTable = new AddTableRequest();
        auditTable.setName("logs");
        auditTable.setSchema("audit");

        when(jdbcMetaService.getTables(TestFixtures.TEST_DATASOURCE_ID, "public"))
                .thenReturn(List.of(new Table("artist", "")));
        when(jdbcMetaService.getTables(TestFixtures.TEST_DATASOURCE_ID, "audit"))
                .thenReturn(List.of(new Table("logs", "")));
        when(jdbcMetaService.getColumns(TestFixtures.TEST_DATASOURCE_ID, "public", "artist"))
                .thenReturn(List.of());
        when(jdbcMetaService.getColumns(TestFixtures.TEST_DATASOURCE_ID, "audit", "logs"))
                .thenReturn(List.of());
        when(tableInfoDAO.save(any(TableInfoPO.class))).thenReturn(testTableInfoPO);

        User mockUser = mock(User.class);
        when(mockUser.getId()).thenReturn(TestFixtures.TEST_USER_ID);

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(mockUser);

            // when
            List<String> result = tableService.batchAddTables(
                    TestFixtures.TEST_DATASOURCE_ID, List.of(publicTable, auditTable));

            // then
            assertThat(result).hasSize(2);
            verify(jdbcMetaService).getTables(TestFixtures.TEST_DATASOURCE_ID, "public");
            verify(jdbcMetaService).getTables(TestFixtures.TEST_DATASOURCE_ID, "audit");
        }
    }

    @Test
    @DisplayName("Batch add tables - skips tables already added to the datasource")
    void batchAddTables_shouldSkipTablesAlreadyAdded() throws SQLException {
        // given
        AddTableRequest existing = addTableRequest("artist");
        AddTableRequest fresh = addTableRequest("album");
        TableInfoPO existingPO = TestFixtures.createTestTableInfoPO();
        existingPO.setName("artist");

        when(tableInfoDAO.findByDataSourceIdAndSchema(TestFixtures.TEST_DATASOURCE_ID, "public"))
                .thenReturn(List.of(existingPO));
        when(jdbcMetaService.getTables(TestFixtures.TEST_DATASOURCE_ID, "public"))
                .thenReturn(List.of(new Table("artist", ""), new Table("album", "")));
        when(jdbcMetaService.getColumns(TestFixtures.TEST_DATASOURCE_ID, "public", "album"))
                .thenReturn(List.of());
        when(tableInfoDAO.save(any(TableInfoPO.class))).thenReturn(testTableInfoPO);

        User mockUser = mock(User.class);
        when(mockUser.getId()).thenReturn(TestFixtures.TEST_USER_ID);

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(mockUser);

            // when
            List<String> result = tableService.batchAddTables(
                    TestFixtures.TEST_DATASOURCE_ID, List.of(existing, fresh));

            // then
            assertThat(result).hasSize(1);
        }
        verify(tableInfoDAO, times(1)).save(any(TableInfoPO.class));
        verify(jdbcMetaService).getColumns(TestFixtures.TEST_DATASOURCE_ID, "public", "album");
        verify(jdbcMetaService, never()).getColumns(TestFixtures.TEST_DATASOURCE_ID, "public", "artist");
    }

    @Test
    @DisplayName("Batch add tables - deduplicates names within one request")
    void batchAddTables_shouldDeduplicateWithinRequest() throws SQLException {
        // given
        AddTableRequest lower = addTableRequest("artist");
        AddTableRequest upper = addTableRequest("ARTIST");

        when(jdbcMetaService.getTables(TestFixtures.TEST_DATASOURCE_ID, "public"))
                .thenReturn(List.of(new Table("artist", "")));
        when(jdbcMetaService.getColumns(TestFixtures.TEST_DATASOURCE_ID, "public", "artist"))
                .thenReturn(List.of());
        when(tableInfoDAO.save(any(TableInfoPO.class))).thenReturn(testTableInfoPO);

        User mockUser = mock(User.class);
        when(mockUser.getId()).thenReturn(TestFixtures.TEST_USER_ID);

        try (MockedStatic<RequestContext> mocked = mockStatic(RequestContext.class)) {
            mocked.when(RequestContext::getUser).thenReturn(mockUser);

            // when
            List<String> result = tableService.batchAddTables(
                    TestFixtures.TEST_DATASOURCE_ID, List.of(lower, upper));

            // then
            assertThat(result).hasSize(1);
        }
        verify(tableInfoDAO, times(1)).save(any(TableInfoPO.class));
    }

    @Test
    @DisplayName("Batch add tables - returns empty when every table is already added")
    void batchAddTables_shouldReturnEmptyWhenAllTablesAlreadyAdded() throws SQLException {
        // given
        TableInfoPO existingPO = TestFixtures.createTestTableInfoPO();
        existingPO.setName("artist");
        when(tableInfoDAO.findByDataSourceIdAndSchema(TestFixtures.TEST_DATASOURCE_ID, "public"))
                .thenReturn(List.of(existingPO));

        // when
        List<String> result = tableService.batchAddTables(
                TestFixtures.TEST_DATASOURCE_ID, List.of(addTableRequest("artist")));

        // then
        assertThat(result).isEmpty();
        verify(jdbcMetaService, never()).getTables(TestFixtures.TEST_DATASOURCE_ID, "public");
        verify(tableInfoDAO, never()).save(any());
        verify(semanticIndexService, never()).saveBatch(anyList());
    }

    @Test
    @DisplayName("Delete table - table not found throws DS_TABLE_NOT_FOUND")
    void deleteTable_tableNotFound_throwsTableNotFound() {
        when(tableInfoDAO.findById("ghost-id")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> tableService.deleteTable(TestFixtures.TEST_DATASOURCE_ID, "ghost-id"))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode()).isEqualTo(ErrorCode.DS_TABLE_NOT_FOUND));
    }

    @Test
    @DisplayName("Delete table - rejects a table that belongs to another datasource")
    void deleteTable_shouldRejectTableFromAnotherDatasource() {
        // given
        when(tableInfoDAO.findById(TestFixtures.TEST_TABLE_ID)).thenReturn(Optional.of(testTableInfoPO));

        // when & then
        assertThatThrownBy(() -> tableService.deleteTable("other-datasource", TestFixtures.TEST_TABLE_ID))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode()).isEqualTo(ErrorCode.DS_TABLE_NOT_FOUND));

        verify(permissionService, never()).requireDataSource(anyString(), any());
        verify(columnInfoDAO, never()).deleteByTableIdIn(anyList());
        verify(tableInfoDAO, never()).deleteAllById(any());
        verify(semanticIndexService, never()).deleteByEntityTableIds(any());
    }

    @Test
    @DisplayName("Get table detail - requires view permission and returns table")
    void getTable_shouldReturnTableWhenDatasourceMatches() {
        // given
        when(tableInfoDAO.findById(TestFixtures.TEST_TABLE_ID)).thenReturn(Optional.of(testTableInfoPO));

        // when
        var result = tableService.getTable(TestFixtures.TEST_DATASOURCE_ID, TestFixtures.TEST_TABLE_ID);

        // then
        assertThat(result.getId()).isEqualTo(TestFixtures.TEST_TABLE_ID);
        assertThat(result.getDatasourceId()).isEqualTo(TestFixtures.TEST_DATASOURCE_ID);
        verify(permissionService).requireDataSource(TestFixtures.TEST_DATASOURCE_ID, Permission.VIEW);
    }

    @Test
    @DisplayName("Get table detail - rejects a table that belongs to another datasource")
    void getTable_shouldRejectTableFromAnotherDatasource() {
        // given
        when(tableInfoDAO.findById(TestFixtures.TEST_TABLE_ID)).thenReturn(Optional.of(testTableInfoPO));

        // when & then
        assertThatThrownBy(() -> tableService.getTable("other-datasource", TestFixtures.TEST_TABLE_ID))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode()).isEqualTo(ErrorCode.DS_TABLE_NOT_FOUND));
    }

    @Test
    @DisplayName("Delete table - success")
    void deleteTable_shouldDeleteTableAndColumnsAndESDocuments() {
        // given
        when(tableInfoDAO.findById(TestFixtures.TEST_TABLE_ID)).thenReturn(Optional.of(testTableInfoPO));

        // when
        tableService.deleteTable(TestFixtures.TEST_DATASOURCE_ID, TestFixtures.TEST_TABLE_ID);

        // then
        verify(columnInfoDAO).deleteByTableIdIn(List.of(TestFixtures.TEST_TABLE_ID));
        verify(tableInfoDAO).deleteAllById(List.of(TestFixtures.TEST_TABLE_ID));
        verify(semanticIndexService).deleteByEntityTableIds(List.of(TestFixtures.TEST_TABLE_ID));
    }

    @Test
    @DisplayName("Update table - rejects a table that belongs to another datasource")
    void updateTable_shouldRejectTableFromAnotherDatasource() {
        // given
        when(tableInfoDAO.findById(TestFixtures.TEST_TABLE_ID)).thenReturn(Optional.of(testTableInfoPO));
        TableInfo update = TestFixtures.createTestTableInfo();

        // when & then
        assertThatThrownBy(() -> tableService.updateTable(
                "other-datasource", TestFixtures.TEST_TABLE_ID, update))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode()).isEqualTo(ErrorCode.DS_TABLE_NOT_FOUND));

        verify(tableInfoDAO, never()).save(any());
        verify(semanticIndexService, never()).save(any());
    }

    @Test
    @DisplayName("Update table - success updates aliases/description and ES when datasource matches")
    void updateTable_shouldUpdateWhenDatasourceMatches() {
        // given
        when(tableInfoDAO.findById(TestFixtures.TEST_TABLE_ID)).thenReturn(Optional.of(testTableInfoPO));
        TableInfo update = new TableInfo();
        update.setAliases(List.of("orders"));
        update.setDescription("Order facts");
        update.setUpdatedBy("user-2");

        // when
        tableService.updateTable(TestFixtures.TEST_DATASOURCE_ID, TestFixtures.TEST_TABLE_ID, update);

        // then
        assertThat(testTableInfoPO.getAliases()).containsExactly("orders");
        assertThat(testTableInfoPO.getDescription()).isEqualTo("Order facts");
        assertThat(testTableInfoPO.getUpdatedBy()).isEqualTo("user-2");
        verify(tableInfoDAO).saveAndFlush(testTableInfoPO);
        verify(semanticIndexService).save(any());
        verify(events).publishEvent(new DatasourceRefreshedEvent(TestFixtures.TEST_DATASOURCE_ID));
    }

    @Test
    @DisplayName("Update table - keeps metadata cache, marks fact FAILED and surfaces a warning when index save fails")
    void updateTable_withRevisionRegistry_keepsMetadataCacheAndWarnsWhenIndexSaveFails() {
        String datasourceId = TestFixtures.TEST_DATASOURCE_ID;
        String tableId = TestFixtures.TEST_TABLE_ID;
        when(tableInfoDAO.findById(tableId)).thenReturn(Optional.of(testTableInfoPO));

        ToolResultCache cache = new ToolResultCache();
        List<Object> published = new ArrayList<>();
        java.util.function.Consumer<Object> dispatch = event -> {
            published.add(event);
            if (event instanceof DatasourceRefreshedEvent refreshed) {
                cache.onDatasourceRefreshed(refreshed);
            } else if (event instanceof MetadataIndexRefreshedEvent refreshed) {
                cache.onMetadataIndexRefreshed(refreshed);
            }
        };
        doAnswer(inv -> {
            dispatch.accept(inv.getArgument(0));
            return null;
        }).when(events).publishEvent(any(Object.class));
        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(dispatch::accept);
        tableService.setRevisionRegistry(registry);
        doThrow(new RuntimeException("ES unavailable")).when(semanticIndexService).save(any());

        var scope = new ToolResultCache.Scope("svc1", 1, "u1", "p1", Set.of(), Set.of(datasourceId));
        AtomicInteger metadataLoads = new AtomicInteger();
        AtomicInteger sqlLoads = new AtomicInteger();
        ToolTestData metadata = new TableListData(List.of(), List.of());
        ToolTestData sql = new SqlExecution("select 1", List.of(StatementResult.select(
            List.of("c"), List.of(List.of(1)), false)), null);
        Map<String, Object> metadataArgs = Map.of("keywords", List.of("status"));
        Map<String, Object> sqlArgs = Map.of("data_source_id", datasourceId, "sql", "select 1");
        cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs, ZoneOffset.UTC,
            () -> { metadataLoads.incrementAndGet(); return metadata; });
        cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", sqlArgs, ZoneOffset.UTC,
            () -> { sqlLoads.incrementAndGet(); return sql; });

        TableInfo update = new TableInfo();
        update.setAliases(List.of("orders"));
        update.setDescription("Order facts");
        update.setUpdatedBy("user-2");

        String warning;
        try (var warnings = IndexSyncWarningContext.begin()) {
            tableService.updateTable(datasourceId, tableId, update);
            warning = warnings.summary();
        }

        verify(tableInfoDAO).saveAndFlush(testTableInfoPO);
        assertThat(testTableInfoPO.getDescription()).isEqualTo("Order facts");
        assertThat(published).containsExactly(DatasourceRefreshedEvent.nonMetadataOnly(datasourceId));
        var fact = registry.factsFor(SemanticRevisionRegistry.ObjectType.TABLE, tableId).getLast();
        assertThat(fact.indexSyncStatus()).isEqualTo(SemanticRevisionRegistry.IndexSyncStatus.FAILED);
        assertThat(fact.indexSyncError()).contains("ES unavailable");
        assertThat(warning).isEqualTo(IndexSyncWarningContext.INDEX_SYNC_FAILED)
            .doesNotContain("ES unavailable")
            .doesNotContain(tableId)
            .doesNotContain("RuntimeException");

        cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs, ZoneOffset.UTC,
            () -> { metadataLoads.incrementAndGet(); return metadata; });
        cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", sqlArgs, ZoneOffset.UTC,
            () -> { sqlLoads.incrementAndGet(); return sql; });
        assertThat(metadataLoads.get()).isEqualTo(1);
        assertThat(sqlLoads.get()).isEqualTo(2);

        registry.markObjectRebuilt(SemanticRevisionRegistry.ObjectType.TABLE, tableId, datasourceId);

        assertThat(registry.factsFor(SemanticRevisionRegistry.ObjectType.TABLE, tableId).getLast().indexSyncStatus())
            .isEqualTo(SemanticRevisionRegistry.IndexSyncStatus.SYNCED);
        assertThat(published).containsExactly(
            DatasourceRefreshedEvent.nonMetadataOnly(datasourceId),
            MetadataIndexRefreshedEvent.forDatasource(datasourceId));
        cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs, ZoneOffset.UTC,
            () -> { metadataLoads.incrementAndGet(); return metadata; });
        cache.getOrExecute(scope, McpToolType.EXECUTE_SQL, "execute_sql", sqlArgs, ZoneOffset.UTC,
            () -> { sqlLoads.incrementAndGet(); return sql; });
        assertThat(metadataLoads.get()).isEqualTo(2);
        assertThat(sqlLoads.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("Update table - evicts metadata cache only after the index save succeeds")
    void updateTable_withRevisionRegistry_evictsMetadataOnlyAfterIndexSaveSucceeds() {
        String datasourceId = TestFixtures.TEST_DATASOURCE_ID;
        String tableId = TestFixtures.TEST_TABLE_ID;
        when(tableInfoDAO.findById(tableId)).thenReturn(Optional.of(testTableInfoPO));

        ToolResultCache cache = new ToolResultCache();
        List<Object> published = new ArrayList<>();
        java.util.function.Consumer<Object> dispatch = event -> {
            published.add(event);
            if (event instanceof DatasourceRefreshedEvent refreshed) {
                cache.onDatasourceRefreshed(refreshed);
            } else if (event instanceof MetadataIndexRefreshedEvent refreshed) {
                cache.onMetadataIndexRefreshed(refreshed);
            }
        };
        doAnswer(inv -> {
            dispatch.accept(inv.getArgument(0));
            return null;
        }).when(events).publishEvent(any(Object.class));
        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(dispatch::accept);
        tableService.setRevisionRegistry(registry);

        var scope = new ToolResultCache.Scope("svc1", 1, "u1", "p1", Set.of(), Set.of(datasourceId));
        AtomicInteger metadataLoads = new AtomicInteger();
        ToolTestData metadata = new TableListData(List.of(), List.of());
        Map<String, Object> metadataArgs = Map.of("keywords", List.of("status"));
        cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs, ZoneOffset.UTC,
            () -> { metadataLoads.incrementAndGet(); return metadata; });

        TableInfo update = new TableInfo();
        update.setDescription("Order facts");

        String warning;
        try (var warnings = IndexSyncWarningContext.begin()) {
            tableService.updateTable(datasourceId, tableId, update);
            warning = warnings.summary();
        }

        assertThat(warning).isNull();
        assertThat(published).containsExactly(
            DatasourceRefreshedEvent.nonMetadataOnly(datasourceId),
            MetadataIndexRefreshedEvent.forDatasource(datasourceId));
        assertThat(registry.factsFor(SemanticRevisionRegistry.ObjectType.TABLE, tableId).getLast().indexSyncStatus())
            .isEqualTo(SemanticRevisionRegistry.IndexSyncStatus.SYNCED);
        cache.getOrExecute(scope, McpToolType.LIST_TABLES, "list_tables", metadataArgs, ZoneOffset.UTC,
            () -> { metadataLoads.incrementAndGet(); return metadata; });
        assertThat(metadataLoads.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("Batch delete tables - success")
    void deleteTables_shouldDeleteTablesAndColumnsAndESDocuments() {
        // given
        List<String> tableIds = List.of(TestFixtures.TEST_TABLE_ID, "table_2");

        // when
        tableService.deleteTables(tableIds);

        // then
        verify(termRelationDAO).deleteByTableIdIn(tableIds);
        verify(subjectTableDAO).deleteByTableIdIn(tableIds);
        verify(columnInfoDAO).deleteByTableIdIn(tableIds);
        verify(tableInfoDAO).deleteAllById(tableIds);
        verify(tableInfoDAO).flush();
        verify(semanticIndexService).deleteByEntityTableIds(tableIds);
    }

    @Test
    @DisplayName("Batch delete tables - empty list does nothing")
    void deleteTables_withEmptyList_shouldNotCallDAO() {
        // when
        tableService.deleteTables(Collections.emptyList());

        // then
        verify(termRelationDAO, never()).deleteByTableIdIn(any());
        verify(columnInfoDAO, never()).deleteByTableIdIn(any());
        verify(tableInfoDAO, never()).deleteAllById(any());
        verify(semanticIndexService, never()).deleteByEntityTableIds(any());
    }

    private static AddTableRequest addTableRequest(String name) {
        AddTableRequest request = new AddTableRequest();
        request.setName(name);
        request.setSchema("public");
        return request;
    }
}
