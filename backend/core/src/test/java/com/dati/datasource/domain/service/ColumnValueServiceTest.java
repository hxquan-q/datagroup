package com.dati.datasource.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.PageReq;
import com.dati.config.ColumnValueConfig;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ColumnValueService unit tests")
class ColumnValueServiceTest {

    @Mock
    private ColumnInfoDAO columnInfoDAO;
    @Mock
    private TableInfoDAO tableInfoDAO;
    @Mock
    private ColumnValueDAO columnValueDAO;
    @Mock
    private JdbcMetaService jdbcMetaService;
    @Mock
    private SemanticSearchEngine semanticIndexService;
    @Mock
    private com.dati.permission.domain.service.PermissionService permissionService;
    @Mock
    private RowPolicyService rowPolicyService;

    private ColumnValueService service;
    private ColumnInfoPO column;
    private TableInfoPO table;

    @BeforeEach
    void setUp() {
        ColumnValueConfig config = new ColumnValueConfig();
        config.setColumnValueSampleLimit(1000);
        config.setColumnValueLengthLimit(256);
        service = new ColumnValueService(columnInfoDAO, tableInfoDAO, columnValueDAO,
            jdbcMetaService, semanticIndexService, config, permissionService, rowPolicyService);

        column = new ColumnInfoPO();
        column.setId("col1");
        column.setTableId("table1");
        column.setName("line");
        table = new TableInfoPO();
        table.setId("table1");
        table.setDataSourceId("ds1");
        table.setName("mes_inspection");
    }

    private void stubPath() {
        when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(column));
        when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(table));
    }

    @Test
    @DisplayName("extract persists new values to the database and reindexes the column")
    void extractPersistsValues() throws SQLException {
        stubPath();
        List<ColumnValuePO> savedRows = new ArrayList<>();
        when(columnValueDAO.findByColumnId("col1")).thenAnswer(inv -> new ArrayList<>(savedRows));
        when(columnValueDAO.save(any())).thenAnswer(inv -> {
            ColumnValuePO po = inv.getArgument(0);
            savedRows.add(po);
            return po;
        });
        when(jdbcMetaService.executeSql(eq("ds1"), anyString()))
            .thenReturn(List.of(Map.of("line", "L1"), Map.of("line", "L2")));
        when(semanticIndexService.findByTableFieldAndType(any(), any(), any())).thenReturn(List.of());

        service.extractValues("ds1", "table1", "col1", false);

        assertThat(savedRows).hasSize(2);
        assertThat(savedRows).allMatch(po -> "col1".equals(po.getColumnId()) && "ds1".equals(po.getDataSourceId()));
        verify(semanticIndexService).saveBatch(argThat(docs -> docs.size() == 2));
    }

    @Test
    @DisplayName("extract skips values already persisted")
    void extractSkipsExisting() throws SQLException {
        stubPath();
        ColumnValuePO existing = new ColumnValuePO();
        existing.setValue("L1");
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of(existing));
        when(jdbcMetaService.executeSql(eq("ds1"), anyString()))
            .thenReturn(List.of(Map.of("line", "L1"), Map.of("line", "L2")));
        when(semanticIndexService.findByTableFieldAndType(any(), any(), any())).thenReturn(List.of());

        service.extractValues("ds1", "table1", "col1", false);

        verify(columnValueDAO, times(1)).save(argThat(po -> "L2".equals(po.getValue())));
    }

    @Test
    @DisplayName("overwrite extract clears persisted rows first")
    void overwriteClearsFirst() throws SQLException {
        stubPath();
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of());
        when(jdbcMetaService.executeSql(eq("ds1"), anyString())).thenReturn(List.of());
        when(semanticIndexService.findByTableFieldAndType(any(), any(), any())).thenReturn(List.of());

        service.extractValues("ds1", "table1", "col1", true);

        verify(columnValueDAO).deleteByColumnId("col1");
    }

    @Test
    @DisplayName("saveValues upserts rows and applies deletions")
    void saveValuesUpserts() {
        stubPath();
        ColumnValueService.ValueItem item = new ColumnValueService.ValueItem();
        item.setValue("L1");
        item.setSynonyms(List.of("line one"));
        when(semanticIndexService.findByTableFieldAndType(any(), any(), any())).thenReturn(List.of());
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of());
        ColumnValuePO owned = new ColumnValuePO();
        owned.setId("gone");
        owned.setColumnId("col1");
        when(columnValueDAO.findAllById(List.of("gone"))).thenReturn(List.of(owned));

        service.saveValues("ds1", "table1", "col1", List.of(item), List.of("gone"));

        verify(columnValueDAO).deleteAllById(List.of("gone"));
        verify(columnValueDAO).save(argThat(po -> "L1".equals(po.getValue()) && po.getSynonyms().contains("line one")));
    }

    @Test
    @DisplayName("getValues reads from the database")
    void getValuesReadsDb() {
        stubPath();
        ColumnValuePO po = new ColumnValuePO();
        po.setId("v1");
        po.setValue("L1");
        po.setSynonyms(new ArrayList<>(List.of("l-one")));
        PageReq req = new PageReq();
        when(columnValueDAO.searchByColumnId(eq("col1"), isNull(), any()))
            .thenReturn(new PageImpl<>(List.of(po)));

        Page<ColumnValueService.ValueItem> page = service.getValues("ds1", "table1", "col1", req, null);

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().getFirst().getValue()).isEqualTo("L1");
        assertThat(page.getContent().getFirst().getSynonyms()).containsExactly("l-one");
        verifyNoInteractions(semanticIndexService);
    }

    @Test
    @DisplayName("getValues returns an empty page for a row-protected table without EDIT permission")
    void getValuesHidesProtectedTableWithoutEdit() {
        stubPath();
        table.setSchema("public");
        when(rowPolicyService.hasEnabledPolicy("ds1", "public", "mes_inspection")).thenReturn(true);
        lenient().doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
            .when(permissionService).requireDataSource("ds1", Permission.EDIT);

        Page<ColumnValueService.ValueItem> page = service.getValues("ds1", "table1", "col1", new PageReq(), null);

        assertThat(page.getContent()).isEmpty();
        verify(columnValueDAO, never()).searchByColumnId(any(), any(), any());
    }

    @Test
    @DisplayName("getValues returns values of a row-protected table to users who can EDIT the data source")
    void getValuesShowsProtectedTableWithEdit() {
        stubPath();
        table.setSchema("public");
        when(rowPolicyService.hasEnabledPolicy("ds1", "public", "mes_inspection")).thenReturn(true);
        ColumnValuePO po = new ColumnValuePO();
        po.setId("v1");
        po.setValue("L1");
        when(columnValueDAO.searchByColumnId(eq("col1"), isNull(), any()))
            .thenReturn(new PageImpl<>(List.of(po)));

        Page<ColumnValueService.ValueItem> page = service.getValues("ds1", "table1", "col1", new PageReq(), null);

        assertThat(page.getContent()).extracting(ColumnValueService.ValueItem::getValue).containsExactly("L1");
    }

    @Test
    @DisplayName("reindexDataSource rebuilds the search index from persisted rows")
    void reindexRebuilds() {
        ColumnValuePO po = new ColumnValuePO();
        po.setId("v1");
        po.setColumnId("col1");
        po.setValue("L1");
        when(columnValueDAO.findByDataSourceId("ds1")).thenReturn(List.of(po));
        column.setExtractValueEnabled(true);
        when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(column));
        when(semanticIndexService.findByTableFieldAndType(any(), any(), any())).thenReturn(List.of());
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of(po));

        int columns = service.reindexDataSource("ds1");

        assertThat(columns).isEqualTo(1);
        verify(semanticIndexService).saveBatch(argThat(docs -> docs.size() == 1
            && docs.getFirst().getId().equals("v1")));
    }
}
