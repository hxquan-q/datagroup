package com.dati.semantic.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.HashUtils;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.service.SemanticWorkbookBaseline.Baseline;
import com.dati.semantic.domain.service.SemanticWorkbookBaseline.BaselineException;
import com.dati.semantic.domain.service.SemanticWorkbookExportService.Projection;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Change;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.ChangeKind;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Plan;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Reason;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Skip;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.ValidationCaseDAO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.ValidationCasePO;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Previews and applies semantic workbook edits. Preview is read-only and returns a deterministic plan narrowed by
 * the caller's visible scope. Apply locks the real rows that would be written, re-authorizes, re-reads and re-plans
 * under those locks, rejects a stale preview with 409, and delegates the writes to {@link SemanticWorkbookWriter}
 * inside one transaction.
 */
@Service
@RequiredArgsConstructor
public class SemanticWorkbookImportService {

    private final SubjectDAO subjects;
    private final DataSourceDAO dataSources;
    private final SubjectTableDAO subjectTables;
    private final ValidationCaseDAO validationCases;
    private final PermissionService permissions;
    private final SemanticWorkbookCodec codec;
    private final SemanticWorkbookExportService exporter;
    private final SemanticWorkbookWriter writer;
    private final SemanticWorkbookLock locks;
    private final PlatformTransactionManager transactionManager;

    public record Preview(String previewToken, List<Row> uploadedRows, Plan plan, List<String> warnings) {
    }

    public record Applied(int created, int updated, int skipped, String indexSyncWarning) {
    }

    public Preview preview(String subjectId, byte[] content, SecretKey key) {
        SemanticWorkbook readback = codec.read(content);
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        return readOnly.execute(status -> previewInTransaction(subjectId, content, readback, key));
    }

    public Applied apply(String subjectId, byte[] content, String previewToken, SecretKey key, String actor) {
        SemanticWorkbook readback = codec.read(content);
        try (var warnings = IndexSyncWarningContext.begin()) {
            Applied applied = new TransactionTemplate(transactionManager)
                .execute(status -> applyLocked(subjectId, content, readback, previewToken, key, actor));
            String warning = warnings.summary();
            if (applied == null || warning == null) {
                return applied;
            }
            return new Applied(applied.created(), applied.updated(), applied.skipped(), warning);
        }
    }

    private Preview previewInTransaction(String subjectId, byte[] content,
                                         SemanticWorkbook readback, SecretKey key) {
        SubjectPO subject = requireSubject(subjectId);
        permissions.requireSubject(subject, Permission.EDIT);
        String datasourceId = subject.getDatasourceId();
        Baseline baseline = verifyBaseline(readback, subjectId, datasourceId, key);
        Projection current = exporter.current(subjectId);
        requireCurrentDatasource(datasourceId, current);
        Plan plan = restrictToPermissions(
            SemanticWorkbookPlanner.plan(current.rows(), readback, baseline), current);
        Impact impact = impact(subjectId, datasourceId, plan, current);
        DataSourcePO dataSource = dataSources.findById(datasourceId).orElse(null);
        String token = token(content, subjectId, subject, dataSource, current, plan, impact);
        List<String> warnings = impactWarnings(impact);
        return new Preview(token, readback.rows(), plan, warnings);
    }

    private Applied applyLocked(String subjectId, byte[] content, SemanticWorkbook readback,
                                String previewToken, SecretKey key, String actor) {
        SubjectPO subject = requireSubject(subjectId);
        permissions.requireSubject(subject, Permission.EDIT);
        String datasourceId = subject.getDatasourceId();
        Baseline baseline = verifyBaseline(readback, subjectId, datasourceId, key);
        Projection current = exporter.current(subjectId);
        requireCurrentDatasource(datasourceId, current);
        Plan prePlan = restrictToPermissions(
            SemanticWorkbookPlanner.plan(current.rows(), readback, baseline), current);
        List<LockTarget> lockedTargets = lockTargets(prePlan, current, subjectId);
        acquireLocks(lockedTargets);
        locks.resetPersistenceContext();

        SubjectPO freshSubject = requireSubject(subjectId);
        permissions.requireSubject(freshSubject, Permission.EDIT);
        Projection freshCurrent = exporter.current(subjectId);
        requireCurrentDatasource(datasourceId, freshCurrent);
        Plan freshPlan = restrictToPermissions(
            SemanticWorkbookPlanner.plan(freshCurrent.rows(), readback, baseline), freshCurrent);
        Impact impact = impact(subjectId, datasourceId, freshPlan, freshCurrent);
        DataSourcePO dataSource = dataSources.findById(datasourceId).orElse(null);
        String expectedToken = token(content, subjectId, freshSubject, dataSource, freshCurrent, freshPlan, impact);
        if (!tokenMatches(previewToken, expectedToken)) {
            throw stalePreview();
        }
        List<LockTarget> requiredTargets = lockTargets(freshPlan, freshCurrent, subjectId);
        if (!new HashSet<>(lockedTargets).containsAll(requiredTargets)) {
            throw stalePreview();
        }

        int created = 0;
        int updated = 0;
        List<Change> writes = new ArrayList<>();
        for (Change change : freshPlan.changes()) {
            if (change == null || change.kind() == null) {
                continue;
            }
            switch (change.kind()) {
                case NEW_TERM, NEW_VALUE -> {
                    created++;
                    writes.add(change);
                }
                case FIELD -> {
                    updated++;
                    writes.add(change);
                }
                case METRIC_REQUIREMENT -> {
                }
            }
        }
        Plan writePlan = new Plan(writes, freshPlan.skips());
        if (!writePlan.changes().isEmpty()) {
            writer.write(subjectId, freshCurrent, writePlan, actor);
        }
        return new Applied(created, updated, freshPlan.skips().size(), null);
    }

    private SubjectPO requireSubject(String subjectId) {
        return subjects.findById(subjectId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
    }

    private static Baseline verifyBaseline(SemanticWorkbook readback, String subjectId,
                                           String datasourceId, SecretKey key) {
        try {
            return SemanticWorkbookBaseline.verify(readback, subjectId, datasourceId, key);
        } catch (BaselineException error) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                "Workbook baseline rejected: " + error.reason().name());
        }
    }

    private static void requireCurrentDatasource(String datasourceId, Projection current) {
        if (!Objects.equals(datasourceId, current.datasourceId())) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                "Workbook baseline rejected: "
                    + SemanticWorkbookBaseline.Reason.DATASOURCE_MISMATCH.name());
        }
    }

    private static Plan restrictToPermissions(Plan plan, Projection current) {
        if (current.canEditDatasource()) {
            return plan;
        }
        List<Change> changes = new ArrayList<>();
        List<Skip> skips = new ArrayList<>();
        for (Change change : plan.changes()) {
            if (change == null) {
                continue;
            }
            if (change.sheet() != null && isDatasourceSheet(change.sheet())) {
                skips.add(denied(change.sheet(), change.rowNumber(), change.rowId(),
                    change.naturalKey(), change.field()));
            } else {
                changes.add(change);
            }
        }
        for (Skip skip : plan.skips()) {
            if (skip == null) {
                continue;
            }
            if (skip.sheet() != null && isDatasourceSheet(skip.sheet())) {
                skips.add(denied(skip.sheet(), skip.rowNumber(), skip.rowId(),
                    skip.naturalKey(), skip.field()));
            } else {
                skips.add(skip);
            }
        }
        return new Plan(changes, skips);
    }

    private static boolean isDatasourceSheet(Sheet sheet) {
        return sheet == Sheet.TABLE || sheet == Sheet.COLUMN || sheet == Sheet.VALUE;
    }

    private static Skip denied(Sheet sheet, int rowNumber, String rowId, String naturalKey, String field) {
        return new Skip(sheet, rowNumber, rowId, naturalKey, field, Reason.NOT_PERMITTED, null, null);
    }

    private static String token(byte[] content, String subjectId, SubjectPO subject,
                                DataSourcePO dataSource, Projection current, Plan plan, Impact impact) {
        User user = RequestContext.getUser();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("content_sha256", sha256Hex(content));
        payload.put("subject_id", subjectId);
        payload.put("datasource_id", current.datasourceId());
        payload.put("subject_owner", subject.getCreatedBy());
        payload.put("datasource_owner", dataSource == null ? null : dataSource.getCreatedBy());
        payload.put("user_id", user == null ? null : user.getId());
        payload.put("user_name", user == null ? null : user.getName());
        payload.put("current", current);
        payload.put("plan", plan);
        payload.put("impact", impact.tokenSummary());
        return HashUtils.sha256Hex(JsonUtils.toJson(payload));
    }

    private static boolean tokenMatches(String supplied, String expected) {
        if (supplied == null) {
            return false;
        }
        return MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8),
            expected.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256Hex(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 unavailable", error);
        }
    }

    private static List<LockTarget> lockTargets(Plan plan, Projection current, String subjectId) {
        Map<String, String> columnIdByKey = new HashMap<>();
        Map<String, Integer> columnKeyCounts = new HashMap<>();
        for (Row row : current.rows()) {
            if (row == null || row.sheet() != Sheet.COLUMN || row.rowId() == null || row.rowId().isBlank()) {
                continue;
            }
            String key = columnNaturalKey(row.cells());
            if (key == null) {
                continue;
            }
            columnKeyCounts.merge(key, 1, Integer::sum);
            columnIdByKey.put(key, row.rowId());
        }
        TreeSet<LockTarget> targets = new TreeSet<>(LOCK_TARGET_ORDER);
        for (Change change : plan.changes()) {
            if (change == null || change.kind() == null) {
                continue;
            }
            switch (change.kind()) {
                case FIELD -> {
                    if (change.sheet() == null || change.rowId() == null || change.rowId().isBlank()) {
                        continue;
                    }
                    targets.add(new LockTarget(lockKind(change.sheet()), change.rowId()));
                }
                case NEW_VALUE -> {
                    String key = columnNaturalKey(change.cells());
                    if (key == null || columnKeyCounts.getOrDefault(key, 0) != 1) {
                        throw stalePreview();
                    }
                    targets.add(new LockTarget(LockKind.COLUMN, columnIdByKey.get(key)));
                }
                case NEW_TERM -> targets.add(new LockTarget(LockKind.SUBJECT, subjectId));
                case METRIC_REQUIREMENT -> {
                }
            }
        }
        return List.copyOf(targets);
    }

    private void acquireLocks(List<LockTarget> targets) {
        try {
            for (LockTarget target : targets) {
                switch (target.kind()) {
                    case SUBJECT -> locks.lockSubject(target.id());
                    case TABLE -> locks.lockTable(target.id());
                    case COLUMN -> locks.lockColumn(target.id());
                    case VALUE -> locks.lockValue(target.id());
                    case TERM -> locks.lockTerm(target.id());
                    case METRIC -> locks.lockMetric(target.id());
                }
            }
        } catch (EntityNotFoundException error) {
            throw stalePreview();
        }
    }

    private static LockKind lockKind(Sheet sheet) {
        return switch (sheet) {
            case TABLE -> LockKind.TABLE;
            case COLUMN -> LockKind.COLUMN;
            case VALUE -> LockKind.VALUE;
            case TERM -> LockKind.TERM;
            case METRIC -> LockKind.METRIC;
        };
    }

    private static DatiException stalePreview() {
        return new DatiException(ErrorCode.SM_PACKAGE_PREVIEW_STALE);
    }

    private Impact impact(String subjectId, String datasourceId, Plan plan, Projection current) {
        Set<String> affectedTables = affectedTableIds(plan, current);
        List<String> sharedSubjectIds = new ArrayList<>();
        List<String> visibleSharedSubjectIds = new ArrayList<>();
        List<String> visibleSharedSubjectNames = new ArrayList<>();
        int hiddenSharedSubjects = 0;
        if (!affectedTables.isEmpty()) {
            Set<String> candidateIds = new LinkedHashSet<>();
            for (SubjectTablePO link : subjectTables.findAll()) {
                if (link == null || link.getTableId() == null || link.getSubjectId() == null) {
                    continue;
                }
                if (!subjectId.equals(link.getSubjectId()) && affectedTables.contains(link.getTableId())) {
                    candidateIds.add(link.getSubjectId());
                }
            }
            if (!candidateIds.isEmpty()) {
                List<SubjectPO> others = new ArrayList<>();
                for (SubjectPO item : subjects.findAllById(candidateIds)) {
                    if (item != null) {
                        others.add(item);
                    }
                }
                others.sort(Comparator.comparing(SubjectPO::getId,
                    Comparator.nullsLast(Comparator.naturalOrder())));
                User user = RequestContext.getUser();
                Set<String> seen = new HashSet<>();
                for (SubjectPO other : others) {
                    if (other.getId() == null || !seen.add(other.getId())
                        || !Objects.equals(datasourceId, other.getDatasourceId())
                        || Boolean.TRUE.equals(other.getDeleted())) {
                        continue;
                    }
                    sharedSubjectIds.add(other.getId());
                    boolean canView = user != null && permissions.can(user.getId(), user.getName(),
                        ResourceType.SUBJECT, other.getId(), Permission.VIEW, other.getCreatedBy());
                    if (canView) {
                        visibleSharedSubjectIds.add(other.getId());
                        if (other.getName() != null && !other.getName().isBlank()) {
                            visibleSharedSubjectNames.add(other.getName().trim());
                        }
                    } else {
                        hiddenSharedSubjects++;
                    }
                }
            }
        }
        Collections.sort(sharedSubjectIds);
        Collections.sort(visibleSharedSubjectIds);
        Collections.sort(visibleSharedSubjectNames);
        List<String> validationCaseIds = affectedEnabledValidationCases(subjectId, plan);
        return new Impact(List.copyOf(validationCaseIds), List.copyOf(sharedSubjectIds),
            List.copyOf(visibleSharedSubjectIds), List.copyOf(visibleSharedSubjectNames),
            hiddenSharedSubjects);
    }

    private List<String> affectedEnabledValidationCases(String subjectId, Plan plan) {
        Set<String> metricIds = new LinkedHashSet<>();
        for (Change change : plan.changes()) {
            if (change != null && change.kind() == ChangeKind.FIELD && change.sheet() == Sheet.METRIC
                && change.rowId() != null && !change.rowId().isBlank()) {
                metricIds.add(change.rowId());
            }
        }
        if (metricIds.isEmpty()) {
            return List.of();
        }
        List<ValidationCasePO> cases = validationCases.findBySubjectId(subjectId);
        if (cases == null || cases.isEmpty()) {
            return List.of();
        }
        Set<String> caseIds = new LinkedHashSet<>();
        for (ValidationCasePO item : cases) {
            if (item == null || !Boolean.TRUE.equals(item.getEnabled()) || item.getId() == null
                || item.getId().isBlank()) {
                continue;
            }
            boolean affected = metricIds.contains(item.getMetricId())
                || (ValidationCaseService.METRIC_RECONCILIATION.equals(item.getAssertionType())
                    && item.getBaselineMetricId() != null
                    && metricIds.contains(item.getBaselineMetricId()));
            if (affected) {
                caseIds.add(item.getId());
            }
        }
        List<String> sorted = new ArrayList<>(caseIds);
        Collections.sort(sorted);
        return List.copyOf(sorted);
    }

    private static List<String> impactWarnings(Impact impact) {
        List<String> warnings = new ArrayList<>();
        if (!impact.sharedSubjectIds().isEmpty()) {
            if (!impact.visibleSharedSubjectNames().isEmpty()) {
                String names = String.join(chinese() ? "、" : ", ", impact.visibleSharedSubjectNames());
                warnings.add(sharedVisibleWarning(names, impact.hiddenSharedSubjects()));
            } else if (impact.hiddenSharedSubjects() > 0) {
                warnings.add(sharedHiddenOnlyWarning(impact.hiddenSharedSubjects()));
            }
        }
        if (!impact.validationCaseIds().isEmpty()) {
            warnings.add(metricValidationWarning(impact.validationCaseIds().size()));
        }
        return List.copyOf(warnings);
    }

    private static Set<String> affectedTableIds(Plan plan, Projection current) {
        Map<String, String> tableIdByKey = new HashMap<>();
        Set<String> knownTableIds = new HashSet<>();
        for (Row row : current.rows()) {
            if (row == null || row.sheet() != Sheet.TABLE
                || row.rowId() == null || row.rowId().isBlank()) {
                continue;
            }
            knownTableIds.add(row.rowId());
            String key = tableNaturalKey(row.cells());
            if (key != null) {
                tableIdByKey.putIfAbsent(key, row.rowId());
            }
        }
        Map<String, String> tableIdByColumnId = new HashMap<>();
        Map<String, String> tableIdByValueId = new HashMap<>();
        for (Row row : current.rows()) {
            if (row == null || row.rowId() == null || row.rowId().isBlank()) {
                continue;
            }
            String tableId = tableIdByKey.get(tableNaturalKey(row.cells()));
            if (tableId == null) {
                continue;
            }
            if (row.sheet() == Sheet.COLUMN) {
                tableIdByColumnId.put(row.rowId(), tableId);
            } else if (row.sheet() == Sheet.VALUE) {
                tableIdByValueId.put(row.rowId(), tableId);
            }
        }
        Set<String> tableIds = new LinkedHashSet<>();
        for (Change change : plan.changes()) {
            if (change == null || change.kind() == null) {
                continue;
            }
            if (change.kind() == ChangeKind.FIELD) {
                if (change.rowId() == null) {
                    continue;
                }
                Sheet sheet = change.sheet();
                if (sheet == Sheet.TABLE && knownTableIds.contains(change.rowId())) {
                    tableIds.add(change.rowId());
                } else if (sheet == Sheet.COLUMN) {
                    String tableId = tableIdByColumnId.get(change.rowId());
                    if (tableId != null) {
                        tableIds.add(tableId);
                    }
                } else if (sheet == Sheet.VALUE) {
                    String tableId = tableIdByValueId.get(change.rowId());
                    if (tableId != null) {
                        tableIds.add(tableId);
                    }
                }
            } else if (change.kind() == ChangeKind.NEW_VALUE) {
                String tableId = tableIdByKey.get(tableNaturalKey(change.cells()));
                if (tableId != null) {
                    tableIds.add(tableId);
                }
            }
        }
        return tableIds;
    }

    private static String metricValidationWarning(long count) {
        if (chinese()) {
            return "本次指标修改将影响 " + count + " 个校验用例，请重新运行校验并发布 MCP 快照。";
        }
        return "This metric change affects " + count
            + " validation case(s); rerun validation and publish the MCP snapshot.";
    }

    private static String sharedVisibleWarning(String names, int hidden) {
        if (chinese()) {
            return "表、字段或码值的修改可能影响共享这些表的其他主题：" + names
                + (hidden > 0 ? "；另有 " + hidden + " 个无查看权限的主题未列出。" : "。");
        }
        return "Changes to tables, columns or values may affect other subjects that share these tables: " + names
            + (hidden > 0 ? "; " + hidden + " more subject(s) without view access are not listed." : ".");
    }

    private static String sharedHiddenOnlyWarning(int hidden) {
        if (chinese()) {
            return "表、字段或码值的修改可能影响 " + hidden + " 个无查看权限的共享主题。";
        }
        return "Changes to tables, columns or values may affect " + hidden
            + " shared subject(s) without view access.";
    }

    private static boolean chinese() {
        Locale locale = LocaleContextHolder.getLocale();
        return locale != null && "zh".equalsIgnoreCase(locale.getLanguage());
    }

    private static String tableNaturalKey(Map<String, String> cells) {
        String table = text(cells, "table");
        if (table == null) {
            return null;
        }
        String schema = text(cells, "schema");
        return schema == null ? table : schema + "." + table;
    }

    private static String columnNaturalKey(Map<String, String> cells) {
        String tableKey = tableNaturalKey(cells);
        String column = text(cells, "column");
        return tableKey == null || column == null ? null : tableKey + "." + column;
    }

    private static String text(Map<String, String> cells, String field) {
        if (cells == null) {
            return null;
        }
        String value = cells.get(field);
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private enum LockKind {
        SUBJECT,
        TABLE,
        COLUMN,
        VALUE,
        TERM,
        METRIC
    }

    private record LockTarget(LockKind kind, String id) {
    }

    private record Impact(List<String> validationCaseIds,
                          List<String> sharedSubjectIds,
                          List<String> visibleSharedSubjectIds,
                          List<String> visibleSharedSubjectNames,
                          int hiddenSharedSubjects) {
        private Map<String, Object> tokenSummary() {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("validation_case_ids", validationCaseIds);
            summary.put("shared_subject_ids", sharedSubjectIds);
            summary.put("visible_shared_subject_ids", visibleSharedSubjectIds);
            summary.put("visible_shared_subject_names", visibleSharedSubjectNames);
            summary.put("hidden_shared_subject_count", hiddenSharedSubjects);
            return summary;
        }
    }

    private static final Comparator<LockTarget> LOCK_TARGET_ORDER =
        Comparator.comparingInt((LockTarget target) -> target.kind().ordinal())
            .thenComparing(LockTarget::id);
}
