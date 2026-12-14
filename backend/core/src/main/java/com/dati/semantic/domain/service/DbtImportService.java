package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.TableRelationPO;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DbtImportService {
    public static final int MAX_YAML_LENGTH = 200_000;
    public static final int MAX_SELECTION = 500;

    private final SubjectDAO subjects;
    private final SubjectTableDAO tables;
    private final ColumnInfoDAO columns;
    private final MetricDAO metrics;
    private final TableRelationDAO relations;
    private final PermissionService permissions;
    private final MetricService metricService;
    private final TableRelationService relationService;
    private final EntityManager persistence;

    public enum Kind { MODEL, METRIC, RELATION }
    public enum Status { BOUND, NEW, UPDATE, CONFLICT, UNBOUND, UNSUPPORTED }
    public record Binding(String field, String tableId, String schema, String table, String column) {}
    public record Issue(String code, String reference, String reason) {}
    /** A stored field the update would overwrite; {@code null} stands for an empty value. */
    public record Change(String field, @Schema(nullable = true) String before, @Schema(nullable = true) String after) {}
    /** {@code changes} lists the field-level differences of a metric update and is empty for other items. */
    public record Item(String id, Kind kind, String name, Status status,
                       @Schema(nullable = true) String existingId, @Schema(nullable = true) Integer existingRevision,
                       List<Binding> bindings, List<Issue> issues, List<Change> changes) {}
    public record Preview(String token, List<Item> items) {}
    public record Applied(List<String> items) {}

    record Draft(Item item, Metric metric, TableRelation relation) {}

    private record Plan(List<Draft> drafts, List<BoundColumn> boundColumns) {}
    private record ColumnKey(String tableId, String name) {}
    private record BoundColumn(String tableId, String name, String type) {}

    @Transactional(readOnly = true)
    public Preview preview(String subjectId, String yaml) {
        return preview(subjectId, yaml, plan(subjectId, yaml));
    }

    @Transactional
    public Applied apply(String subjectId, String yaml, String token, List<String> selectedIds) {
        var plan = plan(subjectId, yaml);
        if (!preview(subjectId, yaml, plan).token().equals(token)) {
            throw stalePreview();
        }
        if (selectedIds == null || selectedIds.isEmpty() || selectedIds.size() > MAX_SELECTION) {
            throw invalid("DBT_INVALID_SELECTION");
        }
        Set<String> selected = new HashSet<>(selectedIds);
        var applicable = plan.drafts().stream().filter(draft -> selected.contains(draft.item().id()))
            .filter(draft -> draft.item().status() == Status.NEW || draft.item().status() == Status.UPDATE).toList();
        if (selected.size() != selectedIds.size() || applicable.size() != selected.size()) {
            throw invalid("DBT_INVALID_SELECTION");
        }
        lockExpectedRevisions(applicable);
        for (Draft draft : applicable) {
            String existingId = draft.item().existingId();
            if (draft.metric() != null) {
                if (existingId == null) {
                    metricService.createMetric(subjectId, draft.metric());
                } else {
                    draft.metric().setFirstPassDedup(new FirstPassDedup(null, null, null));
                    metricService.updateMetric(existingId, draft.metric());
                }
            } else if (existingId == null) {
                relationService.createRelation(subjectId, draft.relation());
            } else {
                relationService.updateRelation(existingId, draft.relation());
            }
        }
        return new Applied(applicable.stream().map(draft -> draft.item().id()).toList());
    }

    /** Locks selected updates in a fixed order and re-reads their revisions before any selected write. */
    private void lockExpectedRevisions(List<Draft> applicable) {
        var updates = applicable.stream()
            .map(Draft::item)
            .filter(item -> item.status() == Status.UPDATE)
            .sorted(Comparator.comparing(Item::kind).thenComparing(Item::existingId))
            .toList();
        for (Item item : updates) {
            try {
                Integer revision;
                if (item.kind() == Kind.METRIC) {
                    var metric = metrics.findById(item.existingId()).orElseThrow(DbtImportService::stalePreview);
                    persistence.refresh(metric, LockModeType.PESSIMISTIC_WRITE);
                    revision = metric.getRevision();
                } else {
                    var relation = relations.findById(item.existingId()).orElseThrow(DbtImportService::stalePreview);
                    persistence.refresh(relation, LockModeType.PESSIMISTIC_WRITE);
                    revision = relation.getRevision();
                }
                if (!Objects.equals(revision, item.existingRevision())) {
                    throw stalePreview();
                }
            } catch (EntityNotFoundException e) {
                throw stalePreview();
            }
        }
    }

    private Plan plan(String subjectId, String yaml) {
        var subject = subjects.findById(subjectId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
        permissions.requireCurrentUser(ResourceType.SUBJECT, subjectId, Permission.EDIT, subject.getCreatedBy());
        if (yaml == null || yaml.isBlank() || yaml.length() > MAX_YAML_LENGTH) throw invalid("DBT_INVALID_YAML");
        var tableList = tables.findTablesBySubjectId(subjectId, Pageable.unpaged()).stream()
            .filter(table -> Objects.equals(table.getDataSourceId(), subject.getDatasourceId())).toList();
        List<ColumnInfoPO> columnList = tableList.isEmpty() ? List.of()
            : columns.findByTableIdIn(tableList.stream().map(TableInfoPO::getId).toList());
        List<MetricPO> existingMetrics = metrics.findBySubjectId(subjectId);
        List<TableRelationPO> existingRelations = relations.findBySubjectId(subjectId);
        var drafts = new DbtImportPlanner(tableList, columnList, existingMetrics, existingRelations).plan(yaml);
        var boundKeys = drafts.stream()
            .flatMap(draft -> draft.item().bindings().stream())
            .filter(binding -> binding.column() != null)
            .map(binding -> new ColumnKey(binding.tableId(), binding.column()))
            .collect(Collectors.toSet());
        var boundColumns = columnList.stream()
            .filter(column -> boundKeys.contains(new ColumnKey(column.getTableId(), column.getName())))
            .map(column -> new BoundColumn(column.getTableId(), column.getName(), Objects.toString(column.getColumnType(), "").strip()))
            .distinct()
            .sorted(Comparator.comparing(BoundColumn::tableId).thenComparing(BoundColumn::name).thenComparing(BoundColumn::type))
            .toList();
        return new Plan(drafts, boundColumns);
    }

    private Preview preview(String subjectId, String yaml, Plan plan) {
        List<Item> items = plan.drafts().stream().map(Draft::item).toList();
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            sha.update(subjectId.getBytes(StandardCharsets.UTF_8));
            sha.update((byte) 0);
            sha.update(yaml.getBytes(StandardCharsets.UTF_8));
            sha.update((byte) 0);
            sha.update(JsonUtils.toJson(items).getBytes(StandardCharsets.UTF_8));
            sha.update((byte) 0);
            var token = sha.digest(JsonUtils.toJson(plan.boundColumns()).getBytes(StandardCharsets.UTF_8));
            return new Preview(HexFormat.of().formatHex(token), items);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static DatiException stalePreview() {
        return new DatiException(ErrorCode.SM_DBT_PREVIEW_STALE);
    }

    static DatiException invalid(String reason) {
        return new DatiException(ErrorCode.INVALID_PARAMETER, reason);
    }
}
