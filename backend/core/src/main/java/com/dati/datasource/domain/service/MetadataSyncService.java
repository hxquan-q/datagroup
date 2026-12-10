package com.dati.datasource.domain.service;

import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.common.JsonUtils;
import com.dati.datasource.server.pojo.MetadataSyncLogVO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.MetadataSyncLogDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.MetadataSyncLogPO;
import com.dati.datasource.repository.po.TableInfoPO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;

/**
 * Scheduled metadata refresh for governed tables. Re-syncs columns and foreign
 * keys for every table added to a data source and records column drift and
 * refresh failures in an audit log per data source per run.
 */
@Slf4j
@Service
public class MetadataSyncService {

    private final DataSourceDAO dataSourceDAO;
    private final TableInfoDAO tableInfoDAO;
    private final ColumnInfoDAO columnInfoDAO;
    private final ColumnService columnService;
    private final MetadataSyncLogDAO metadataSyncLogDAO;
    private final PermissionService permissionService;
    private final ApplicationEventPublisher events;

    public MetadataSyncService(DataSourceDAO dataSourceDAO, TableInfoDAO tableInfoDAO,
                               ColumnInfoDAO columnInfoDAO, ColumnService columnService,
                               MetadataSyncLogDAO metadataSyncLogDAO, PermissionService permissionService,
                               ApplicationEventPublisher events) {
        this.dataSourceDAO = dataSourceDAO;
        this.tableInfoDAO = tableInfoDAO;
        this.columnInfoDAO = columnInfoDAO;
        this.columnService = columnService;
        this.metadataSyncLogDAO = metadataSyncLogDAO;
        this.permissionService = permissionService;
        this.events = events;
    }

    /**
     * Manually triggered sync for one data source; requires EDIT permission, unlike the scheduled run. It runs
     * outside any caller transaction, so each table and the audit log commit on their own, as in the scheduled run.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public MetadataSyncLogPO syncDataSourceManually(String datasourceId) {
        permissionService.requireDataSource(datasourceId, Permission.EDIT);
        DataSourcePO dataSource = dataSourceDAO.findById(datasourceId)
            .orElseThrow(() -> new com.dati.base.exception.DatiException(com.dati.base.exception.ErrorCode.DS_NOT_FOUND, datasourceId));
        return syncDataSource(dataSource);
    }

    /** Paginated audit log for one data source, newest first. */
    public PageResponse<MetadataSyncLogVO> getLogs(String datasourceId, PageReq pageReq) {
        permissionService.requireDataSource(datasourceId, Permission.VIEW);
        return PageResponse.of(metadataSyncLogDAO
            .findByDatasourceIdOrderByCreatedAtDesc(datasourceId, pageReq.toPageRequest())
            .map(MetadataSyncLogVO::from));
    }

    /** Nightly refresh of every non-deleted data source; one failing source never blocks the others. */
    @Scheduled(cron = "${dati.metadata.sync-cron:0 0 2 * * ?}")
    public void scheduledSync() {
        long startNanos = System.nanoTime();
        int attempted = 0;
        int incomplete = 0;
        log.info("Scheduled metadata sync started");
        for (DataSourcePO dataSource : dataSourceDAO.findAll()) {
            if (Boolean.TRUE.equals(dataSource.getDeleted())) {
                continue;
            }
            attempted++;
            try {
                String status = syncDataSource(dataSource).getStatus();
                if ("PARTIAL".equals(status) || "FAILED".equals(status)) {
                    incomplete++;
                }
            } catch (RuntimeException e) {
                incomplete++;
                log.error("Scheduled metadata sync crashed for data source {}", dataSource.getId(), e);
                MetadataSyncLogPO logEntry = new MetadataSyncLogPO();
                logEntry.setDatasourceId(dataSource.getId());
                logEntry.setStatus("FAILED");
                logEntry.setErrorMessage(e.getMessage());
                metadataSyncLogDAO.save(logEntry);
            }
        }
        log.info("Scheduled metadata sync finished: dataSources={}, incomplete={}, durationMs={}",
                attempted, incomplete, (System.nanoTime() - startNanos) / 1_000_000);
    }

    /**
     * Re-syncs every governed table of one data source and writes the audit log entry.
     * Column drift is detected by diffing the stored schema before and after the sync.
     */
    public MetadataSyncLogPO syncDataSource(DataSourcePO dataSource) {
        long startNanos = System.nanoTime();
        List<Map<String, String>> changes = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        List<TableInfoPO> tables = tableInfoDAO.findByDataSourceId(dataSource.getId());
        int tablesWithSyncedColumns = 0;

        for (TableInfoPO table : tables) {
            Map<String, String> before = columnTypes(table.getId());
            Optional<String> foreignKeyReadError;
            try {
                foreignKeyReadError = columnService.syncColumnsSystem(dataSource.getId(), table.getId(), false);
            } catch (Exception e) {
                failures.add(table.getName() + ": " + e.getMessage());
                changes.add(change(table.getName(), "TABLE_SYNC_FAILED", e.getMessage()));
                continue;
            }
            tablesWithSyncedColumns++;
            foreignKeyReadError.ifPresent(error -> {
                failures.add(table.getName() + ": " + error);
                changes.add(change(table.getName(), "TABLE_SYNC_FAILED", error));
            });
            Map<String, String> after = columnTypes(table.getId());
            diffColumns(table.getName(), before, after, changes);
        }

        MetadataSyncLogPO logEntry = new MetadataSyncLogPO();
        logEntry.setDatasourceId(dataSource.getId());
        logEntry.setChangesJson(JsonUtils.toJson(changes));
        int driftCount = (int) changes.stream()
            .filter(c -> !"TABLE_SYNC_FAILED".equals(c.get("change_type")))
            .count();
        logEntry.setChangeCount(driftCount);
        if (!failures.isEmpty()) {
            logEntry.setStatus(tablesWithSyncedColumns > 0 || driftCount > 0 ? "PARTIAL" : "FAILED");
            String joined = String.join("; ", failures);
            // errorMessage column holds at most 2048 chars; bulk failures are truncated, not dropped
            logEntry.setErrorMessage(joined.length() > 2048 ? joined.substring(0, 2048) : joined);
        } else {
            logEntry.setStatus(driftCount > 0 ? "CHANGED" : "UNCHANGED");
        }
        logEntry.setDurationMs((System.nanoTime() - startNanos) / 1_000_000);
        metadataSyncLogDAO.save(logEntry);
        if (!"FAILED".equals(logEntry.getStatus())) {
            events.publishEvent(new DatasourceRefreshedEvent(dataSource.getId()));
        }
        if (!failures.isEmpty()) {
            log.warn("Metadata sync incomplete: dataSource={}, status={}, tables={}, failedTables={}, drift={}, durationMs={}",
                    dataSource.getId(), logEntry.getStatus(), tables.size(), failures.size(), driftCount, logEntry.getDurationMs());
        } else {
            log.info("Metadata sync finished: dataSource={}, status={}, tables={}, drift={}, durationMs={}",
                    dataSource.getId(), logEntry.getStatus(), tables.size(), driftCount, logEntry.getDurationMs());
        }
        return logEntry;
    }

    private Map<String, String> columnTypes(String tableId) {
        Map<String, String> types = new LinkedHashMap<>();
        for (ColumnInfoPO column : columnInfoDAO.findByTableId(tableId)) {
            types.put(column.getName(), column.getColumnType());
        }
        return types;
    }

    private void diffColumns(String tableName, Map<String, String> before, Map<String, String> after,
                             List<Map<String, String>> changes) {
        for (Map.Entry<String, String> entry : after.entrySet()) {
            if (!before.containsKey(entry.getKey())) {
                changes.add(change(tableName, "COLUMN_ADDED", entry.getKey() + " " + Objects.toString(entry.getValue(), "?")));
            } else if (!Objects.equals(entry.getValue(), before.get(entry.getKey()))) {
                changes.add(change(tableName, "COLUMN_TYPE_CHANGED",
                    entry.getKey() + " " + Objects.toString(before.get(entry.getKey()), "?")
                        + " -> " + Objects.toString(entry.getValue(), "?")));
            }
        }
        for (String name : before.keySet()) {
            if (!after.containsKey(name)) {
                changes.add(change(tableName, "COLUMN_REMOVED", name + " " + Objects.toString(before.get(name), "?")));
            }
        }
    }

    private Map<String, String> change(String tableName, String changeType, String detail) {
        Map<String, String> entry = new LinkedHashMap<>();
        entry.put("table_name", tableName);
        entry.put("change_type", changeType);
        entry.put("detail", detail == null ? "" : detail);
        return entry;
    }
}
