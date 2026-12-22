package com.dati.datasource.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.BasePO;
import com.dati.base.pojo.PageReq;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.common.StringUtils;
import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import com.dati.semantic.domain.service.SemanticIndexUpdates;
import com.dati.semantic.domain.service.SemanticRevisionRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import com.dati.datasource.domain.model.ColumnInfo;
import com.dati.datasource.domain.model.TableInfo;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.mapper.ColumnMapper;
import com.dati.datasource.repository.mapper.TableMapper;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.datasource.server.pojo.AddTableRequest;
import com.dati.db.Column;
import com.dati.db.Table;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.semantic.repository.dao.TermRelationDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.mapper.SemanticDocumentMapper;
import com.dati.semantic.search.SemanticSearchDocument;
import org.springframework.data.domain.Page;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class TableService {

    private final TableInfoDAO tableInfoDAO;
    private final ColumnInfoDAO columnInfoDAO;
    private final JdbcMetaService jdbcMetaService;
    private final SemanticSearchEngine semanticIndexService;
    private final PermissionService permissionService;
    private final TermRelationDAO termRelationDAO;
    private final TableRelationDAO tableRelationDAO;
    private final SubjectTableDAO subjectTableDAO;
    private final TableForeignKeyDAO tableForeignKeyDAO;
    private final TableStructureSyncService tableStructureSyncService;
    private final ApplicationEventPublisher events;
    private SemanticRevisionRegistry revisionRegistry;

    @Autowired(required = false)
    void setRevisionRegistry(SemanticRevisionRegistry revisionRegistry) {
        this.revisionRegistry = revisionRegistry;
    }

    public TableService(TableInfoDAO tableInfoDAO, ColumnInfoDAO columnInfoDAO,
                        JdbcMetaService jdbcMetaService, SemanticSearchEngine semanticIndexService,
                        PermissionService permissionService, TermRelationDAO termRelationDAO, TableRelationDAO tableRelationDAO, TableForeignKeyDAO tableForeignKeyDAO,
                        TableStructureSyncService tableStructureSyncService, ApplicationEventPublisher events,
                        SubjectTableDAO subjectTableDAO) {
        this.tableInfoDAO = tableInfoDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.jdbcMetaService = jdbcMetaService;
        this.semanticIndexService = semanticIndexService;
        this.permissionService = permissionService;
        this.termRelationDAO = termRelationDAO;
        this.tableRelationDAO = tableRelationDAO;
        this.subjectTableDAO = subjectTableDAO;
        this.tableForeignKeyDAO = tableForeignKeyDAO;
        this.tableStructureSyncService = tableStructureSyncService;
        this.events = events;
    }

    public Page<TableInfo> getTables(PageReq pageReq, String datasourceId, String keyword) {
        permissionService.requireDataSource(datasourceId, Permission.VIEW);
        Sort sortBy = Sort.by(Sort.Direction.DESC, BasePO.Fields.createdAt);
        if (StringUtils.isEmpty(keyword)) {
            return tableInfoDAO.findByDataSourceId(datasourceId, pageReq.toPageRequest().withSort(sortBy)).map(TableMapper::toTableInfo);
        }
        return tableInfoDAO.findByDataSourceIdAndKeyword(datasourceId, keyword, pageReq.toPageRequest().withSort(sortBy)).map(TableMapper::toTableInfo);
    }

    public TableInfo getTable(String datasourceId, String tableId) {
        permissionService.requireDataSource(datasourceId, Permission.VIEW);
        return TableMapper.toTableInfo(requireTableInDatasource(datasourceId, tableId));
    }

    public List<TableInfo> getAddedTables(String datasourceId) {
        permissionService.requireDataSource(datasourceId, Permission.VIEW);
        return tableInfoDAO.findByDataSourceId(datasourceId).stream()
                .map(TableMapper::toTableInfo)
                .collect(Collectors.toList());
    }

    @Transactional
    public List<String> batchAddTables(String datasourceId, List<AddTableRequest> tables) {
        permissionService.requireDataSource(datasourceId, Permission.EDIT);
        if (tables.isEmpty()) {
            return Collections.emptyList();
        }

        List<AddTableRequest> tablesToAdd = filterNewTables(datasourceId, tables);
        if (tablesToAdd.isEmpty()) {
            return Collections.emptyList();
        }

        List<String> tableIds = new ArrayList<>();
        List<SemanticSearchDocument> docsToSave = new ArrayList<>();

        // 每个表按自己的 (schema, name) 精确校验存在性，避免跨 schema 重名表误判/崩溃
        Map<String, Map<String, String>> tableCommentsBySchema = new HashMap<>();
        Map<String, Set<String>> validNamesBySchema = new HashMap<>();
        try {
            for (AddTableRequest request : tablesToAdd) {
                String schema = request.getSchema();
                if (!validNamesBySchema.containsKey(schema)) {
                    List<Table> dbTables = jdbcMetaService.getTables(datasourceId, schema);
                    tableCommentsBySchema.put(schema, dbTables.stream()
                            .collect(Collectors.toMap(
                                    Table::name,
                                    t -> t.comment() != null ? t.comment() : "",
                                    (existing, replacing) -> existing)));
                    validNamesBySchema.put(schema, dbTables.stream().map(Table::name).collect(Collectors.toSet()));
                }
            }
        } catch (SQLException e) {
            throw new DatiException(ErrorCode.DS_SYNC_FAILED, e.getMessage());
        }

        for (AddTableRequest request : tablesToAdd) {
            String schema = request.getSchema();
            Map<String, String> tableCommentMap = tableCommentsBySchema.get(schema);
            Set<String> validTableNames = validNamesBySchema.get(schema);
            if (!validTableNames.contains(request.getName())) {
                throw new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, request.getName());
            }
            TableInfo tableInfo = new TableInfo();
            tableInfo.setDatasourceId(datasourceId);
            tableInfo.setName(request.getName());
            tableInfo.setSchema(schema);
            tableInfo.setDescription(tableCommentMap.getOrDefault(request.getName(), null));
            tableInfo.setAliases(new ArrayList<>());
            tableInfo.setCreatedBy(RequestContext.getUser().getId());
            tableInfo.setUpdatedBy(RequestContext.getUser().getId());

            TableInfoPO savedTablePO = tableInfoDAO.save(TableMapper.toTableInfoPO(tableInfo));
            String tableId = savedTablePO.getId();
            tableIds.add(tableId);

            docsToSave.add(SemanticDocumentMapper.fromTable(savedTablePO));

            try {
                List<Column> columns = jdbcMetaService.getColumns(datasourceId, schema, request.getName());
                for (Column column : columns) {
                    ColumnInfo columnInfo = new ColumnInfo();
                    columnInfo.setTableId(tableId);
                    columnInfo.setName(column.name());
                    columnInfo.setColumnType(column.type());
                    columnInfo.setDescription(column.comment());
                    columnInfo.setPrimaryKey(column.primaryKey());
                    columnInfo.setUniqueKey(column.uniqueKey());
                    columnInfo.setAliases(new ArrayList<>());
                    columnInfo.setCreatedBy(RequestContext.getUser().getId());
                    columnInfo.setUpdatedBy(RequestContext.getUser().getId());
                    ColumnInfoPO savedColumnPO = columnInfoDAO.save(ColumnMapper.toColumnInfoPO(columnInfo));

                    docsToSave.add(SemanticDocumentMapper.fromField(savedTablePO, savedColumnPO));
                }
            } catch (Exception e) {
                throw new DatiException(ErrorCode.DS_SYNC_FAILED, request.getName() + ": " + e.getMessage());
            }
            tableStructureSyncService.syncForeignKeys(datasourceId, tableId, schema, request.getName());
        }

        // Flush tables/columns before writing their derived index documents.
        tableInfoDAO.flush();
        semanticIndexService.saveBatch(docsToSave);
        return tableIds;
    }

    /**
     * Drops tables that are already registered for this data source and duplicates inside
     * the request itself. Comparison is case-insensitive on (schema, name) and treats the
     * same table name in different schemas as distinct.
     */
    private List<AddTableRequest> filterNewTables(String datasourceId, List<AddTableRequest> tables) {
        Map<String, Set<String>> existingNamesBySchema = new HashMap<>();
        Set<String> seen = new HashSet<>();
        List<AddTableRequest> result = new ArrayList<>();
        for (AddTableRequest request : tables) {
            String schema = request.getSchema();
            String normalizedName = request.getName().toLowerCase(Locale.ROOT);
            String key = schema + '\u0000' + normalizedName;
            if (!seen.add(key)) {
                continue;
            }
            Set<String> existingNames = existingNamesBySchema.computeIfAbsent(schema,
                    s -> tableInfoDAO.findByDataSourceIdAndSchema(datasourceId, s).stream()
                            .map(table -> table.getName().toLowerCase(Locale.ROOT))
                            .collect(Collectors.toSet()));
            if (!existingNames.contains(normalizedName)) {
                result.add(request);
            }
        }
        return result;
    }

    @Transactional
    public void deleteTables(List<String> tableIds) {
        if (tableIds.isEmpty()) {
            return;
        }
        termRelationDAO.deleteByTableIdIn(tableIds);
        tableRelationDAO.deleteByAnyTableIdIn(tableIds);
        subjectTableDAO.deleteByTableIdIn(tableIds);
        columnInfoDAO.deleteByTableIdIn(tableIds);
        tableForeignKeyDAO.deleteByTableIdIn(tableIds);
        tableInfoDAO.deleteAllById(tableIds);
        // Flush the deletes before removing their derived index documents.
        tableInfoDAO.flush();
        semanticIndexService.deleteByEntityTableIds(tableIds);
    }

    @Transactional
    public void deleteTable(String datasourceId, String tableId) {
        TableInfoPO po = requireTableInDatasource(datasourceId, tableId);
        permissionService.requireDataSource(po.getDataSourceId(), Permission.EDIT);
        deleteTables(List.of(tableId));
    }

    @Transactional
    public void updateTable(String datasourceId, String tableId, TableInfo tableInfo) {
        TableInfoPO existingPO = requireTableInDatasource(datasourceId, tableId);
        permissionService.requireDataSource(existingPO.getDataSourceId(), Permission.EDIT);
        String beforeRef = tableFingerprint(existingPO);

        existingPO.setAliases(tableInfo.getAliases());
        existingPO.setDescription(tableInfo.getDescription());
        if (tableInfo.getTimeColumn() != null) {
            existingPO.setTimeColumn(tableInfo.getTimeColumn());
        }
        if (tableInfo.getTimeWindowRequired() != null) {
            existingPO.setTimeWindowRequired(tableInfo.getTimeWindowRequired());
        }
        if (tableInfo.getMaxRangeDays() != null) {
            existingPO.setMaxRangeDays(tableInfo.getMaxRangeDays());
        }
        if (tableInfo.getSqlBlocked() != null) {
            existingPO.setSqlBlocked(tableInfo.getSqlBlocked());
        }
        if (tableInfo.getUpdatedBy() != null) {
            existingPO.setUpdatedBy(tableInfo.getUpdatedBy());
        }
        // Flush before updating the derived table document.
        tableInfoDAO.saveAndFlush(existingPO);
        String afterRef = tableFingerprint(existingPO);
        if (revisionRegistry != null) {
            revisionRegistry.record(SemanticRevisionRegistry.ObjectType.TABLE, existingPO.getId(),
                    datasourceId, null, beforeRef, afterRef,
                    SemanticRevisionRegistry.IndexSyncStatus.PENDING);
        }
        events.publishEvent(revisionRegistry != null
                ? DatasourceRefreshedEvent.nonMetadataOnly(datasourceId)
                : new DatasourceRefreshedEvent(datasourceId));

        var doc = SemanticDocumentMapper.fromTable(existingPO);
        if (revisionRegistry != null) {
            SemanticIndexUpdates.afterCommit(() -> revisionRegistry.runIndexAndEvict(
                    SemanticRevisionRegistry.ObjectType.TABLE, existingPO.getId(), afterRef,
                    MetadataIndexRefreshedEvent.forDatasource(datasourceId),
                    () -> semanticIndexService.save(doc)));
        } else {
            semanticIndexService.save(doc);
        }
    }

    public static String tableFingerprint(TableInfoPO po) {
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("description", Objects.requireNonNullElse(po.getDescription(), ""));
        payload.put("aliases", po.getAliases() == null ? List.of() : po.getAliases());
        payload.put("time_column", Objects.requireNonNullElse(po.getTimeColumn(), ""));
        payload.put("time_window_required", po.isTimeWindowRequired());
        payload.put("max_range_days", po.getMaxRangeDays() == null ? "" : po.getMaxRangeDays().toString());
        payload.put("sql_blocked", po.isSqlBlocked());
        return HashUtils.sha256Hex(JsonUtils.toJson(payload));
    }

    /**
     * Loads the table and verifies it actually belongs to the datasource in the request path.
     * A mismatched pair is reported as "table not found" so the API never silently operates
     * on a table from another datasource.
     */
    private TableInfoPO requireTableInDatasource(String datasourceId, String tableId) {
        TableInfoPO po = tableInfoDAO.findById(tableId)
                .orElseThrow(() -> new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, tableId));
        if (!Objects.equals(po.getDataSourceId(), datasourceId)) {
            throw new DatiException(ErrorCode.DS_TABLE_NOT_FOUND, tableId);
        }
        return po;
    }

}
