package com.dati.semantic.server.assembler;

import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Change;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.ChangeKind;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Plan;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Reason;
import com.dati.semantic.domain.service.SemanticWorkbookPlanner.Skip;
import com.dati.semantic.server.pojo.SemanticWorkbookPreview;
import com.dati.semantic.server.pojo.SemanticWorkbookPreview.NewMetricRequest;
import com.dati.semantic.server.pojo.SemanticWorkbookPreview.RowPreview;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DisplayName("SemanticWorkbookPreviewAssembler tests")
class SemanticWorkbookPreviewAssemblerTest {

    private final SemanticWorkbookPreviewAssembler assembler = new SemanticWorkbookPreviewAssembler();

    @Test
    @DisplayName("converts a plan to the frontend preview contract with deterministic rows and JSON")
    void convertsPlanToPreviewContract() {
        String token = "preview:token/α-42";
        List<String> warnings = List.of("共享对象将被更新", "第二行警告");
        List<Row> uploadedRows = List.of(
            row(Sheet.COLUMN, 8, "tech-column-id", "schema", "public", "table", "orders", "column",
                "status", "data_type", "varchar", "description", "状态", "aliases", "状态"),
            row(Sheet.TABLE, 10, "tech-table-id", "schema", "public", "table", "orders",
                "description", "订单表", "aliases", "a,b"),
            row(Sheet.VALUE, 5, "tech-value-id", "schema", "public", "table", "orders", "column",
                "status", "value", "PAID", "synonyms", "已付"),
            row(Sheet.TERM, 15, "tech-term-id", "name", "客户", "description", "旧说明",
                "aliases", "旧别名", "links", "public.orders"),
            row(Sheet.METRIC, 6, "tech-metric-id", "code", "gmv", "name", "GMV", "description", "旧口径",
                "owner", "数据组", "grain", "day", "fact_table", "public.orders"),
            row(Sheet.TABLE, 12, "tech-customers-id", "schema", "public", "table", "customers",
                "description", "客户表")
        );
        Plan plan = new Plan(List.of(
            new Change(ChangeKind.FIELD, Sheet.TERM, 15, "tech-term-id", "客户", "description",
                "旧说明", "新说明", Map.of()),
            new Change(ChangeKind.FIELD, Sheet.TERM, 15, "tech-term-id", "客户", "aliases",
                "旧别名", "新别名", Map.of()),
            new Change(ChangeKind.NEW_VALUE, Sheet.VALUE, 20, "", "public.orders.status=NEW",
                null, null, null, cells("schema", "public", "table", "orders", "column", "status",
                    "value", "NEW", "synonyms", "新,新增")),
            new Change(ChangeKind.NEW_TERM, Sheet.TERM, 21, "", "供应商",
                null, null, null, cells("name", "供应商", "description", "供方", "aliases", "供应商,厂商",
                    "links", "public.orders")),
            new Change(ChangeKind.METRIC_REQUIREMENT, Sheet.METRIC, 22, "", "margin",
                null, null, null, cells("code", "margin", "name", "毛利", "description", "毛利额")),
            new Change(ChangeKind.FIELD, Sheet.TABLE, 10, "tech-table-id", "public.orders", "description",
                "订单表", "订单主表", Map.of()),
            new Change(ChangeKind.FIELD, Sheet.COLUMN, 8, "tech-column-id", "public.orders.status", "description",
                "状态", "订单状态", Map.of()),
            new Change(ChangeKind.FIELD, Sheet.METRIC, 6, "tech-metric-id", "gmv", "description",
                "旧口径", "新口径", Map.of())
        ), List.of(
            new Skip(Sheet.TERM, 15, "tech-term-id", "客户", "aliases", Reason.CONFLICT, "旧别名", "冲突别名"),
            new Skip(Sheet.COLUMN, 8, "tech-column-id", "public.orders.status", "extract_value_enabled",
                Reason.READ_ONLY_FIELD, "true", "false"),
            new Skip(Sheet.VALUE, 5, "tech-value-id", "public.orders.status=PAID", "synonyms",
                Reason.AMBIGUOUS_MATCH, "已付", null),
            new Skip(Sheet.TABLE, 0, "tech-deleted-id", "public.deleted", null,
                Reason.ROW_DELETED_IGNORED, "public.deleted", null)
        ));

        SemanticWorkbookPreview preview = assembler.toPreview(token, uploadedRows, plan, warnings);

        assertThat(preview.previewToken()).isEqualTo(token);
        assertThat(preview.warnings()).containsExactly("共享对象将被更新", "第二行警告");
        assertThat(preview.newMetricRequests()).containsExactly(
            new NewMetricRequest("margin", "毛利", "毛利额"));
        assertThat(preview.rows()).extracting(RowPreview::sheet, RowPreview::rowNumber,
                RowPreview::objectName, RowPreview::action, RowPreview::field, RowPreview::oldValue,
                RowPreview::newValue, RowPreview::reason)
            .containsExactly(
                tuple("TABLE", 0, "public.deleted", "SKIP", null, "public.deleted", null,
                    "ROW_DELETED_IGNORED"),
                tuple("TABLE", 10, "public.orders", "UPDATE", "description", "订单表", "订单主表", null),
                tuple("TABLE", 12, "public.customers", "UNCHANGED", null, null, null, null),
                tuple("COLUMN", 8, "public.orders.status", "UPDATE", "description", "状态", "订单状态", null),
                tuple("COLUMN", 8, "public.orders.status", "SKIP", "extract_value_enabled", "true", "false",
                    "READ_ONLY_FIELD"),
                tuple("VALUE", 5, "public.orders.status=PAID", "SKIP", "synonyms", "已付", null,
                    "AMBIGUOUS_MATCH"),
                tuple("VALUE", 20, "public.orders.status=NEW", "CREATE", null, null,
                    "value=NEW; synonyms=新,新增", null),
                tuple("TERM", 15, "客户", "UPDATE", "description", "旧说明", "新说明", null),
                tuple("TERM", 15, "客户", "UPDATE", "aliases", "旧别名", "新别名", null),
                tuple("TERM", 15, "客户", "CONFLICT", "aliases", "旧别名", "冲突别名", "CONFLICT"),
                tuple("TERM", 21, "供应商", "CREATE", null, null,
                    "description=供方; aliases=供应商,厂商; links=public.orders", null),
                tuple("METRIC", 6, "gmv", "UPDATE", "description", "旧口径", "新口径", null)
            );
        assertThat(preview.rows()).extracting(RowPreview::action)
            .containsExactly("SKIP", "UPDATE", "UNCHANGED", "UPDATE", "SKIP", "SKIP", "CREATE",
                "UPDATE", "UPDATE", "CONFLICT", "CREATE", "UPDATE");

        String json = JsonUtils.toJson(preview);
        assertThat(json).doesNotContain("tech-");
        Map<String, Object> root = JsonUtils.toMap(json);
        assertThat(root).containsOnlyKeys("preview_token", "rows", "warnings", "new_metric_requests");
        assertThat(root.get("preview_token")).isEqualTo(token);
        assertThat(root.get("warnings")).isEqualTo(List.of("共享对象将被更新", "第二行警告"));
        List<Map<String, Object>> rowMaps = maps(root.get("rows"));
        assertThat(rowMaps).hasSize(12);
        assertThat(rowMaps.get(0)).containsOnlyKeys("sheet", "row_number", "object_name", "action",
            "field", "old_value", "new_value", "reason");
        assertThat(rowMaps.get(0)).containsEntry("sheet", "TABLE")
            .containsEntry("row_number", 0)
            .containsEntry("object_name", "public.deleted")
            .containsEntry("action", "SKIP")
            .containsEntry("reason", "ROW_DELETED_IGNORED");
        assertThat(rowMaps.get(11)).containsEntry("sheet", "METRIC")
            .containsEntry("row_number", 6)
            .containsEntry("action", "UPDATE");
        List<Map<String, Object>> metricMaps = maps(root.get("new_metric_requests"));
        assertThat(metricMaps).containsExactly(Map.of(
            "code", "margin", "name", "毛利", "description", "毛利额"));
        assertThat(JsonUtils.fromJson(json, SemanticWorkbookPreview.class)).isEqualTo(preview);
    }

    @Test
    @DisplayName("keeps per-field updates and conflicts on the same row separate and non-writable conflicts")
    void keepsPartialConflictsPerField() {
        List<Row> uploadedRows = List.of(
            row(Sheet.TABLE, 10, "table-stable", "schema", "public", "table", "orders",
                "description", "旧描述", "aliases", "旧别名")
        );
        Plan plan = new Plan(List.of(
            new Change(ChangeKind.FIELD, Sheet.TABLE, 10, "table-stable", "public.orders", "description",
                "旧描述", "新描述", Map.of())
        ), List.of(
            new Skip(Sheet.TABLE, 10, "table-stable", "public.orders", "aliases",
                Reason.CONFLICT, "旧别名", "新别名")
        ));

        SemanticWorkbookPreview preview = assembler.toPreview("partial-token", uploadedRows, plan, List.of());

        assertThat(preview.rows()).extracting(RowPreview::sheet, RowPreview::rowNumber, RowPreview::objectName,
                RowPreview::action, RowPreview::field, RowPreview::oldValue, RowPreview::newValue,
                RowPreview::reason)
            .containsExactly(
                tuple("TABLE", 10, "public.orders", "UPDATE", "description", "旧描述", "新描述", null),
                tuple("TABLE", 10, "public.orders", "CONFLICT", "aliases", "旧别名", "新别名", "CONFLICT")
            );
        assertThat(preview.rows()).extracting(RowPreview::action)
            .containsExactly("UPDATE", "CONFLICT");
    }

    @Test
    @DisplayName("deduplicates repeated records, preserves empty values and does not hide rows or expose ids")
    void handlesDuplicatesDeletedRowsEmptyValuesAndObjectFallback() {
        List<Row> uploadedRows = List.of(
            row(Sheet.TABLE, 7, "row-visible-7", "schema", "public", "table", "orders",
                "description", "旧描述", "aliases", "旧别名"),
            row(Sheet.TABLE, 7, "row-visible-7", "schema", "public", "table", "orders",
                "description", "旧描述", "aliases", "旧别名"),
            row(Sheet.TABLE, 8, "row-visible-8", "schema", "public", "table", "customers",
                "description", "客户表"),
            row(Sheet.TABLE, 8, "row-visible-8", "schema", "public", "table", "customers",
                "description", "客户表"),
            row(Sheet.COLUMN, 9, "row-visible-col-9", "schema", "public", "table", "orders",
                "column", "status", "data_type", "varchar", "description", "旧状态")
        );
        Change clear = new Change(ChangeKind.FIELD, Sheet.TABLE, 7, "row-visible-7", "public.orders",
            "description", "旧描述", "", Map.of());
        Plan plan = new Plan(List.of(clear, clear), List.of(
            new Skip(Sheet.TABLE, 7, "row-deleted-7", "public.old_seven", null,
                Reason.ROW_DELETED_IGNORED, "public.old_seven", null),
            new Skip(Sheet.TABLE, 8, "row-deleted-8", "public.old_eight", null,
                Reason.ROW_DELETED_IGNORED, "public.old_eight", null),
            new Skip(Sheet.COLUMN, 9, "row-visible-col-9", null, "description",
                Reason.BLANK_KEY, null, null)
        ));

        SemanticWorkbookPreview preview = assembler.toPreview("empty-token", uploadedRows, plan, List.of());

        assertThat(preview.rows()).extracting(RowPreview::sheet, RowPreview::rowNumber, RowPreview::objectName,
                RowPreview::action, RowPreview::field, RowPreview::oldValue, RowPreview::newValue,
                RowPreview::reason)
            .containsExactly(
                tuple("TABLE", 7, "public.orders", "UPDATE", "description", "旧描述", "", null),
                tuple("TABLE", 7, "public.old_seven", "SKIP", null, "public.old_seven", null,
                    "ROW_DELETED_IGNORED"),
                tuple("TABLE", 8, "public.old_eight", "SKIP", null, "public.old_eight", null,
                    "ROW_DELETED_IGNORED"),
                tuple("TABLE", 8, "public.customers", "UNCHANGED", null, null, null, null),
                tuple("COLUMN", 9, "public.orders.status", "SKIP", "description", null, null, "BLANK_KEY")
            );
        assertThat(preview.rows()).extracting(RowPreview::objectName)
            .doesNotContain("row-visible-7", "row-visible-8", "row-visible-col-9", "row-deleted-7",
                "row-deleted-8");
        String json = JsonUtils.toJson(preview);
        assertThat(json).doesNotContain("row-visible-", "row-deleted-");
        List<Map<String, Object>> rowMaps = maps(JsonUtils.toMap(json).get("rows"));
        assertThat(rowMaps.get(0)).containsEntry("new_value", "");
        assertThat(rowMaps.get(0).get("new_value")).isEqualTo("");
        assertThat(rowMaps.get(4)).containsEntry("field", "description")
            .containsEntry("old_value", null)
            .containsEntry("new_value", null);
    }

    @Test
    @DisplayName("routes new metric requirements separately and converts repeatedly without drift")
    void separatesMetricRequestsAndIsDeterministic() {
        List<Row> uploadedRows = List.of(
            row(Sheet.METRIC, 4, "metric-existing", "code", "gmv", "name", "GMV"),
            row(Sheet.METRIC, 9, "", "code", "margin", "name", "毛利"),
            row(Sheet.METRIC, 10, "", "code", "revenue", "name", "营收", "description", "按天汇总"),
            row(Sheet.TABLE, 6, "table-existing", "schema", "public", "table", "orders", "description", "订单表")
        );
        Change margin = new Change(ChangeKind.METRIC_REQUIREMENT, Sheet.METRIC, 9, "", "margin",
            null, null, null, cells("code", "margin", "name", "毛利"));
        Plan plan = new Plan(List.of(
            margin,
            margin,
            new Change(ChangeKind.METRIC_REQUIREMENT, Sheet.METRIC, 10, "", "revenue",
                null, null, null, cells("code", "revenue", "name", "营收", "description", "按天汇总"))
        ), List.of());
        List<String> warnings = List.of("提示");

        SemanticWorkbookPreview first = assembler.toPreview("metric-token", uploadedRows, plan, warnings);
        SemanticWorkbookPreview second = assembler.toPreview("metric-token", uploadedRows, plan, warnings);

        assertThat(first).isEqualTo(second);
        assertThat(JsonUtils.toJson(first)).isEqualTo(JsonUtils.toJson(second));
        assertThat(first.rows()).extracting(RowPreview::sheet, RowPreview::rowNumber,
                RowPreview::objectName, RowPreview::action, RowPreview::reason)
            .containsExactly(
                tuple("TABLE", 6, "public.orders", "UNCHANGED", null),
                tuple("METRIC", 4, "gmv", "UNCHANGED", null)
            );
        assertThat(first.newMetricRequests()).containsExactly(
            new NewMetricRequest("margin", "毛利", null),
            new NewMetricRequest("revenue", "营收", "按天汇总")
        );
        assertThat(first.rows()).extracting(RowPreview::action)
            .doesNotContain("CREATE", "UPDATE", "CONFLICT", "SKIP");
        Map<String, Object> root = JsonUtils.toMap(JsonUtils.toJson(first));
        List<Map<String, Object>> metricMaps = maps(root.get("new_metric_requests"));
        assertThat(metricMaps).hasSize(2);
        assertThat(metricMaps.get(0)).containsOnlyKeys("code", "name", "description")
            .containsEntry("code", "margin")
            .containsEntry("name", "毛利")
            .containsEntry("description", null);
        assertThat(metricMaps.get(1)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "code", "revenue", "name", "营收", "description", "按天汇总"));

        SemanticWorkbookPreview repeated = assembler.toPreview("metric-token-2", uploadedRows,
            new Plan(List.of(), List.of()), warnings);
        assertThat(repeated.rows()).extracting(RowPreview::sheet, RowPreview::rowNumber, RowPreview::action)
            .containsExactly(
                tuple("TABLE", 6, "UNCHANGED"),
                tuple("METRIC", 4, "UNCHANGED"),
                tuple("METRIC", 9, "UNCHANGED"),
                tuple("METRIC", 10, "UNCHANGED")
            );
        assertThat(repeated.newMetricRequests()).isEmpty();
        assertThat(repeated.rows()).extracting(RowPreview::action)
            .containsOnly("UNCHANGED");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object value) {
        return ((List<Object>) value).stream().map(SemanticWorkbookPreviewAssemblerTest::castMap).toList();
    }

    private static Map<String, String> cells(String... pairs) {
        Map<String, String> cells = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            cells.put(pairs[index], pairs[index + 1]);
        }
        return cells;
    }

    private static Row row(Sheet sheet, int rowNumber, String rowId, String... pairs) {
        return new Row(sheet, rowNumber, rowId, cells(pairs));
    }
}
