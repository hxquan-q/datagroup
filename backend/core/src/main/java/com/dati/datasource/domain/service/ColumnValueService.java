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
import com.dati.permission.domain.service.PermissionService;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.common.LikePattern;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import com.dati.semantic.domain.service.SemanticIndexUpdates;
import com.dati.semantic.domain.service.SemanticRevisionRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Manages curated column values. Rows are persisted in the relational database, which is the
 * source of truth; Elasticsearch receives a derived copy for semantic search and can be rebuilt
 * at any time via {@link #reindexDataSource(String)}.
 */
@Slf4j
@Service
public class ColumnValueService {

    private final ColumnInfoDAO columnInfoDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnValueDAO columnValueDAO;
    private final JdbcMetaService jdbcMetaService;
    private final ColumnValueIndex index;
    private final ColumnValueConfig columnValueConfig;
    private final PermissionService permissionService;
    private final RowPolicyService rowPolicyService;
    private final TransactionTemplate writeTransaction;
    private SemanticRevisionRegistry revisionRegistry;

    @Autowired(required = false)
    void setRevisionRegistry(SemanticRevisionRegistry revisionRegistry) {
        this.revisionRegistry = revisionRegistry;
    }

    public ColumnValueService(
            ColumnInfoDAO columnInfoDAO,
            TableInfoDAO tableInfoDAO,
            ColumnValueDAO columnValueDAO,
            JdbcMetaService jdbcMetaService,
            ColumnValueIndex index,
            ColumnValueConfig columnValueConfig,
            PermissionService permissionService,
            RowPolicyService rowPolicyService,
            PlatformTransactionManager transactionManager) {
        this.columnInfoDAO = columnInfoDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.columnValueDAO = columnValueDAO;
        this.jdbcMetaService = jdbcMetaService;
        this.index = index;
        this.columnValueConfig = columnValueConfig;
        this.permissionService = permissionService;
        this.rowPolicyService = rowPolicyService;
        this.writeTransaction = new TransactionTemplate(transactionManager);
    }

    public void extractValues(String datasourceId, String tableId, String columnId, boolean overwrite)
            throws SQLException {
        ColumnPath path = requireColumnInPath(datasourceId, tableId, columnId);
        ColumnInfoPO columnPO = path.column();
        TableInfoPO tablePO = path.table();
        permissionService.requireDataSource(tablePO.getDataSourceId(), Permission.EDIT);

        Integer sampleLimit = columnValueConfig.getColumnValueSampleLimit();
        Integer lengthLimit = columnValueConfig.getColumnValueLengthLimit();

        List<String> results = jdbcMetaService.sampleColumnValues(tablePO.getDataSourceId(), tablePO.getSchema(),
                tablePO.getName(), columnPO.getName(), sampleLimit);
        writeTransaction.executeWithoutResult(status -> {
            ColumnInfoPO lockedColumn = columnInfoDAO.lockById(columnId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, columnId));
            if (!Objects.equals(lockedColumn.getTableId(), tableId)) {
                throw new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, columnId);
            }
            if (overwrite) {
                columnValueDAO.deleteByColumnId(columnId);
            }
            Map<String, ColumnValuePO> existing = columnValueDAO.findByColumnId(columnId).stream()
                .collect(Collectors.toMap(ColumnValuePO::getValue, Function.identity(), (a, b) -> a));
            for (String strValue : results) {
                if (strValue.length() > lengthLimit) {
                    strValue = strValue.substring(0, lengthLimit);
                }
                if (existing.containsKey(strValue)) {
                    continue;
                }
                ColumnValuePO po = new ColumnValuePO();
                po.setDataSourceId(tablePO.getDataSourceId());
                po.setTableId(tableId);
                po.setColumnId(columnId);
                po.setValue(strValue);
                columnValueDAO.save(po);
                existing.put(strValue, po);
            }
            reindexColumn(lockedColumn);
        });
    }

    @Transactional
    public void saveValues(String datasourceId, String tableId, String columnId,
                           List<ValueItem> values, List<String> deletedIds) {
        if (hasNewValue(values)) {
            columnInfoDAO.lockById(columnId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, columnId));
        }
        ColumnPath path = requireColumnInPath(datasourceId, tableId, columnId);
        ColumnInfoPO columnPO = path.column();
        String actualDatasourceId = path.table().getDataSourceId();
        permissionService.requireDataSource(actualDatasourceId, Permission.EDIT);
        List<ColumnValuePO> existingValues = columnValueDAO.findByColumnId(columnId);
        String beforeRef = valuesFingerprint(existingValues);

        List<ColumnValuePO> ownedDeletes = List.of();
        if (deletedIds != null && !deletedIds.isEmpty()) {
            ownedDeletes = columnValueDAO.findAllById(deletedIds).stream()
                .filter(po -> Objects.equals(po.getColumnId(), columnId))
                .toList();
        }
        validateUniqueValues(existingValues, ownedDeletes, values);
        if (deletedIds != null && !deletedIds.isEmpty()) {
            columnValueDAO.deleteAllById(ownedDeletes.stream().map(ColumnValuePO::getId).toList());
        }

        if (values != null) {
            for (ValueItem item : values) {
                ColumnValuePO po;
                if (item.getId() == null || item.getId().isEmpty()) {
                    po = new ColumnValuePO();
                    po.setDataSourceId(actualDatasourceId);
                    po.setTableId(columnPO.getTableId());
                    po.setColumnId(columnId);
                } else {
                    po = columnValueDAO.findById(item.getId()).orElse(null);
                    if (po == null || !Objects.equals(po.getColumnId(), columnId)) {
                        continue;
                    }
                }
                po.setValue(item.getValue());
                po.setSynonyms(item.getSynonyms() == null ? new ArrayList<>() : new ArrayList<>(item.getSynonyms()));
                columnValueDAO.save(po);
            }
        }
        columnValueDAO.flush();
        String afterRef = valuesFingerprint(columnValueDAO.findByColumnId(columnId));
        if (revisionRegistry != null) {
            revisionRegistry.record(SemanticRevisionRegistry.ObjectType.COLUMN_VALUE, columnId,
                    actualDatasourceId, null, beforeRef, afterRef,
                    SemanticRevisionRegistry.IndexSyncStatus.PENDING);
        }
        reindexColumn(columnPO, actualDatasourceId, afterRef);
    }

    private static boolean hasNewValue(List<ValueItem> values) {
        if (values == null) {
            return false;
        }
        for (ValueItem item : values) {
            if (item != null && (item.getId() == null || item.getId().isEmpty())) {
                return true;
            }
        }
        return false;
    }

    private static void validateUniqueValues(List<ColumnValuePO> existingValues,
                                             List<ColumnValuePO> ownedDeletes,
                                             List<ValueItem> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        var deletedIds = ownedDeletes.stream()
                .map(ColumnValuePO::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<String, String> currentValuesById = new HashMap<>();
        Map<String, Integer> valueCounts = new HashMap<>();
        for (ColumnValuePO existing : existingValues) {
            if (existing == null || deletedIds.contains(existing.getId())) {
                continue;
            }
            currentValuesById.put(existing.getId(), existing.getValue());
            valueCounts.put(existing.getValue(), valueCounts.getOrDefault(existing.getValue(), 0) + 1);
        }
        for (ValueItem item : values) {
            if (item == null) {
                continue;
            }
            if (item.getId() == null || item.getId().isEmpty()) {
                reserveUniqueValue(valueCounts, item.getValue());
                continue;
            }
            if (!currentValuesById.containsKey(item.getId())) {
                continue;
            }
            String previous = currentValuesById.get(item.getId());
            String next = item.getValue();
            if (Objects.equals(previous, next)) {
                continue;
            }
            int previousCount = valueCounts.getOrDefault(previous, 0);
            if (previousCount <= 1) {
                valueCounts.remove(previous);
            } else {
                valueCounts.put(previous, previousCount - 1);
            }
            reserveUniqueValue(valueCounts, next);
            currentValuesById.put(item.getId(), next);
        }
    }

    private static void reserveUniqueValue(Map<String, Integer> valueCounts, String value) {
        if (valueCounts.getOrDefault(value, 0) > 0) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                "Column value already exists in this column: " + value);
        }
        valueCounts.put(value, 1);
    }

    public Page<ValueItem> getValues(String datasourceId, String tableId, String columnId,
                                     PageReq pageReq, String keyword) {
        ColumnPath path = requireColumnInPath(datasourceId, tableId, columnId);
        permissionService.requireTable(tableId);
        if (rowPolicyService.hasEnabledPolicy(datasourceId, path.table().getSchema(),
                path.table().getName()) && !canEdit(datasourceId)) {
            return Page.empty(pageReq.toPageRequest());
        }

        return columnValueDAO.searchByColumnId(columnId,
            keyword == null || keyword.isBlank() ? null : LikePattern.escape(keyword), pageReq.toPageRequest())
            .map(ColumnValueService::toValueItem);
    }

    /**
     * Rebuilds the Elasticsearch copy of every curated column value of the data source.
     * Use after the search index was recreated empty (for example an Elasticsearch upgrade).
     */
    @Transactional
    public int reindexDataSource(String datasourceId) {
        permissionService.requireDataSource(datasourceId, Permission.EDIT);
        List<ColumnValuePO> rows = columnValueDAO.findByDataSourceId(datasourceId);
        List<ColumnInfoPO> columns = rows.stream().map(ColumnValuePO::getColumnId).distinct()
            .map(id -> columnInfoDAO.findById(id).orElse(null))
            .filter(Objects::nonNull).toList();
        int reindexed = 0;
        for (ColumnInfoPO column : columns) {
            if (!column.isExtractValueEnabled()) {
                continue;
            }
            reindexColumnInScope(column, datasourceId);
            reindexed++;
        }
        return reindexed;
    }

    private void reindexColumnInScope(ColumnInfoPO columnPO, String datasourceId) {
        String columnId = columnPO.getId();
        SemanticIndexUpdates.afterCommit(() -> {
            try {
                index.refresh(columnId);
            } catch (RuntimeException e) {
                log.warn("Column value reindex failed for column {} in datasource {}: {}",
                        columnId, datasourceId, e.getMessage());
                if (revisionRegistry != null) {
                    revisionRegistry.markObjectSyncFailed(
                            SemanticRevisionRegistry.ObjectType.COLUMN_VALUE, columnId, e.getMessage());
                }
                return;
            }
            if (revisionRegistry != null) {
                revisionRegistry.markObjectRebuilt(
                        SemanticRevisionRegistry.ObjectType.COLUMN_VALUE, columnId, datasourceId);
            }
        });
    }

    private void reindexColumn(ColumnInfoPO columnPO) {
        String columnId = columnPO.getId();
        String dsId = tableInfoDAO.findById(columnPO.getTableId()).map(TableInfoPO::getDataSourceId).orElse(null);
        reindexColumn(columnPO, dsId, null);
    }

    private void reindexColumn(ColumnInfoPO columnPO, String datasourceId, String afterRef) {
        String columnId = columnPO.getId();
        SemanticIndexUpdates.afterCommit(() -> {
            if (revisionRegistry != null) {
                revisionRegistry.runIndexAndEvict(
                        afterRef == null ? null : SemanticRevisionRegistry.ObjectType.COLUMN_VALUE,
                        afterRef == null ? null : columnId,
                        afterRef,
                        datasourceId == null ? null : MetadataIndexRefreshedEvent.forDatasource(datasourceId),
                        () -> index.refresh(columnId));
            } else {
                index.refresh(columnId);
            }
        });
    }

    public static String valuesFingerprint(List<ColumnValuePO> values) {
        if (values == null || values.isEmpty()) {
            return HashUtils.sha256Hex("[]");
        }
        List<String> lines = values.stream()
                .map(v -> Objects.requireNonNullElse(v.getValue(), "") + "="
                        + (v.getSynonyms() == null ? "" : v.getSynonyms().stream().sorted().collect(Collectors.joining(","))))
                .sorted()
                .toList();
        return HashUtils.sha256Hex(JsonUtils.toJson(lines));
    }

    private static ValueItem toValueItem(ColumnValuePO po) {
        ValueItem item = new ValueItem();
        item.setId(po.getId());
        item.setValue(po.getValue());
        item.setSynonyms(po.getSynonyms() == null ? new ArrayList<>() : new ArrayList<>(po.getSynonyms()));
        return item;
    }

    private boolean canEdit(String datasourceId) {
        try {
            permissionService.requireDataSource(datasourceId, Permission.EDIT);
            return true;
        } catch (DatiException e) {
            if (e.getCode() == ErrorCode.PERMISSION_DENIED) {
                return false;
            }
            throw e;
        }
    }

    private ColumnPath requireColumnInPath(String datasourceId, String tableId, String columnId) {
        ColumnInfoPO column = columnInfoDAO.findById(columnId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, columnId));
        if (!Objects.equals(column.getTableId(), tableId)) {
            throw new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, columnId);
        }

        TableInfoPO table = tableInfoDAO.findById(tableId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, tableId));
        if (!Objects.equals(table.getDataSourceId(), datasourceId)) {
            throw new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, tableId);
        }
        return new ColumnPath(column, table);
    }

    private record ColumnPath(ColumnInfoPO column, TableInfoPO table) {
    }

    @Data
    public static class ValueItem {
        private String id;
        private String value;
        private List<String> synonyms = new ArrayList<>();
    }
}
