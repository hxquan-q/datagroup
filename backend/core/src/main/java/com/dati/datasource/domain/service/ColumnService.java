package com.dati.datasource.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BasePO;
import com.dati.base.pojo.PageReq;
import com.dati.common.StringUtils;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.mapper.ColumnMapper;
import com.dati.datasource.repository.mapper.TableMapper;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.Column;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import com.dati.semantic.domain.service.SemanticIndexUpdates;
import com.dati.semantic.domain.service.SemanticRevisionRegistry;
import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import org.springframework.beans.factory.annotation.Autowired;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.mapper.SemanticDocumentMapper;
import com.dati.semantic.search.SemanticSearchDocument;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ColumnService {

    private final ColumnInfoDAO columnInfoDAO;
    private final TableInfoDAO tableInfoDAO;
    private final JdbcMetaService jdbcMetaService;
    private final SemanticSearchEngine semanticIndexService;
    private final PermissionService permissionService;
    private final TermRelationDAO termRelationDAO;
    private final TableRelationDAO tableRelationDAO;
    private final TableStructureSyncService tableStructureSyncService;
    private final com.dati.datasource.repository.dao.ColumnValueDAO columnValueDAO;
    private SemanticRevisionRegistry revisionRegistry;

    @Autowired(required = false)
    void setRevisionRegistry(SemanticRevisionRegistry revisionRegistry) {
        this.revisionRegistry = revisionRegistry;
    }

    public ColumnService(ColumnInfoDAO columnInfoDAO, TableInfoDAO tableInfoDAO,
                         JdbcMetaService jdbcMetaService, SemanticSearchEngine semanticIndexService,
                         PermissionService permissionService, TermRelationDAO termRelationDAO, TableRelationDAO tableRelationDAO,
                         TableStructureSyncService tableStructureSyncService,
            com.dati.datasource.repository.dao.ColumnValueDAO columnValueDAO) {
        this.columnValueDAO = columnValueDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.jdbcMetaService = jdbcMetaService;
        this.semanticIndexService = semanticIndexService;
        this.permissionService = permissionService;
        this.termRelationDAO = termRelationDAO;
        this.tableRelationDAO = tableRelationDAO;
        this.tableStructureSyncService = tableStructureSyncService;
    }

    public Page<ColumnInfo> getColumns(PageReq pageReq, String datasourceId, String tableId, String keyword) {
        TableInfoPO tablePO = requireTableInPath(datasourceId, tableId);
        permissionService.requireDataSource(tablePO.getDataSourceId(), Permission.VIEW);

        Sort sortBy = Sort.by(Sort.Direction.ASC, BasePO.Fields.createdAt);
        if (StringUtils.isEmpty(keyword)) {
            return columnInfoDAO.findByTableId(tableId, pageReq.toPageRequest().withSort(sortBy)).map(ColumnMapper::toColumnInfo);
        }
        return columnInfoDAO.findByTableIdAndKeyword(tableId, keyword, pageReq.toPageRequest().withSort(sortBy)).map(ColumnMapper::toColumnInfo);
    }

    @Transactional
    public void updateColumn(String datasourceId, String tableId, String id, ColumnInfo columnInfo) {
        ColumnInfoPO columnInfoPO = columnInfoDAO.findById(id)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, id));
        if (!Objects.equals(columnInfoPO.getTableId(), tableId)) {
            throw new DatiException(ErrorCode.DS_COLUMN_NOT_FOUND, id);
        }
        TableInfoPO tablePO = requireTableInPath(datasourceId, tableId);
        permissionService.requireDataSource(tablePO.getDataSourceId(), Permission.EDIT);

        boolean wasEnabled = columnInfoPO.isExtractValueEnabled();
        String beforeRef = columnFingerprint(columnInfoPO);

        if (columnInfo.getColumnType() != null) {
            columnInfoPO.setColumnType(columnInfo.getColumnType());
        }
        if (columnInfo.getAliases() != null) {
            columnInfoPO.setAliases(columnInfo.getAliases());
        }
        if (columnInfo.getDescription() != null) {
            columnInfoPO.setDescription(columnInfo.getDescription());
        }
        if (columnInfo.getExtractValueEnabled() != null) {
            columnInfoPO.setExtractValueEnabled(columnInfo.getExtractValueEnabled());
        }
        if (columnInfo.getUpdatedBy() != null) {
            columnInfoPO.setUpdatedBy(columnInfo.getUpdatedBy());
        }
        boolean nowEnabled = columnInfoPO.isExtractValueEnabled();
        // Flush before updating the derived field document.
        columnInfoDAO.saveAndFlush(columnInfoPO);
        String afterRef = columnFingerprint(columnInfoPO);
        if (revisionRegistry != null) {
            revisionRegistry.record(SemanticRevisionRegistry.ObjectType.COLUMN, columnInfoPO.getId(),
                    tablePO.getDataSourceId(), null, beforeRef, afterRef,
                    SemanticRevisionRegistry.IndexSyncStatus.PENDING);
        }

        // 从开启变为禁用，清理该列的值数据
        if (wasEnabled && !nowEnabled) {
            columnValueDAO.deleteByColumnId(columnInfoPO.getId());
            semanticIndexService.deleteByTableFieldAndType(
                    columnInfoPO.getTableId(),
                    columnInfoPO.getName(),
                    SemanticEntityType.FIELD_VALUE
            );
        }

        var doc = SemanticDocumentMapper.fromField(tablePO, columnInfoPO);
        String dsId = tablePO.getDataSourceId();
        String colId = columnInfoPO.getId();
        Runnable indexAction = () -> semanticIndexService.save(doc);
        if (revisionRegistry != null) {
            SemanticIndexUpdates.afterCommit(() -> revisionRegistry.runIndexAndEvict(
                    SemanticRevisionRegistry.ObjectType.COLUMN, colId, afterRef,
                    MetadataIndexRefreshedEvent.forDatasource(dsId), indexAction));
        } else {
            indexAction.run();
        }
    }

    public static String columnFingerprint(ColumnInfoPO po) {
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("description", Objects.requireNonNullElse(po.getDescription(), ""));
        payload.put("aliases", po.getAliases() == null ? List.of() : po.getAliases());
        payload.put("extract", po.isExtractValueEnabled());
        return HashUtils.sha256Hex(JsonUtils.toJson(payload));
    }

    @Transactional
    public void syncColumns(String datasourceId, String tableId, boolean overwriteExisting) throws SQLException {
        TableInfoPO tablePO = requireTableInPath(datasourceId, tableId);
        permissionService.requireDataSource(tablePO.getDataSourceId(), Permission.EDIT);
        doSyncColumns(datasourceId, tableId, tablePO, overwriteExisting);
    }

    /** Synchronizes columns for a metadata refresh and returns any foreign key read error for audit. */
    @Transactional
    public Optional<String> syncColumnsSystem(String datasourceId, String tableId, boolean overwriteExisting) throws SQLException {
        TableInfoPO tablePO = requireTableInPath(datasourceId, tableId);
        return doSyncColumns(datasourceId, tableId, tablePO, overwriteExisting);
    }

    private Optional<String> doSyncColumns(String datasourceId, String tableId, TableInfoPO tablePO, boolean overwriteExisting) throws SQLException {
        TableInfo tableInfo = TableMapper.toTableInfo(tablePO);

        Map<String, ColumnInfoPO> existingColumns = columnInfoDAO.findByTableId(tableId)
                .stream()
                .collect(Collectors.toMap(ColumnInfoPO::getName, Function.identity(), (existing, replacement) -> existing));
        
        List<Column> dbColumns = jdbcMetaService.getColumns(datasourceId, tableInfo.getSchema(), tableInfo.getName());

        // A readable table always has columns; empty means the table was dropped or is unreachable
        if (dbColumns.isEmpty()) {
            throw new SQLException("Table " + tableInfo.getSchema() + "." + tableInfo.getName()
                + " is missing or unreadable in the source database");
        }

        Set<String> newColumnNames = dbColumns.stream().map(Column::name).collect(Collectors.toSet());
        List<ColumnInfoPO> removedColumns = existingColumns.values().stream()
                .filter(po -> !newColumnNames.contains(po.getName()))
                .toList();

        // 只删除消失的列，保留既有列的 ID 与审计信息（列身份稳定，外部引用不失效）
        if (!removedColumns.isEmpty()) {
            java.util.List<String> removedColumnNames = removedColumns.stream().map(ColumnInfoPO::getName).toList();
            termRelationDAO.deleteByTableIdAndFieldNameIn(tableId, removedColumnNames);
            columnInfoDAO.deleteAll(removedColumns);
        }
        
        User user = RequestContext.getUser();
        String userId = user != null ? user.getId() : null;
        
        List<ColumnInfoPO> columnInfoPOList = dbColumns.stream().map(column -> {
            // 仍存在的列复用既有 PO（保留 id/createdBy/createdAt/aliases/extractValueEnabled），新列才新建
            ColumnInfoPO existing = existingColumns.get(column.name());
            ColumnInfoPO columnInfoPO = existing != null ? existing : new ColumnInfoPO();
            if (existing == null) {
                columnInfoPO.setTableId(tableId);
                columnInfoPO.setCreatedBy(userId);
            }
            columnInfoPO.setName(column.name());
            columnInfoPO.setColumnType(column.type());
            columnInfoPO.setPrimaryKey(column.primaryKey());
            columnInfoPO.setUniqueKey(column.uniqueKey());
            
            if (existing != null) {
                String dbComment = column.comment();
                if (overwriteExisting && StringUtils.isNotEmpty(dbComment)) {
                    columnInfoPO.setDescription(dbComment);
                } else {
                    columnInfoPO.setDescription(existing.getDescription());
                }
            } else {
                String dbComment = column.comment();
                if (StringUtils.isNotEmpty(dbComment)) {
                    columnInfoPO.setDescription(dbComment);
                }
            }
            
            columnInfoPO.setUpdatedBy(userId);
            return columnInfoPO;
        }).toList();
        
        List<ColumnInfoPO> savedList = columnInfoDAO.saveAll(columnInfoPOList);
        // Flush column changes before rebuilding the derived field documents.
        columnInfoDAO.flush();
        
        // FIELD 结构索引整表重建；重建前保留既有文档的 createdTime（删除后无法再从索引读回）
        Map<String, LocalDateTime> existingCreatedTimes = semanticIndexService
                .findByTableIdAndType(tableId, SemanticEntityType.FIELD, 10_000)
                .stream()
                .filter(doc -> doc.getCreatedTime() != null
                        && doc.getEntity() != null
                        && doc.getEntity().getField() != null)
                .collect(Collectors.toMap(
                        doc -> doc.getEntity().getField(),
                        SemanticSearchDocument::getCreatedTime,
                        (first, second) -> first));
        semanticIndexService.deleteByTableIdAndType(tableId, SemanticEntityType.FIELD);
        for (ColumnInfoPO removed : removedColumns) {
            semanticIndexService.deleteByTableFieldAndType(tableId, removed.getName(), SemanticEntityType.FIELD_VALUE);
        }
        
        List<SemanticSearchDocument> docs = savedList.stream().map(po -> {
            SemanticSearchDocument doc = SemanticDocumentMapper.fromField(tablePO, po);
            doc.setCreatedTime(existingCreatedTimes.get(po.getName()));
            return doc;
        }).toList();
        semanticIndexService.saveBatch(docs);
        return tableStructureSyncService.syncForeignKeys(datasourceId, tableId, tableInfo.getSchema(), tableInfo.getName());
    }

    /**
     * Loads the table and verifies it belongs to the data source in the request path. A
     * mismatch is reported as "table not found" so a path from another data source never
     * operates on it.
     */
    private TableInfoPO requireTableInPath(String datasourceId, String tableId) {
        TableInfoPO table = tableInfoDAO.findById(tableId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, tableId));
        if (!Objects.equals(table.getDataSourceId(), datasourceId)) {
            throw new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, tableId);
        }
        return table;
    }

}
