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
import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import com.dati.semantic.domain.service.SemanticRevisionRegistry;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.IndexSyncStatus;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ObjectType;
import com.dati.semantic.search.SemanticSearchDocument;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
    @Mock
    private PlatformTransactionManager transactionManager;

    private ColumnValueService service;
    private ColumnInfoPO column;
    private TableInfoPO table;

    @BeforeEach
    void setUp() {
        ColumnValueConfig config = new ColumnValueConfig();
        config.setColumnValueSampleLimit(1000);
        config.setColumnValueLengthLimit(256);
        lenient().when(transactionManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        service = new ColumnValueService(columnInfoDAO, tableInfoDAO, columnValueDAO,
            jdbcMetaService, new ColumnValueIndex(columnInfoDAO, columnValueDAO, semanticIndexService),
            config, permissionService, rowPolicyService, transactionManager);

        column = new ColumnInfoPO();
        column.setId("col1");
        column.setTableId("table1");
        column.setName("line");
        lenient().when(columnInfoDAO.lockById("col1")).thenReturn(Optional.of(column));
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
        when(jdbcMetaService.sampleColumnValues("ds1", null, "mes_inspection", "line", 1000))
            .thenReturn(List.of("L1", "L2"));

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
        when(jdbcMetaService.sampleColumnValues("ds1", null, "mes_inspection", "line", 1000))
            .thenReturn(List.of("L1", "L2"));

        service.extractValues("ds1", "table1", "col1", false);

        verify(columnValueDAO, times(1)).save(argThat(po -> "L2".equals(po.getValue())));
    }

    @Test
    @DisplayName("overwrite extract clears persisted rows first")
    void overwriteClearsFirst() throws SQLException {
        stubPath();
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of());
        when(jdbcMetaService.sampleColumnValues("ds1", null, "mes_inspection", "line", 1000)).thenReturn(List.of());

        service.extractValues("ds1", "table1", "col1", true);

        verify(columnValueDAO).deleteByColumnId("col1");
    }

    @Test
    @DisplayName("extract samples externally before locking the column and skips values stored by then")
    void extractSamplesBeforeLockingAndUsesLatestStoredValues() throws SQLException {
        stubPath();
        AtomicBoolean locked = new AtomicBoolean();
        ColumnValuePO concurrent = value("v077", "col1", "table1", "077");
        when(columnInfoDAO.lockById("col1")).thenAnswer(inv -> {
            locked.set(true);
            return Optional.of(column);
        });
        when(columnValueDAO.findByColumnId("col1")).thenAnswer(inv ->
            locked.get() ? List.of(concurrent) : List.of());
        when(jdbcMetaService.sampleColumnValues("ds1", null, "mes_inspection", "line", 1000))
            .thenAnswer(inv -> {
                assertThat(locked).isFalse();
                return List.of("077");
            });

        service.extractValues("ds1", "table1", "col1", false);

        verify(columnValueDAO, never()).save(any());
        InOrder order = inOrder(jdbcMetaService, columnInfoDAO, columnValueDAO);
        order.verify(jdbcMetaService).sampleColumnValues("ds1", null, "mes_inspection", "line", 1000);
        order.verify(columnInfoDAO).lockById("col1");
        order.verify(columnValueDAO).findByColumnId("col1");
    }

    @Test
    @DisplayName("extract persists each distinct sampled value once in a batch")
    void extractDeduplicatesSampledValues() throws SQLException {
        stubPath();
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of());
        when(jdbcMetaService.sampleColumnValues("ds1", null, "mes_inspection", "line", 1000))
            .thenReturn(List.of("077", "077"));

        service.extractValues("ds1", "table1", "col1", false);

        verify(columnValueDAO, times(1)).save(argThat(po -> "077".equals(po.getValue())));
    }

    @Test
    @DisplayName("extract locks the parent column before clearing values for overwrite")
    void extractLocksParentColumnBeforeOverwriteClear() throws SQLException {
        stubPath();
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of());
        when(jdbcMetaService.sampleColumnValues("ds1", null, "mes_inspection", "line", 1000))
            .thenReturn(List.of("077"));

        service.extractValues("ds1", "table1", "col1", true);

        InOrder order = inOrder(jdbcMetaService, columnInfoDAO, columnValueDAO);
        order.verify(jdbcMetaService).sampleColumnValues("ds1", null, "mes_inspection", "line", 1000);
        order.verify(columnInfoDAO).lockById("col1");
        order.verify(columnValueDAO).deleteByColumnId("col1");
        order.verify(columnValueDAO).findByColumnId("col1");
        verify(columnValueDAO).save(argThat(po -> "077".equals(po.getValue())));
    }

    @Test
    @DisplayName("extract requires datasource edit before sampling")
    void extractRequiresDatasourceEditBeforeSampling() {
        stubPath();
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED))
            .when(permissionService).requireDataSource("ds1", Permission.EDIT);

        assertThatThrownBy(() -> service.extractValues("ds1", "table1", "col1", false))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));

        verifyNoInteractions(jdbcMetaService);
        verify(columnInfoDAO, never()).lockById("col1");
        verify(columnValueDAO, never()).findByColumnId("col1");
        verify(transactionManager, never()).getTransaction(any());
    }

    @Test
    @DisplayName("saveValues upserts rows and applies deletions")
    void saveValuesUpserts() {
        stubPath();
        ColumnValueService.ValueItem item = new ColumnValueService.ValueItem();
        item.setValue("L1");
        item.setSynonyms(List.of("line one"));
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
    @DisplayName("saveValues locks the parent column before rejecting a duplicate new value")
    void saveValuesRejectsDuplicateNewValue() {
        stubPath();
        ColumnValuePO existing = value("v1", "col1", "table1", "003");
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of(existing));
        ColumnValueService.ValueItem item = new ColumnValueService.ValueItem();
        item.setValue("003");

        assertThatThrownBy(() -> service.saveValues("ds1", "table1", "col1", List.of(item), null))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));

        InOrder order = inOrder(columnInfoDAO, columnValueDAO);
        order.verify(columnInfoDAO).lockById("col1");
        order.verify(columnInfoDAO).findById("col1");
        order.verify(columnValueDAO).findByColumnId("col1");
        verify(columnValueDAO, never()).save(any());
        verify(columnValueDAO, never()).deleteAllById(any());
    }

    @Test
    @DisplayName("saveValues rejects duplicate new values within one batch without persisting either row")
    void saveValuesRejectsDuplicateValuesInSameBatch() {
        stubPath();
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of());
        ColumnValueService.ValueItem first = new ColumnValueService.ValueItem();
        first.setValue("018");
        ColumnValueService.ValueItem second = new ColumnValueService.ValueItem();
        second.setValue("018");

        assertThatThrownBy(() -> service.saveValues("ds1", "table1", "col1", List.of(first, second), null))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));

        verify(columnInfoDAO).lockById("col1");
        verify(columnValueDAO, never()).save(any());
        verify(columnValueDAO, never()).deleteAllById(any());
    }

    @Test
    @DisplayName("saveValues allows editing synonyms on a legacy duplicate without adding the parent lock")
    void saveValuesUpdatesLegacyDuplicateWithoutParentLock() {
        stubPath();
        ColumnValuePO first = value("v1", "col1", "table1", "LEG");
        ColumnValuePO second = value("v2", "col1", "table1", "LEG");
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of(first, second));
        when(columnValueDAO.findById("v1")).thenReturn(Optional.of(first));
        ColumnValueService.ValueItem item = new ColumnValueService.ValueItem();
        item.setId("v1");
        item.setValue("LEG");
        item.setSynonyms(List.of("历史保留更新"));

        service.saveValues("ds1", "table1", "col1", List.of(item), null);

        InOrder order = inOrder(columnValueDAO, columnInfoDAO);
        order.verify(columnValueDAO).findByColumnId("col1");
        order.verify(columnValueDAO).save(argThat(po -> "LEG".equals(po.getValue())
            && po.getSynonyms().contains("历史保留更新")));
        order.verify(columnInfoDAO).lockById("col1");
    }

    @Test
    @DisplayName("saveValues allows deleting a value and re-adding the same value in one request")
    void saveValuesAllowsDeleteThenReadd() {
        stubPath();
        ColumnValuePO old = value("old", "col1", "table1", "017");
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of(old));
        when(columnValueDAO.findAllById(List.of("old"))).thenReturn(List.of(old));
        ColumnValueService.ValueItem item = new ColumnValueService.ValueItem();
        item.setValue("017");
        item.setSynonyms(List.of("删除后重加"));

        service.saveValues("ds1", "table1", "col1", List.of(item), List.of("old"));

        InOrder order = inOrder(columnInfoDAO, columnValueDAO);
        order.verify(columnInfoDAO).lockById("col1");
        order.verify(columnInfoDAO).findById("col1");
        order.verify(columnValueDAO).findByColumnId("col1");
        order.verify(columnValueDAO).deleteAllById(List.of("old"));
        order.verify(columnValueDAO).save(argThat(po -> "017".equals(po.getValue())
            && po.getSynonyms().contains("删除后重加")));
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
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of(po));

        int columns = service.reindexDataSource("ds1");

        assertThat(columns).isEqualTo(1);
        verify(semanticIndexService).saveBatch(argThat(docs -> docs.size() == 1
            && docs.getFirst().getId().equals("v1")));
    }

    @Test
    @DisplayName("reindexDataSource marks only refreshed column values as SYNCED and keeps failed and unrelated facts FAILED")
    void reindexDataSourceScopesRebuildStatusPerColumn() {
        ColumnInfoPO columnA = column("col-a", "table-a", "line", true);
        ColumnInfoPO columnB = column("col-b", "table-b", "status", true);
        ColumnValuePO valueA = value("v-a", "col-a", "table-a", "L1");
        ColumnValuePO valueB = value("v-b", "col-b", "table-b", "3");

        when(columnValueDAO.findByDataSourceId("ds1")).thenReturn(List.of(valueA, valueB));
        when(columnInfoDAO.findById("col-a")).thenReturn(Optional.of(columnA));
        when(columnInfoDAO.findById("col-b")).thenReturn(Optional.of(columnB));
        when(columnInfoDAO.lockById("col-a")).thenReturn(Optional.of(columnA));
        when(columnInfoDAO.lockById("col-b")).thenReturn(Optional.of(columnB));
        when(columnValueDAO.findByColumnId("col-a")).thenReturn(List.of(valueA));
        when(columnValueDAO.findByColumnId("col-b")).thenReturn(List.of(valueB));
        doAnswer(inv -> {
            List<SemanticSearchDocument> docs = inv.getArgument(0);
            if (docs.stream().anyMatch(doc -> "v-b".equals(doc.getId()))) {
                throw new RuntimeException("ES unavailable");
            }
            return null;
        }).when(semanticIndexService).saveBatch(anyList());

        List<MetadataIndexRefreshedEvent> evicted = new ArrayList<>();
        SemanticRevisionRegistry registry = attachRegistry(evicted);
        registry.record(ObjectType.COLUMN_VALUE, "col-a", "ds1", null, "old-a", "fp-a", IndexSyncStatus.PENDING);
        registry.record(ObjectType.COLUMN_VALUE, "col-b", "ds1", null, "old-b", "fp-b", IndexSyncStatus.FAILED);
        registry.record(ObjectType.TABLE, "table-a", "ds1", null, "old-t", "fp-t", IndexSyncStatus.FAILED);
        registry.record(ObjectType.COLUMN, "col-a", "ds1", null, "old-c", "fp-c", IndexSyncStatus.FAILED);

        int columns = service.reindexDataSource("ds1");

        assertThat(columns).isEqualTo(2);
        assertThat(registry.factsFor(ObjectType.COLUMN_VALUE, "col-a").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.SYNCED);
        assertThat(registry.factsFor(ObjectType.COLUMN_VALUE, "col-b").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.FAILED);
        assertThat(registry.factsFor(ObjectType.TABLE, "table-a").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.FAILED);
        assertThat(registry.factsFor(ObjectType.COLUMN, "col-a").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.FAILED);
        assertThat(evicted).containsExactly(MetadataIndexRefreshedEvent.forDatasource("ds1"));
    }

    @Test
    @DisplayName("reindexDataSource skips disabled columns and never promotes their COLUMN_VALUE fact")
    void reindexDataSourceSkipsDisabledColumn() {
        ColumnInfoPO disabled = column("col-off", "table-off", "remark", false);
        ColumnValuePO value = value("v-off", "col-off", "table-off", "ignored");
        when(columnValueDAO.findByDataSourceId("ds1")).thenReturn(List.of(value));
        when(columnInfoDAO.findById("col-off")).thenReturn(Optional.of(disabled));

        List<MetadataIndexRefreshedEvent> evicted = new ArrayList<>();
        SemanticRevisionRegistry registry = attachRegistry(evicted);
        registry.record(ObjectType.COLUMN_VALUE, "col-off", "ds1", null, "old", "fp", IndexSyncStatus.FAILED);

        int columns = service.reindexDataSource("ds1");

        assertThat(columns).isZero();
        assertThat(registry.factsFor(ObjectType.COLUMN_VALUE, "col-off").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.FAILED);
        verifyNoInteractions(semanticIndexService);
        assertThat(evicted).isEmpty();
    }

    @Test
    @DisplayName("extractValues does not publish cache eviction when the index refresh fails")
    void extractFailureDoesNotEvictCache() throws SQLException {
        stubPath();
        when(columnValueDAO.findByColumnId("col1")).thenReturn(List.of());
        when(jdbcMetaService.sampleColumnValues("ds1", null, "mes_inspection", "line", 1000))
            .thenReturn(List.of("L1"));
        List<MetadataIndexRefreshedEvent> evicted = new ArrayList<>();
        attachRegistry(evicted);
        doThrow(new RuntimeException("ES unavailable")).when(semanticIndexService).saveBatch(anyList());

        service.extractValues("ds1", "table1", "col1", false);

        assertThat(evicted).isEmpty();
    }

    private SemanticRevisionRegistry attachRegistry(List<MetadataIndexRefreshedEvent> evicted) {
        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(event -> {
            if (event instanceof MetadataIndexRefreshedEvent refreshed) {
                evicted.add(refreshed);
            }
        });
        service.setRevisionRegistry(registry);
        return registry;
    }

    private static ColumnInfoPO column(String id, String tableId, String name, boolean extractEnabled) {
        ColumnInfoPO po = new ColumnInfoPO();
        po.setId(id);
        po.setTableId(tableId);
        po.setName(name);
        po.setExtractValueEnabled(extractEnabled);
        return po;
    }

    private static ColumnValuePO value(String id, String columnId, String tableId, String rawValue) {
        ColumnValuePO po = new ColumnValuePO();
        po.setId(id);
        po.setColumnId(columnId);
        po.setTableId(tableId);
        po.setDataSourceId("ds1");
        po.setValue(rawValue);
        return po;
    }
}
