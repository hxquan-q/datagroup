package com.dati.semantic.domain.service;

import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.service.SemanticWorkbookBaseline.BaselineException;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Change;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.ChangeKind;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Plan;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Reason;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Skip;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

@DisplayName("SemanticWorkbookPlanner tests")
class SemanticWorkbookPlannerTest {

    private static final String SUBJECT = "subject-1";
    private static final String DATASOURCE = "datasource-1";
    private static final SecretKey KEY = key("0123456789abcdef0123456789abcdef");

    @Test
    @DisplayName("three-way merge applies only fields changed from baseline without conflict")
    void threeWayFieldMerge() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "base",
                "aliases", "a"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers", "description", "base",
                "aliases", "a"),
            row(Sheet.TABLE, 4, "t3", "schema", "public", "table", "products", "description", "base",
                "aliases", "a"),
            row(Sheet.TABLE, 5, "t4", "schema", "public", "table", "items", "description", "base",
                "aliases", "a"),
            row(Sheet.COLUMN, 6, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar", "description", "status", "aliases", "状态",
                "extract_value_enabled", "true")
        );
        List<Row> current = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "base",
                "aliases", "a"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers", "description", "system",
                "aliases", "a"),
            row(Sheet.TABLE, 4, "t3", "schema", "public", "table", "products", "description", "system",
                "aliases", "a"),
            row(Sheet.TABLE, 5, "t4", "schema", "public", "table", "items", "description", "system",
                "aliases", "a"),
            row(Sheet.COLUMN, 6, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar", "description", "status", "aliases", "状态",
                "extract_value_enabled", "true")
        );
        List<Row> readback = List.of(
            row(Sheet.COLUMN, 2, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "text", "description", "状态说明", "aliases", "状态",
                "extract_value_enabled", "false"),
            row(Sheet.TABLE, 3, "t4", "schema", "public", "table", "items", "description", "system",
                "aliases", "a"),
            row(Sheet.TABLE, 4, "t1", "schema", "public", "table", "orders", "description", "excel",
                "aliases", "a"),
            row(Sheet.TABLE, 5, "t3", "schema", "public", "table", "products", "description", "excel",
                "aliases", "a"),
            row(Sheet.TABLE, 6, "t2", "schema", "public", "table", "customers", "description", "base",
                "aliases", "a")
        );

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).extracting(Change::kind, Change::sheet, Change::rowNumber, Change::rowId,
                Change::field, Change::oldValue, Change::newValue)
            .containsExactlyInAnyOrder(
                tuple(ChangeKind.FIELD, Sheet.TABLE, 4, "t1", "description", "base", "excel"),
                tuple(ChangeKind.FIELD, Sheet.COLUMN, 2, "c1", "description", "status", "状态说明")
            );
        assertThat(plan.skips()).extracting(Skip::sheet, Skip::rowNumber, Skip::rowId, Skip::field, Skip::reason,
                Skip::oldValue, Skip::newValue)
            .containsExactlyInAnyOrder(
                tuple(Sheet.TABLE, 5, "t3", "description", Reason.CONFLICT, "system", "excel"),
                tuple(Sheet.COLUMN, 2, "c1", "data_type", Reason.READ_ONLY_FIELD, "varchar", "text"),
                tuple(Sheet.COLUMN, 2, "c1", "extract_value_enabled", Reason.READ_ONLY_FIELD, "true", "false")
            );
    }

    @Test
    @DisplayName("blank cells keep stored values and [CLEAR] clears only clearable editable fields")
    void clearAndBlankRules() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "old",
                "aliases", "a,b"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar", "description", "old", "aliases", "a", "extract_value_enabled", "true"),
            row(Sheet.VALUE, 4, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "已付"),
            row(Sheet.TERM, 5, "term1", "name", "客户", "description", "旧", "aliases", "a",
                "links", "public.orders"),
            row(Sheet.METRIC, 6, "m1", "code", "gmv", "name", "GMV", "description", "旧", "aliases", "a",
                "owner", "owner", "grain", "day", "fact_table", "public.orders")
        );
        List<Row> current = baseline;
        List<Row> readback = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "[CLEAR]",
                "aliases", "[CLEAR]"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "orders", "column", "status",
                "description", "   "),
            row(Sheet.VALUE, 4, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "[CLEAR]"),
            row(Sheet.TERM, 5, "term1", "name", "客户", "description", "[CLEAR]", "aliases", "[CLEAR]",
                "links", "[CLEAR]"),
            row(Sheet.METRIC, 6, "m1", "code", "gmv", "name", "[CLEAR]", "owner", "[CLEAR]")
        );

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).extracting(Change::sheet, Change::rowId, Change::field, Change::oldValue,
                Change::newValue)
            .containsExactlyInAnyOrder(
                tuple(Sheet.TABLE, "t1", "description", "old", ""),
                tuple(Sheet.TABLE, "t1", "aliases", "a,b", ""),
                tuple(Sheet.VALUE, "v1", "synonyms", "已付", ""),
                tuple(Sheet.TERM, "term1", "description", "旧", ""),
                tuple(Sheet.TERM, "term1", "aliases", "a", ""),
                tuple(Sheet.METRIC, "m1", "owner", "owner", "")
            );
        assertThat(plan.skips()).extracting(Skip::sheet, Skip::rowId, Skip::field, Skip::reason,
                Skip::oldValue, Skip::newValue)
            .containsExactlyInAnyOrder(
                tuple(Sheet.TERM, "term1", "links", Reason.CLEAR_NOT_ALLOWED, "public.orders", ""),
                tuple(Sheet.METRIC, "m1", "name", Reason.CLEAR_NOT_ALLOWED, "GMV", "")
            );
    }

    @Test
    @DisplayName("key edits and historical duplicate names never write to another object")
    void keyChangesAndHistoricalDuplicates() {
        List<Row> baseline = List.of(
            row(Sheet.TERM, 2, "term-1", "name", "收入", "description", "d1"),
            row(Sheet.TERM, 3, "term-2", "name", "收入", "description", "d2"),
            row(Sheet.TERM, 4, "term-3", "name", "旧名", "description", "d3")
        );
        List<Row> current = List.of(
            row(Sheet.TERM, 2, "term-1", "name", "收入", "description", "d1"),
            row(Sheet.TERM, 3, "term-2", "name", "收入", "description", "d2"),
            row(Sheet.TERM, 4, "term-3", "name", "系统改名", "description", "d3")
        );
        List<Row> readback = List.of(
            row(Sheet.TERM, 2, "term-1", "name", "营收", "description", "changed"),
            row(Sheet.TERM, 3, "term-2", "name", "收入", "description", "changed2"),
            row(Sheet.TERM, 4, "term-3", "name", "旧名", "description", "changed3"),
            row(Sheet.TERM, 5, "", "name", "收入", "description", "dup"),
            row(Sheet.TERM, 6, "foreign", "name", "收入", "description", "foreign"),
            row(Sheet.TERM, 7, "", "name", "新品", "description", "a"),
            row(Sheet.TERM, 8, "", "name", "新品", "description", "b")
        );

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).isEmpty();
        assertThat(plan.skips()).extracting(Skip::rowNumber, Skip::rowId, Skip::field, Skip::reason,
                Skip::oldValue, Skip::newValue)
            .containsExactlyInAnyOrder(
                tuple(2, "term-1", null, Reason.KEY_CHANGED, "收入", "营收"),
                tuple(3, "term-2", null, Reason.AMBIGUOUS_MATCH, null, null),
                tuple(4, "term-3", null, Reason.KEY_CHANGED, "系统改名", "旧名"),
                tuple(5, "", null, Reason.DUPLICATE_KEY, null, "收入"),
                tuple(6, "foreign", null, Reason.UNKNOWN_ROW, null, "收入"),
                tuple(7, "", null, Reason.DUPLICATE_KEY, null, "新品"),
                tuple(8, "", null, Reason.DUPLICATE_KEY, null, "新品")
            );
    }

    @Test
    @DisplayName("stable ids match reordered rows, deletion is ignored and duplicate identities are skipped")
    void stableIdMatchingReorderDeleteAndDuplicates() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "d1"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers", "description", "d2")
        );
        List<Row> current = baseline;

        Plan reorderedAndDeleted = plan(current,
            List.of(row(Sheet.TABLE, 7, "t1", "schema", "public", "table", "orders", "description", "d1new")),
            baseline);

        assertThat(reorderedAndDeleted.changes())
            .extracting(Change::kind, Change::sheet, Change::rowNumber, Change::rowId, Change::field,
                Change::oldValue, Change::newValue)
            .containsExactly(tuple(ChangeKind.FIELD, Sheet.TABLE, 7, "t1", "description", "d1", "d1new"));
        assertThat(reorderedAndDeleted.skips())
            .extracting(Skip::sheet, Skip::rowNumber, Skip::rowId, Skip::reason, Skip::oldValue)
            .containsExactly(tuple(Sheet.TABLE, 3, "t2", Reason.ROW_DELETED_IGNORED, "public.customers"));

        Plan duplicated = plan(current, List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "new1"),
            row(Sheet.TABLE, 3, "t1", "schema", "public", "table", "orders", "description", "new2"),
            row(Sheet.TABLE, 4, "t2", "schema", "public", "table", "customers", "description", "d2")
        ), baseline);

        assertThat(duplicated.changes()).isEmpty();
        assertThat(duplicated.skips()).extracting(Skip::rowNumber, Skip::rowId, Skip::reason)
            .containsExactlyInAnyOrder(
                tuple(2, "t1", Reason.AMBIGUOUS_ROW),
                tuple(3, "t1", Reason.AMBIGUOUS_ROW)
            );
    }

    @Test
    @DisplayName("missing, tampered and cross-scope metadata is rejected before planning")
    void rejectsUntrustedAndCrossScopeWorkbooks() {
        List<Row> rows = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "d1")
        );
        String metadata = SemanticWorkbookBaseline.issue(SUBJECT, DATASOURCE, rows, KEY);

        assertThatThrownBy(() -> SemanticWorkbookPlanner.plan(rows,
            new SemanticWorkbook(rows, null), SUBJECT, DATASOURCE, KEY))
            .isInstanceOfSatisfying(BaselineException.class,
                error -> assertThat(error.reason())
                    .isEqualTo(SemanticWorkbookBaseline.Reason.MISSING));

        String[] parts = metadata.split("\\.");
        char first = parts[1].charAt(0) == 'A' ? 'B' : 'A';
        String tampered = parts[0] + "." + first + parts[1].substring(1);
        assertThatThrownBy(() -> SemanticWorkbookPlanner.plan(rows,
            new SemanticWorkbook(rows, tampered), SUBJECT, DATASOURCE, KEY))
            .isInstanceOfSatisfying(BaselineException.class,
                error -> assertThat(error.reason())
                    .isEqualTo(SemanticWorkbookBaseline.Reason.UNTRUSTED));

        String otherSubject = SemanticWorkbookBaseline.issue("subject-2", DATASOURCE, rows, KEY);
        assertThatThrownBy(() -> SemanticWorkbookPlanner.plan(rows,
            new SemanticWorkbook(rows, otherSubject), SUBJECT, DATASOURCE, KEY))
            .isInstanceOfSatisfying(BaselineException.class,
                error -> assertThat(error.reason())
                    .isEqualTo(SemanticWorkbookBaseline.Reason.SUBJECT_MISMATCH));

        String otherDatasource = SemanticWorkbookBaseline.issue(SUBJECT, "datasource-2", rows, KEY);
        assertThatThrownBy(() -> SemanticWorkbookPlanner.plan(rows,
            new SemanticWorkbook(rows, otherDatasource), SUBJECT, DATASOURCE, KEY))
            .isInstanceOfSatisfying(BaselineException.class,
                error -> assertThat(error.reason())
                    .isEqualTo(SemanticWorkbookBaseline.Reason.DATASOURCE_MISMATCH));

        assertThatThrownBy(() -> SemanticWorkbookPlanner.plan(rows,
            new SemanticWorkbook(rows, metadata), SUBJECT, DATASOURCE,
            key("abcdef0123456789abcdef0123456789")))
            .isInstanceOfSatisfying(BaselineException.class,
                error -> assertThat(error.reason())
                    .isEqualTo(SemanticWorkbookBaseline.Reason.UNTRUSTED));
    }

    @Test
    @DisplayName("new rows are limited to existing-column values, terms and metric requirements")
    void newRowsAreLimitedToSupportedAssets() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "订单表"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar", "description", "状态", "aliases", "状态", "extract_value_enabled", "true"),
            row(Sheet.VALUE, 4, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "已付"),
            row(Sheet.TERM, 5, "term1", "name", "订单", "description", "订单术语", "links", "public.orders"),
            row(Sheet.METRIC, 6, "m1", "code", "order_count", "name", "订单数", "description", "订单计数",
                "owner", "数据组", "grain", "day", "fact_table", "public.orders")
        );
        List<Row> current = baseline;
        List<Row> readback = new ArrayList<>(baseline);
        readback.addAll(List.of(
            row(Sheet.VALUE, 10, "", "schema", "public", "table", "orders", "column", "status",
                "value", "NEW", "synonyms", "新， 新值、新"),
            row(Sheet.VALUE, 11, "", "schema", "public", "table", "orders", "column", "nope",
                "value", "X"),
            row(Sheet.VALUE, 12, "", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID"),
            row(Sheet.TERM, 13, "", "name", "客户", "description", "买家", "aliases", "客户，买方",
                "links", "public.orders, public.orders.status、public.orders"),
            row(Sheet.TERM, 14, "", "name", "订单"),
            row(Sheet.TERM, 15, "", "name", "坏链接", "links", "public.orders.missing"),
            row(Sheet.METRIC, 16, "", "code", "gmv", "name", "GMV", "description", "成交额",
                "aliases", "成交总额", "owner", "数据组", "grain", "day", "fact_table", "public.orders"),
            row(Sheet.METRIC, 17, "", "code", "order_count", "name", "订单数2"),
            row(Sheet.TABLE, 18, "", "schema", "public", "table", "other"),
            row(Sheet.METRIC, 19, "", "code", "sql_metric", "name", "Bad", "sql_template", "select 1"),
            row(Sheet.VALUE, 20, "", "schema", "public", "table", "orders", "column", "status"),
            row(Sheet.METRIC, 21, "", "code", "no_name")
        ));

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).extracting(Change::kind, Change::sheet, Change::rowNumber, Change::rowId,
                Change::naturalKey)
            .containsExactlyInAnyOrder(
                tuple(ChangeKind.NEW_VALUE, Sheet.VALUE, 10, "", "public.orders.status=NEW"),
                tuple(ChangeKind.NEW_TERM, Sheet.TERM, 13, "", "客户"),
                tuple(ChangeKind.NEW_TERM, Sheet.TERM, 15, "", "坏链接"),
                tuple(ChangeKind.METRIC_REQUIREMENT, Sheet.METRIC, 16, "", "gmv")
            );

        Change newValue = plan.changes().stream()
            .filter(change -> change.kind() == ChangeKind.NEW_VALUE).findFirst().orElseThrow();
        assertThat(newValue.cells()).containsExactlyInAnyOrderEntriesOf(Map.of(
            "schema", "public", "table", "orders", "column", "status", "value", "NEW",
            "synonyms", "新,新值"
        ));
        Change newTerm = plan.changes().stream()
            .filter(change -> change.kind() == ChangeKind.NEW_TERM).findFirst().orElseThrow();
        assertThat(newTerm.cells()).containsEntry("name", "客户")
            .containsEntry("description", "买家")
            .containsEntry("aliases", "客户,买方")
            .containsEntry("links", "public.orders,public.orders.status");
        Change metricRequirement = plan.changes().stream()
            .filter(change -> change.kind() == ChangeKind.METRIC_REQUIREMENT).findFirst().orElseThrow();
        assertThat(metricRequirement.cells()).containsEntry("code", "gmv")
            .containsEntry("name", "GMV")
            .containsEntry("description", "成交额")
            .containsEntry("aliases", "成交总额")
            .containsEntry("owner", "数据组")
            .containsEntry("grain", "day")
            .containsEntry("fact_table", "public.orders")
            .doesNotContainKeys("sql", "sql_template");

        assertThat(plan.skips()).extracting(Skip::sheet, Skip::rowNumber, Skip::field, Skip::reason)
            .containsExactlyInAnyOrder(
                tuple(Sheet.VALUE, 11, null, Reason.TARGET_COLUMN_NOT_FOUND),
                tuple(Sheet.VALUE, 12, null, Reason.DUPLICATE_KEY),
                tuple(Sheet.TERM, 14, null, Reason.DUPLICATE_KEY),
                tuple(Sheet.TERM, 15, "links", Reason.LINK_TARGET_NOT_FOUND),
                tuple(Sheet.METRIC, 17, null, Reason.DUPLICATE_KEY),
                tuple(Sheet.TABLE, 18, null, Reason.NEW_ROW_NOT_ALLOWED),
                tuple(Sheet.METRIC, 19, "sql_template", Reason.UNKNOWN_FIELD),
                tuple(Sheet.VALUE, 20, null, Reason.BLANK_KEY),
                tuple(Sheet.METRIC, 21, "name", Reason.BLANK_KEY)
            );
    }

    @Test
    @DisplayName("term links are deduplicated, add-only and must reference visible tables or columns")
    void termLinksAreAddOnly() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers"),
            row(Sheet.COLUMN, 4, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar"),
            row(Sheet.COLUMN, 5, "c2", "schema", "public", "table", "customers", "column", "id",
                "data_type", "bigint"),
            row(Sheet.TERM, 6, "term1", "name", "订单", "links", "public.orders"),
            row(Sheet.TERM, 7, "term2", "name", "客户", "links", "public.orders,public.customers"),
            row(Sheet.TERM, 8, "term3", "name", "状态", "links", "public.orders"),
            row(Sheet.TERM, 9, "term4", "name", "编号", "links", "public.orders")
        );
        List<Row> current = baseline;
        List<Row> readback = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers"),
            row(Sheet.COLUMN, 4, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar"),
            row(Sheet.COLUMN, 5, "c2", "schema", "public", "table", "customers", "column", "id",
                "data_type", "bigint"),
            row(Sheet.TERM, 6, "term1", "name", "订单",
                "links", "public.orders，public.orders.status、public.orders"),
            row(Sheet.TERM, 7, "term2", "name", "客户", "links", "public.orders"),
            row(Sheet.TERM, 8, "term3", "name", "状态", "links", "public.orders,bad.link.syntax.extra"),
            row(Sheet.TERM, 9, "term4", "name", "编号", "links", "public.orders,public.customers.missing")
        );

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).extracting(Change::sheet, Change::rowId, Change::field, Change::oldValue,
                Change::newValue)
            .containsExactly(tuple(Sheet.TERM, "term1", "links", "public.orders",
                "public.orders,public.orders.status"));
        assertThat(plan.skips()).extracting(Skip::rowNumber, Skip::rowId, Skip::field, Skip::reason,
                Skip::oldValue, Skip::newValue)
            .containsExactlyInAnyOrder(
                tuple(7, "term2", "links", Reason.LINK_REMOVAL_NOT_ALLOWED,
                    "public.orders,public.customers", "public.orders"),
                tuple(8, "term3", "links", Reason.INVALID_LINK, "public.orders", "bad.link.syntax.extra"),
                tuple(9, "term4", "links", Reason.LINK_TARGET_NOT_FOUND, "public.orders",
                    "public.customers.missing")
            );
    }

    @Test
    @DisplayName("replanning after applying the plan produces no duplicate changes")
    void duplicateSubmissionIsIdempotent() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "base"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers", "description", "base"),
            row(Sheet.COLUMN, 4, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar", "description", "base"),
            row(Sheet.TERM, 5, "term1", "name", "客户", "description", "base", "links", "public.orders"),
            row(Sheet.METRIC, 6, "m1", "code", "gmv", "name", "GMV", "description", "base", "owner", "o",
                "grain", "day", "fact_table", "public.orders")
        );
        List<Row> current = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "base"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers", "description", "system"),
            row(Sheet.COLUMN, 4, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar", "description", "base"),
            row(Sheet.TERM, 5, "term1", "name", "客户", "description", "base", "links", "public.orders"),
            row(Sheet.METRIC, 6, "m1", "code", "gmv", "name", "GMV", "description", "base", "owner", "o",
                "grain", "day", "fact_table", "public.orders")
        );
        List<Row> readback = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "new"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers", "description", "excel"),
            row(Sheet.COLUMN, 4, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar", "description", "base"),
            row(Sheet.TERM, 5, "term1", "name", "客户", "description", "new term", "links", "public.orders"),
            row(Sheet.METRIC, 6, "m1", "code", "gmv", "name", "GMV", "description", "new metric",
                "owner", "o", "grain", "day", "fact_table", "public.orders"),
            row(Sheet.VALUE, 10, "", "schema", "public", "table", "orders", "column", "status",
                "value", "NEW", "synonyms", "新"),
            row(Sheet.TERM, 11, "", "name", "供应商", "description", "供方", "links", "public.orders"),
            row(Sheet.METRIC, 12, "", "code", "margin", "name", "毛利", "description", "毛利额",
                "grain", "day", "fact_table", "public.orders")
        );

        Plan first = plan(current, readback, baseline);

        assertThat(first.changes()).extracting(Change::kind, Change::rowNumber, Change::field)
            .containsExactlyInAnyOrder(
                tuple(ChangeKind.FIELD, 2, "description"),
                tuple(ChangeKind.FIELD, 5, "description"),
                tuple(ChangeKind.FIELD, 6, "description"),
                tuple(ChangeKind.NEW_VALUE, 10, null),
                tuple(ChangeKind.NEW_TERM, 11, null),
                tuple(ChangeKind.METRIC_REQUIREMENT, 12, null)
            );
        assertThat(first.skips()).extracting(Skip::rowNumber, Skip::rowId, Skip::reason)
            .containsExactly(tuple(3, "t2", Reason.CONFLICT));

        List<Row> updated = new ArrayList<>();
        for (Row row : current) {
            Map<String, String> cells = new LinkedHashMap<>(row.cells());
            for (Change change : first.changes()) {
                if (change.kind() == ChangeKind.FIELD && row.sheet() == change.sheet()
                    && row.rowId().equals(change.rowId())) {
                    cells.put(change.field(), change.newValue());
                }
            }
            updated.add(new Row(row.sheet(), row.rowNumber(), row.rowId(), cells));
        }
        int generated = 100;
        for (Change change : first.changes()) {
            if (change.kind() != ChangeKind.FIELD) {
                updated.add(new Row(change.sheet(), change.rowNumber(), "gen-" + generated++, change.cells()));
            }
        }

        Plan second = plan(updated, readback, baseline);

        assertThat(second.changes()).isEmpty();
        assertThat(second.skips()).extracting(Skip::rowNumber, Skip::reason)
            .containsExactlyInAnyOrder(
                tuple(3, Reason.CONFLICT),
                tuple(12, Reason.DUPLICATE_KEY)
            );
    }

    @Test
    @DisplayName("reimporting new values and terms with normalized matching content is already applied")
    void reimportNormalizedNewRowsAreAlreadyApplied() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar"),
            row(Sheet.VALUE, 4, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "已付"),
            row(Sheet.TERM, 5, "term1", "name", "订单", "description", "订单术语",
                "links", "public.orders"));
        List<Row> readback = new ArrayList<>(baseline);
        readback.add(row(Sheet.VALUE, 10, "", "schema", "public", "table", "orders", "column", "status",
            "value", "NEW", "synonyms", "新， 新值、新"));
        readback.add(row(Sheet.TERM, 11, "", "name", "客户", "description", "买家",
            "aliases", "客户，买方", "links", "public.orders, public.orders.status"));
        readback.add(row(Sheet.METRIC, 12, "", "code", "margin", "name", "毛利"));

        Plan first = plan(baseline, readback, baseline);
        assertThat(first.changes()).extracting(Change::kind, Change::rowNumber)
            .containsExactly(
                tuple(ChangeKind.NEW_VALUE, 10),
                tuple(ChangeKind.NEW_TERM, 11),
                tuple(ChangeKind.METRIC_REQUIREMENT, 12));

        List<Row> current = new ArrayList<>(baseline);
        current.add(row(Sheet.VALUE, 10, "gen-value", "schema", "public", "table", "orders",
            "column", "status", "value", "NEW", "synonyms", "新值,新"));
        current.add(row(Sheet.TERM, 11, "gen-term", "name", "客户", "description", "买家",
            "aliases", "买方,客户", "links", "public.orders.status,public.orders"));

        Plan second = plan(current, readback, baseline);

        assertThat(second.changes()).extracting(Change::kind, Change::rowNumber)
            .containsExactly(tuple(ChangeKind.METRIC_REQUIREMENT, 12));
        assertThat(second.skips()).isEmpty();
    }

    @Test
    @DisplayName("reimport skips mismatches, duplicate keys, unknown targets and baseline objects")
    void reimportSkipsMismatchesAndUnsafeMatches() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar"),
            row(Sheet.VALUE, 4, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "已付"),
            row(Sheet.TERM, 5, "term1", "name", "订单", "description", "订单术语",
                "links", "public.orders"),
            row(Sheet.TERM, 6, "term-deleted", "name", "已删", "description", "旧术语",
                "links", "public.orders"));
        List<Row> current = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar"),
            row(Sheet.VALUE, 4, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "已付"),
            row(Sheet.VALUE, 7, "gen-new", "schema", "public", "table", "orders", "column", "status",
                "value", "NEW", "synonyms", "已存"),
            row(Sheet.TERM, 5, "term1", "name", "订单", "description", "订单术语",
                "links", "public.orders"),
            row(Sheet.TERM, 8, "gen-customer", "name", "客户", "description", "已存说明",
                "aliases", "买方", "links", "public.orders"),
            row(Sheet.TERM, 9, "gen-link", "name", "链接术语", "description", "说明",
                "links", "public.orders"),
            row(Sheet.TERM, 10, "gen-dup-1", "name", "重名", "description", "甲", "links", "public.orders"),
            row(Sheet.TERM, 11, "gen-dup-2", "name", "重名", "description", "甲", "links", "public.orders"));
        List<Row> readback = new ArrayList<>(baseline);
        readback.addAll(List.of(
            row(Sheet.VALUE, 15, "", "schema", "public", "table", "orders", "column", "status",
                "value", "NEW", "synonyms", "不同"),
            row(Sheet.TERM, 16, "", "name", "客户", "description", "不同说明", "aliases", "买方",
                "links", "public.orders"),
            row(Sheet.TERM, 17, "", "name", "链接术语", "description", "说明",
                "links", "public.orders,public.orders.status"),
            row(Sheet.TERM, 18, "", "name", "重名", "description", "甲", "links", "public.orders"),
            row(Sheet.VALUE, 20, "", "schema", "public", "table", "orders", "column", "status",
                "value", "DUP", "synonyms", "一"),
            row(Sheet.VALUE, 21, "", "schema", "public", "table", "orders", "column", "status",
                "value", "DUP", "synonyms", "一"),
            row(Sheet.VALUE, 22, "", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "已付"),
            row(Sheet.TERM, 23, "", "name", "订单", "description", "订单术语", "links", "public.orders"),
            row(Sheet.TERM, 24, "", "name", "已删", "description", "旧术语", "links", "public.orders"),
            row(Sheet.VALUE, 25, "", "schema", "public", "table", "orders", "column", "missing",
                "value", "X"),
            row(Sheet.VALUE, 26, "", "schema", "public", "table", "orders", "column", "status",
                "value", "NEW2", "synonyms", "新2")));

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).extracting(Change::kind, Change::sheet, Change::rowNumber, Change::naturalKey)
            .containsExactly(tuple(ChangeKind.NEW_VALUE, Sheet.VALUE, 26, "public.orders.status=NEW2"));
        assertThat(plan.skips()).extracting(Skip::sheet, Skip::rowNumber, Skip::reason)
            .containsExactlyInAnyOrder(
                tuple(Sheet.TERM, 6, Reason.ROW_MISSING),
                tuple(Sheet.VALUE, 15, Reason.DUPLICATE_KEY),
                tuple(Sheet.TERM, 16, Reason.DUPLICATE_KEY),
                tuple(Sheet.TERM, 17, Reason.DUPLICATE_KEY),
                tuple(Sheet.TERM, 18, Reason.DUPLICATE_KEY),
                tuple(Sheet.VALUE, 20, Reason.DUPLICATE_KEY),
                tuple(Sheet.VALUE, 21, Reason.DUPLICATE_KEY),
                tuple(Sheet.VALUE, 22, Reason.DUPLICATE_KEY),
                tuple(Sheet.TERM, 23, Reason.DUPLICATE_KEY),
                tuple(Sheet.TERM, 24, Reason.DUPLICATE_KEY),
                tuple(Sheet.VALUE, 25, Reason.TARGET_COLUMN_NOT_FOUND));
    }

    @Test
    @DisplayName("extra cell keys and rows gone from current are skipped without writes")
    void unknownFieldsAndMissingCurrentRowsAreSkipped() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "base"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers", "description", "base")
        );
        List<Row> current = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "base")
        );
        List<Row> readback = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "new",
                "sql_template", "select * from orders"),
            row(Sheet.TABLE, 3, "t2", "schema", "public", "table", "customers", "description", "edit")
        );

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).isEmpty();
        assertThat(plan.skips()).extracting(Skip::rowNumber, Skip::rowId, Skip::field, Skip::reason)
            .containsExactlyInAnyOrder(
                tuple(2, "t1", "sql_template", Reason.UNKNOWN_FIELD),
                tuple(3, "t2", null, Reason.ROW_MISSING)
            );
    }

    @Test
    @DisplayName("links apply only Excel additions relative to baseline and never restore system deletions")
    void linksApplyOnlyExcelAdditions() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "order"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "order", "column", "state",
                "data_type", "varchar"),
            row(Sheet.COLUMN, 4, "c2", "schema", "public", "table", "order", "column", "amount",
                "data_type", "decimal"),
            row(Sheet.TERM, 5, "term-deleted", "name", "已删链接", "links", "public.order"),
            row(Sheet.TERM, 6, "term-added", "name", "新增链接", "links", "public.order"),
            row(Sheet.TERM, 7, "term-both", "name", "双方改动", "links", "public.order"),
            row(Sheet.TERM, 8, "term-untouched", "name", "未改回导", "links", "public.order")
        );
        List<Row> current = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "order"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "order", "column", "state",
                "data_type", "varchar"),
            row(Sheet.COLUMN, 4, "c2", "schema", "public", "table", "order", "column", "amount",
                "data_type", "decimal"),
            row(Sheet.TERM, 5, "term-deleted", "name", "已删链接", "links", ""),
            row(Sheet.TERM, 6, "term-added", "name", "新增链接", "links", ""),
            row(Sheet.TERM, 7, "term-both", "name", "双方改动", "links", "public.order,public.order.amount"),
            row(Sheet.TERM, 8, "term-untouched", "name", "未改回导", "links", "public.order")
        );
        List<Row> readback = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "order"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "order", "column", "state",
                "data_type", "varchar"),
            row(Sheet.COLUMN, 4, "c2", "schema", "public", "table", "order", "column", "amount",
                "data_type", "decimal"),
            row(Sheet.TERM, 5, "term-deleted", "name", "已删链接", "links", "public.order"),
            row(Sheet.TERM, 6, "term-added", "name", "新增链接", "links", "public.order,public.order.state"),
            row(Sheet.TERM, 7, "term-both", "name", "双方改动", "links", "public.order,public.order.state"),
            row(Sheet.TERM, 8, "term-untouched", "name", "未改回导", "links", "public.order")
        );

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).extracting(Change::sheet, Change::rowId, Change::field,
                Change::oldValue, Change::newValue)
            .containsExactlyInAnyOrder(
                tuple(Sheet.TERM, "term-added", "links", "", "public.order.state"),
                tuple(Sheet.TERM, "term-both", "links", "public.order,public.order.amount",
                    "public.order,public.order.amount,public.order.state")
            );
        assertThat(plan.skips()).isEmpty();
    }

    @Test
    @DisplayName("historical duplicate terms and code values in current, baseline or file are skipped")
    void duplicateNaturalKeysAreSkippedAsAmbiguousMatch() {
        List<Row> baseline = List.of(
            row(Sheet.VALUE, 2, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "old1"),
            row(Sheet.VALUE, 3, "v2", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "old2"),
            row(Sheet.VALUE, 4, "v3", "schema", "public", "table", "orders", "column", "status",
                "value", "NEW", "synonyms", "a"),
            row(Sheet.VALUE, 5, "v4", "schema", "public", "table", "orders", "column", "status",
                "value", "NEW", "synonyms", "b"),
            row(Sheet.VALUE, 6, "v5", "schema", "public", "table", "orders", "column", "status",
                "value", "OPEN", "synonyms", "未结"),
            row(Sheet.TERM, 7, "term-u", "name", "唯一术语", "description", "base")
        );
        List<Row> current = List.of(
            row(Sheet.VALUE, 2, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "old1"),
            row(Sheet.VALUE, 3, "v2", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "old2"),
            row(Sheet.VALUE, 4, "v3", "schema", "public", "table", "orders", "column", "status",
                "value", "NEW", "synonyms", "a"),
            row(Sheet.VALUE, 6, "v5", "schema", "public", "table", "orders", "column", "status",
                "value", "OPEN", "synonyms", "未结"),
            row(Sheet.TERM, 7, "term-u", "name", "唯一术语", "description", "base")
        );
        List<Row> readback = List.of(
            row(Sheet.VALUE, 2, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "changed1"),
            row(Sheet.VALUE, 3, "v2", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "old2"),
            row(Sheet.VALUE, 4, "v3", "schema", "public", "table", "orders", "column", "status",
                "value", "NEW", "synonyms", "changed3"),
            row(Sheet.VALUE, 6, "v5", "schema", "public", "table", "orders", "column", "status",
                "value", "OPEN", "synonyms", "开启"),
            row(Sheet.VALUE, 8, "copy-v", "schema", "public", "table", "orders", "column", "status",
                "value", "OPEN", "synonyms", "x"),
            row(Sheet.TERM, 7, "term-u", "name", "唯一术语", "description", "changed"),
            row(Sheet.TERM, 9, "copy", "name", "唯一术语", "description", "x")
        );

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).isEmpty();
        assertThat(plan.skips()).extracting(Skip::rowNumber, Skip::rowId, Skip::field, Skip::reason)
            .containsExactlyInAnyOrder(
                tuple(2, "v1", null, Reason.AMBIGUOUS_MATCH),
                tuple(3, "v2", null, Reason.AMBIGUOUS_MATCH),
                tuple(4, "v3", null, Reason.AMBIGUOUS_MATCH),
                tuple(0, "v4", null, Reason.ROW_DELETED_IGNORED),
                tuple(6, "v5", null, Reason.AMBIGUOUS_MATCH),
                tuple(8, "copy-v", null, Reason.UNKNOWN_ROW),
                tuple(7, "term-u", null, Reason.AMBIGUOUS_MATCH),
                tuple(9, "copy", null, Reason.UNKNOWN_ROW)
            );
    }

    @Test
    @DisplayName("blank schema rows match exact ownership and ambiguous links are skipped individually")
    void blankSchemaRowsMatchExactOwnershipAndLinksSkipAmbiguity() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t-empty", "schema", "", "table", "orders", "description", "无 schema"),
            row(Sheet.COLUMN, 3, "c-empty", "schema", "", "table", "orders", "column", "status",
                "data_type", "varchar"),
            row(Sheet.TABLE, 4, "t-public", "schema", "public", "table", "orders", "description", "public"),
            row(Sheet.TABLE, 5, "t-ambig", "schema", "orders", "table", "status",
                "description", "schema orders"),
            row(Sheet.COLUMN, 6, "c-amount", "schema", "", "table", "orders", "column", "amount",
                "data_type", "decimal"),
            row(Sheet.TERM, 7, "term1", "name", "链路", "links", "orders"),
            row(Sheet.VALUE, 8, "v-empty", "schema", "", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "已付")
        );
        List<Row> current = baseline;
        List<Row> readback = new ArrayList<>(List.of(
            row(Sheet.TABLE, 2, "t-empty", "schema", "", "table", "orders", "description", "已填写"),
            row(Sheet.COLUMN, 3, "c-empty", "schema", "", "table", "orders", "column", "status",
                "data_type", "varchar"),
            row(Sheet.TABLE, 4, "t-public", "schema", "public", "table", "orders",
                "description", "public changed"),
            row(Sheet.TABLE, 5, "t-ambig", "schema", "orders", "table", "status",
                "description", "schema orders"),
            row(Sheet.COLUMN, 6, "c-amount", "schema", "", "table", "orders", "column", "amount",
                "data_type", "decimal"),
            row(Sheet.TERM, 7, "term1", "name", "链路", "links", "orders，orders.amount、orders.status"),
            row(Sheet.VALUE, 8, "v-empty", "schema", "", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "已付，付清")
        ));
        readback.add(row(Sheet.VALUE, 20, "", "schema", "", "table", "orders", "column", "status",
            "value", "NEW", "synonyms", "新"));
        readback.add(row(Sheet.VALUE, 21, "", "schema", "sales", "table", "orders", "column", "status",
            "value", "NEW2"));
        readback.add(row(Sheet.TERM, 22, "", "name", "空Schema术语", "links", "orders.amount,orders.status"));

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).extracting(Change::kind, Change::sheet, Change::rowId, Change::naturalKey,
                Change::field, Change::oldValue, Change::newValue)
            .containsExactlyInAnyOrder(
                tuple(ChangeKind.FIELD, Sheet.TABLE, "t-empty", "orders", "description",
                    "无 schema", "已填写"),
                tuple(ChangeKind.FIELD, Sheet.TABLE, "t-public", "public.orders", "description",
                    "public", "public changed"),
                tuple(ChangeKind.FIELD, Sheet.VALUE, "v-empty", "orders.status=PAID", "synonyms",
                    "已付", "已付,付清"),
                tuple(ChangeKind.FIELD, Sheet.TERM, "term1", "链路", "links",
                    "orders", "orders,orders.amount"),
                tuple(ChangeKind.NEW_VALUE, Sheet.VALUE, "", "orders.status=NEW", null, null, null),
                tuple(ChangeKind.NEW_TERM, Sheet.TERM, "", "空Schema术语", null, null, null)
            );
        Change newTerm = plan.changes().stream()
            .filter(change -> change.rowNumber() == 22).findFirst().orElseThrow();
        assertThat(newTerm.cells()).containsEntry("name", "空Schema术语")
            .containsEntry("links", "orders.amount");
        assertThat(plan.skips()).extracting(Skip::rowNumber, Skip::rowId, Skip::field, Skip::reason,
                Skip::oldValue, Skip::newValue)
            .containsExactlyInAnyOrder(
                tuple(7, "term1", "links", Reason.AMBIGUOUS_MATCH, "orders", "orders.status"),
                tuple(21, "", null, Reason.TARGET_COLUMN_NOT_FOUND, null, "sales.orders.status=NEW2"),
                tuple(22, "", "links", Reason.AMBIGUOUS_MATCH, null, "orders.status")
            );
    }

    @Test
    @DisplayName("separator-only list cells keep stored aliases and synonyms unless [CLEAR] is explicit")
    void separatorOnlyListsKeepStoredValues() {
        List<Row> baseline = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "d",
                "aliases", "a,b"),
            row(Sheet.VALUE, 3, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "已付,未付"),
            row(Sheet.TERM, 4, "term1", "name", "客户", "description", "d", "aliases", "客户，买方",
                "links", "public.orders")
        );
        List<Row> current = baseline;
        List<Row> readback = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "d",
                "aliases", "，，、 , "),
            row(Sheet.VALUE, 3, "v1", "schema", "public", "table", "orders", "column", "status",
                "value", "PAID", "synonyms", "、、，"),
            row(Sheet.TERM, 4, "term1", "name", "客户", "description", "d", "aliases", "，、",
                "links", "， ，")
        );

        Plan plan = plan(current, readback, baseline);

        assertThat(plan.changes()).isEmpty();
        assertThat(plan.skips()).isEmpty();
    }

    private static Plan plan(List<Row> current, List<Row> readback, List<Row> baseline) {
        String metadata = SemanticWorkbookBaseline.issue(SUBJECT, DATASOURCE, baseline, KEY);
        return SemanticWorkbookPlanner.plan(current, new SemanticWorkbook(readback, metadata),
            SUBJECT, DATASOURCE, KEY);
    }

    private static SecretKey key(String material) {
        return new SecretKeySpec(material.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    private static Row row(Sheet sheet, int rowNumber, String rowId, String... pairs) {
        Map<String, String> cells = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            cells.put(pairs[index], pairs[index + 1]);
        }
        return new Row(sheet, rowNumber, rowId, cells);
    }
}
