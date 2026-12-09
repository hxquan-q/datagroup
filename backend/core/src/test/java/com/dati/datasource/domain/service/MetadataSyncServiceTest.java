package com.dati.datasource.domain.service;

import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.MetadataSyncLogDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.MetadataSyncLogPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.Column;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.dao.TermRelationDAO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("MetadataSyncService unit tests")
class MetadataSyncServiceTest {

    @Mock
    private DataSourceDAO dataSourceDAO;
    @Mock
    private TableInfoDAO tableInfoDAO;
    @Mock
    private ColumnInfoDAO columnInfoDAO;
    @Mock
    private ColumnService columnService;
    @Mock
    private MetadataSyncLogDAO metadataSyncLogDAO;
    @Mock
    private PermissionService permissionService;
    @Mock
    private org.springframework.context.ApplicationEventPublisher events;

    @InjectMocks
    private MetadataSyncService metadataSyncService;

    private DataSourcePO dataSource;
    private TableInfoPO table;

    @BeforeEach
    void setUp() {
        dataSource = new DataSourcePO();
        dataSource.setId("ds-1");
        dataSource.setName("mes");
        table = new TableInfoPO();
        table.setId("t-1");
        table.setDataSourceId("ds-1");
        table.setName("production_order");
    }

    private ColumnInfoPO column(String name, String type) {
        ColumnInfoPO po = new ColumnInfoPO();
        po.setName(name);
        po.setColumnType(type);
        return po;
    }

    @Test
    @DisplayName("sync detects added, removed and type-changed columns")
    void detectsColumnDrift() throws SQLException {
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(table));
        when(columnInfoDAO.findByTableId("t-1"))
            .thenReturn(List.of(column("id", "INT"), column("qty", "INT"), column("legacy", "VARCHAR")))
            .thenReturn(List.of(column("id", "INT"), column("qty", "BIGINT"), column("new_col", "VARCHAR")));

        MetadataSyncLogPO log = metadataSyncService.syncDataSource(dataSource);

        verify(columnService).syncColumnsSystem("ds-1", "t-1", false);
        assertThat(log.getStatus()).isEqualTo("CHANGED");
        assertThat(log.getChangeCount()).isEqualTo(3);
        assertThat(log.getChangesJson()).contains("COLUMN_ADDED", "new_col");
        assertThat(log.getChangesJson()).contains("COLUMN_REMOVED", "legacy");
        assertThat(log.getChangesJson()).contains("COLUMN_TYPE_CHANGED", "qty");
        verify(metadataSyncLogDAO).save(any(MetadataSyncLogPO.class));
        verify(events).publishEvent(new DatasourceRefreshedEvent("ds-1"));
    }

    @Test
    void syncCompletesWithUnknownColumnTypesInEitherSnapshot() throws SQLException {
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(table));
        when(columnInfoDAO.findByTableId("t-1"))
            .thenReturn(List.of(column("recovered", null), column("lost", "INT"), column("same", null), column("removed", null)))
            .thenReturn(List.of(column("recovered", "BIGINT"), column("lost", null), column("same", null), column("added", null)));

        var log = metadataSyncService.syncDataSource(dataSource);

        verify(columnService).syncColumnsSystem("ds-1", "t-1", false);
        assertThat(log.getStatus()).isEqualTo("CHANGED");
        assertThat(log.getChangeCount()).isEqualTo(4);
        assertThat(log.getChangesJson()).contains("recovered ? -> BIGINT", "lost INT -> ?", "added ?", "removed ?")
            .doesNotContain("same");
    }

    @Test
    @DisplayName("unchanged schema produces UNCHANGED log with zero changes")
    void unchangedSchema() throws SQLException {
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(table));
        List<ColumnInfoPO> same = List.of(column("id", "INT"));
        when(columnInfoDAO.findByTableId("t-1")).thenReturn(same).thenReturn(same);

        MetadataSyncLogPO log = metadataSyncService.syncDataSource(dataSource);

        assertThat(log.getStatus()).isEqualTo("UNCHANGED");
        assertThat(log.getChangeCount()).isEqualTo(0);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("foreign key read failure preserves the snapshot and records a partial sync")
    void foreignKeyReadFailure(boolean columnChanged) throws SQLException {
        JdbcMetaService jdbcMetaService = mock(JdbcMetaService.class);
        TableForeignKeyDAO foreignKeyDAO = mock(TableForeignKeyDAO.class);
        TableStructureSyncService structureSync = new TableStructureSyncService(jdbcMetaService, foreignKeyDAO);
        ColumnService columns = new ColumnService(columnInfoDAO, tableInfoDAO, jdbcMetaService,
            mock(SemanticSearchEngine.class), permissionService, mock(TermRelationDAO.class),
            mock(TableRelationDAO.class), structureSync, mock(ColumnValueDAO.class));
        MetadataSyncService metadataSync = new MetadataSyncService(dataSourceDAO, tableInfoDAO, columnInfoDAO,
            columns, metadataSyncLogDAO, permissionService, events);

        table.setSchema("public");
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(table));
        when(tableInfoDAO.findById("t-1")).thenReturn(Optional.of(table));
        ColumnInfoPO existing = column("id", "INT");
        when(columnInfoDAO.findByTableId("t-1")).thenReturn(List.of(existing));
        when(columnInfoDAO.saveAll(anyList())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jdbcMetaService.getColumns("ds-1", "public", "production_order"))
            .thenReturn(List.of(new Column("id", columnChanged ? "BIGINT" : "INT", null)));
        when(jdbcMetaService.getImportedKeys("ds-1", "public", "production_order"))
            .thenThrow(new SQLException("foreign key metadata unavailable"));

        MetadataSyncLogPO log = metadataSync.syncDataSource(dataSource);

        assertThat(log.getStatus()).isEqualTo("PARTIAL");
        assertThat(log.getChangeCount()).isEqualTo(columnChanged ? 1 : 0);
        assertThat(log.getChangesJson()).contains("TABLE_SYNC_FAILED", "production_order", "foreign key metadata unavailable");
        assertThat(log.getErrorMessage()).contains("production_order", "foreign key metadata unavailable");
        verify(columnInfoDAO).saveAll(List.of(existing));
        verifyNoInteractions(foreignKeyDAO);
        verify(metadataSyncLogDAO).save(log);
    }

    @Test
    @DisplayName("failing table does not stop other tables and is recorded")
    void tableFailureIsIsolated() throws SQLException {
        TableInfoPO table2 = new TableInfoPO();
        table2.setId("t-2");
        table2.setDataSourceId("ds-1");
        table2.setName("work_center");
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(table, table2));
        doThrow(new SQLException("table not found")).when(columnService).syncColumnsSystem("ds-1", "t-1", false);
        List<ColumnInfoPO> same = List.of(column("id", "INT"));
        when(columnInfoDAO.findByTableId("t-1")).thenReturn(same);
        when(columnInfoDAO.findByTableId("t-2")).thenReturn(same).thenReturn(same);

        MetadataSyncLogPO log = metadataSyncService.syncDataSource(dataSource);

        verify(columnService).syncColumnsSystem("ds-1", "t-2", false);
        assertThat(log.getStatus()).isEqualTo("PARTIAL");
        assertThat(log.getChangesJson()).contains("TABLE_SYNC_FAILED", "production_order");
    }

    @Test
    @DisplayName("all tables failing marks the run FAILED")
    void allTablesFailing() throws SQLException {
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(table));
        when(columnInfoDAO.findByTableId("t-1")).thenReturn(List.of(column("id", "INT")));
        doThrow(new SQLException("connection refused")).when(columnService).syncColumnsSystem(anyString(), anyString(), anyBoolean());

        MetadataSyncLogPO log = metadataSyncService.syncDataSource(dataSource);

        assertThat(log.getStatus()).isEqualTo("FAILED");
        assertThat(log.getErrorMessage()).contains("connection refused");
    }

    @Test
    @DisplayName("scheduled sync iterates non-deleted datasources and isolates failures")
    void scheduledSyncIsolatesDataSources() {
        DataSourcePO deleted = new DataSourcePO();
        deleted.setId("ds-deleted");
        deleted.setDeleted(true);
        DataSourcePO broken = new DataSourcePO();
        broken.setId("ds-broken");
        when(dataSourceDAO.findAll()).thenReturn(List.of(dataSource, deleted, broken));
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of());
        when(tableInfoDAO.findByDataSourceId("ds-broken")).thenThrow(new RuntimeException("db down"));

        metadataSyncService.scheduledSync();

        verify(tableInfoDAO).findByDataSourceId("ds-1");
        verify(tableInfoDAO).findByDataSourceId("ds-broken");
        verify(tableInfoDAO, never()).findByDataSourceId("ds-deleted");
        verify(metadataSyncLogDAO, times(2)).save(any(MetadataSyncLogPO.class));
    }
}
