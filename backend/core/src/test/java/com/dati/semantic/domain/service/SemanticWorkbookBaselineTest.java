package com.dati.semantic.domain.service;

import com.dati.common.JsonUtils;
import com.dati.semantic.domain.model.SemanticWorkbook;
import com.dati.semantic.domain.model.SemanticWorkbook.Row;
import com.dati.semantic.domain.model.SemanticWorkbook.Sheet;
import com.dati.semantic.domain.service.SemanticWorkbookBaseline.Baseline;
import com.dati.semantic.domain.service.SemanticWorkbookBaseline.BaselineException;
import com.dati.semantic.domain.service.SemanticWorkbookBaseline.Reason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("SemanticWorkbookBaseline tests")
class SemanticWorkbookBaselineTest {

    private static final SecretKey KEY = key("0123456789abcdef0123456789abcdef");

    @Test
    @DisplayName("issued metadata verifies and exposes the bound baseline rows")
    void issuesAndVerifiesBaseline() {
        List<Row> rows = List.of(
            row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders", "description", "订单表",
                "aliases", "订单，单据"),
            row(Sheet.COLUMN, 3, "c1", "schema", "public", "table", "orders", "column", "status",
                "data_type", "varchar", "extract_value_enabled", "true"),
            row(Sheet.TERM, 4, "term1", "name", "客户", "description", "买家")
        );

        String metadata = SemanticWorkbookBaseline.issue("subject-1", "datasource-1", rows, KEY);

        assertThat(metadata).isNotBlank();
        Baseline baseline = SemanticWorkbookBaseline.verify(
            new SemanticWorkbook(rows, metadata), "subject-1", "datasource-1", KEY);
        assertThat(baseline.subjectId()).isEqualTo("subject-1");
        assertThat(baseline.datasourceId()).isEqualTo("datasource-1");
        assertThat(baseline.formatVersion()).isEqualTo(SemanticWorkbookBaseline.FORMAT_VERSION);
        assertThat(baseline.rows()).hasSize(3);
        assertThat(baseline.rows().get(0).sheet()).isEqualTo(Sheet.TABLE);
        assertThat(baseline.rows().get(0).rowId()).isEqualTo("t1");
        assertThat(baseline.rows().get(0).naturalKey()).isEqualTo("public.orders");
        assertThat(baseline.rows().get(0).cells()).isEqualTo(rows.get(0).cells());
        assertThat(baseline.rows().get(1).naturalKey()).isEqualTo("public.orders.status");
        assertThat(baseline.rows().get(2).naturalKey()).isEqualTo("客户");
    }

    @Test
    @DisplayName("blank or missing schema keeps tables, columns and values distinct by exact ownership")
    void allowsNullableSchema() {
        List<Row> rows = List.of(
            row(Sheet.TABLE, 2, "t-empty", "schema", "", "table", "orders"),
            row(Sheet.COLUMN, 3, "c-empty", "table", "orders", "column", "status"),
            row(Sheet.VALUE, 4, "v-empty", "schema", "  ", "table", "orders", "column", "status",
                "value", "PAID"),
            row(Sheet.TABLE, 5, "t-public", "schema", "public", "table", "orders")
        );

        String metadata = SemanticWorkbookBaseline.issue("subject-1", "datasource-1", rows, KEY);
        Baseline baseline = SemanticWorkbookBaseline.verify(metadata, "subject-1", "datasource-1", KEY);

        assertThat(baseline.rows()).extracting(SemanticWorkbookBaseline.RowBaseline::naturalKey)
            .containsExactly("orders", "orders.status", "orders.status=PAID", "public.orders");
    }

    @Test
    @DisplayName("missing, malformed, tampered or wrongly signed metadata is rejected")
    void rejectsMissingAndUntrustedMetadata() {
        List<Row> rows = List.of(row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders"));
        String metadata = SemanticWorkbookBaseline.issue("subject-1", "datasource-1", rows, KEY);

        assertRejected(() -> SemanticWorkbookBaseline.verify(
            new SemanticWorkbook(rows, null), "subject-1", "datasource-1", KEY), Reason.MISSING);
        assertRejected(() -> SemanticWorkbookBaseline.verify("  ", "subject-1", "datasource-1", KEY),
            Reason.MISSING);
        assertRejected(() -> SemanticWorkbookBaseline.verify("not-a-token", "subject-1", "datasource-1", KEY),
            Reason.UNTRUSTED);
        assertRejected(() -> SemanticWorkbookBaseline.verify(metadata + ".extra", "subject-1", "datasource-1", KEY),
            Reason.UNTRUSTED);

        String[] parts = metadata.split("\\.");
        char first = parts[1].charAt(0) == 'A' ? 'B' : 'A';
        String tampered = parts[0] + "." + first + parts[1].substring(1);
        assertRejected(() -> SemanticWorkbookBaseline.verify(tampered, "subject-1", "datasource-1", KEY),
            Reason.UNTRUSTED);

        SecretKey otherKey = key("abcdef0123456789abcdef0123456789");
        assertRejected(() -> SemanticWorkbookBaseline.verify(metadata, "subject-1", "datasource-1", otherKey),
            Reason.UNTRUSTED);
    }

    @Test
    @DisplayName("metadata bound to another subject or datasource is rejected")
    void rejectsCrossSubjectAndDatasourceMetadata() {
        List<Row> rows = List.of(row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders"));
        String metadata = SemanticWorkbookBaseline.issue("subject-1", "datasource-1", rows, KEY);

        assertRejected(() -> SemanticWorkbookBaseline.verify(metadata, "subject-2", "datasource-1", KEY),
            Reason.SUBJECT_MISMATCH);
        assertRejected(() -> SemanticWorkbookBaseline.verify(metadata, "subject-1", "datasource-2", KEY),
            Reason.DATASOURCE_MISMATCH);
    }

    @Test
    @DisplayName("an unsupported format version is rejected even with a valid signature")
    void rejectsUnsupportedFormatVersion() throws Exception {
        String payload = JsonUtils.toJson(Map.of(
            "format_version", "semantic-workbook-v0",
            "subject_id", "subject-1",
            "datasource_id", "datasource-1",
            "rows", List.of()
        ));
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(KEY);
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String metadata = encoder.encodeToString(bytes) + "." + encoder.encodeToString(mac.doFinal(bytes));

        assertRejected(() -> SemanticWorkbookBaseline.verify(metadata, "subject-1", "datasource-1", KEY),
            Reason.UNSUPPORTED_VERSION);
    }

    @Test
    @DisplayName("issuing rejects incomplete or duplicate row identities and unusable keys")
    void rejectsInvalidBaselineInput() {
        assertRejected(() -> SemanticWorkbookBaseline.issue("subject-1", "datasource-1",
            List.of(row(Sheet.TABLE, 2, " ", "schema", "public", "table", "orders")), KEY),
            Reason.INVALID_BASELINE);
        assertRejected(() -> SemanticWorkbookBaseline.issue("subject-1", "datasource-1",
            List.of(
                row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders"),
                row(Sheet.TABLE, 3, "t1", "schema", "public", "table", "customers")
            ), KEY), Reason.INVALID_BASELINE);
        assertRejected(() -> SemanticWorkbookBaseline.issue("subject-1", "datasource-1",
            List.of(row(Sheet.TABLE, 2, "t1", "schema", "public")), KEY), Reason.INVALID_BASELINE);
        assertRejected(() -> SemanticWorkbookBaseline.issue("subject-1", "datasource-1",
            List.of(row(Sheet.METRIC, 2, "m1", "code", "gmv", "name", "GMV",
                "sql_template", "select 1")), KEY), Reason.INVALID_BASELINE);
        assertRejected(() -> SemanticWorkbookBaseline.issue("subject-1", "datasource-1",
            List.of(row(Sheet.TABLE, 2, "t1", "schema", "public", "table", "orders")), null),
            Reason.INVALID_KEY);
    }

    @Test
    @DisplayName("historical duplicate natural keys remain distinct baseline rows")
    void allowsDistinctRowsWithTheSameNaturalKey() {
        List<Row> rows = List.of(
            row(Sheet.TERM, 2, "term-1", "name", "收入", "description", "first"),
            row(Sheet.TERM, 3, "term-2", "name", "收入", "description", "second")
        );
        String metadata = SemanticWorkbookBaseline.issue("subject-1", "datasource-1", rows, KEY);

        Baseline baseline = SemanticWorkbookBaseline.verify(metadata, "subject-1", "datasource-1", KEY);

        assertThat(baseline.rows()).extracting(SemanticWorkbookBaseline.RowBaseline::rowId)
            .containsExactly("term-1", "term-2");
        assertThat(baseline.rows()).extracting(SemanticWorkbookBaseline.RowBaseline::naturalKey)
            .containsExactly("收入", "收入");
    }

    private static void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                       Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BaselineException.class,
            error -> assertThat(error.reason()).isEqualTo(reason));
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
