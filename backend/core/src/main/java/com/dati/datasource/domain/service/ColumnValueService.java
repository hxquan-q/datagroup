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
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.semantic.repository.mapper.SemanticDocumentMapper;
import com.dati.semantic.search.SemanticSearchDocument;
import lombok.Data;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.ArrayList;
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
@Service
public class ColumnValueService {

    private final ColumnInfoDAO columnInfoDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnValueDAO columnValueDAO;
    private final JdbcMetaService jdbcMetaService;
    private final SemanticSearchEngine semanticIndexService;
    private final ColumnValueConfig columnValueConfig;
    private final PermissionService permissionService;
    private final RowPolicyService rowPolicyService;

    public ColumnValueService(
            ColumnInfoDAO columnInfoDAO,
            TableInfoDAO tableInfoDAO,
            ColumnValueDAO columnValueDAO,
            JdbcMetaService jdbcMetaService,
            SemanticSearchEngine semanticIndexService,
            ColumnValueConfig columnValueConfig,
            PermissionService permissionService,
            RowPolicyService rowPolicyService) {
        this.columnInfoDAO = columnInfoDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.columnValueDAO = columnValueDAO;
        this.jdbcMetaService = jdbcMetaService;
        this.semanticIndexService = semanticIndexService;
        this.columnValueConfig = columnValueConfig;
        this.permissionService = permissionService;
        this.rowPolicyService = rowPolicyService;
    }

    @Transactional(rollbackFor = SQLException.class)
    public void extractValues(String datasourceId, String tableId, String columnId, boolean overwrite)
            throws SQLException {
        ColumnPath path = requireColumnInPath(datasourceId, tableId, columnId);
        ColumnInfoPO columnPO = path.column();
        TableInfoPO tablePO = path.table();
        permissionService.requireDataSource(tablePO.getDataSourceId(), Permission.EDIT);

        if (overwrite) {
            columnValueDAO.deleteByColumnId(columnId);
        }
        Map<String, ColumnValuePO> existing = columnValueDAO.findByColumnId(columnId).stream()
            .collect(Collectors.toMap(ColumnValuePO::getValue, Function.identity(), (a, b) -> a));

        Integer sampleLimit = columnValueConfig.getColumnValueSampleLimit();
        Integer lengthLimit = columnValueConfig.getColumnValueLengthLimit();

        String sql = String.format("SELECT DISTINCT %s FROM %s LIMIT %d",
                columnPO.getName(), tablePO.getName(), sampleLimit);

        List<Map<String, Object>> results = jdbcMetaService.executeSql(tablePO.getDataSourceId(), sql);

        for (Map<String, Object> row : results) {
            Object value = row.get(columnPO.getName());
            if (value == null) {
                continue;
            }
            String strValue = value.toString();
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
        reindexColumn(columnPO);
    }

    @Transactional
    public void saveValues(String datasourceId, String tableId, String columnId,
                           List<ValueItem> values, List<String> deletedIds) {
        ColumnPath path = requireColumnInPath(datasourceId, tableId, columnId);
        ColumnInfoPO columnPO = path.column();
        String actualDatasourceId = path.table().getDataSourceId();
        permissionService.requireDataSource(actualDatasourceId, Permission.EDIT);

        if (deletedIds != null && !deletedIds.isEmpty()) {
            List<String> ownedIds = columnValueDAO.findAllById(deletedIds).stream()
                .filter(po -> Objects.equals(po.getColumnId(), columnId))
                .map(ColumnValuePO::getId)
                .toList();
            columnValueDAO.deleteAllById(ownedIds);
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
        reindexColumn(columnPO);
    }

    public Page<ValueItem> getValues(String datasourceId, String tableId, String columnId,
                                     PageReq pageReq, String keyword) {
        ColumnPath path = requireColumnInPath(datasourceId, tableId, columnId);
        permissionService.requireDataSource(path.table().getDataSourceId(), Permission.VIEW);
        if (rowPolicyService.hasEnabledPolicy(datasourceId, path.table().getSchema(),
                path.table().getName()) && !canEdit(datasourceId)) {
            return Page.empty(pageReq.toPageRequest());
        }

        return columnValueDAO.searchByColumnId(columnId,
            keyword == null || keyword.isBlank() ? null : keyword, pageReq.toPageRequest())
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
            reindexColumn(column);
            reindexed++;
        }
        return reindexed;
    }

    private void reindexColumn(ColumnInfoPO columnPO) {
        semanticIndexService.deleteByIds(semanticIndexService.findByTableFieldAndType(
            columnPO.getTableId(), columnPO.getName(), SemanticEntityType.FIELD_VALUE)
            .stream().map(SemanticSearchDocument::getId).toList());
        List<SemanticSearchDocument> docs = columnValueDAO.findByColumnId(columnPO.getId()).stream()
            .map(value -> SemanticDocumentMapper.fromFieldValue(columnPO, value)).toList();
        semanticIndexService.saveBatch(docs);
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
