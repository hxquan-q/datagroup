package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.datasource.domain.model.ColumnDef;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.TableMetadataService;
import com.dati.datasource.domain.service.TableMetadataService.TableMeta;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceSnapshot.DataScopeDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.InAppSqlGuard.Inspection;
import com.dati.mcp.domain.service.InAppSqlGuard.SourceTable;
import com.dati.mcp.domain.service.PublishedToolDispatcher.VisibleScopes;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.repository.dao.SubjectDAO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("In-app SQL guard")
class InAppSqlGuardTest {
    private static final String DS = "ds";
    private final DataSourceService sources = mock(DataSourceService.class);
    private final TableMetadataService metadata = mock(TableMetadataService.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final SnapshotToolResolver resolver = new SnapshotToolResolver();
    private final InAppSqlGuard guard = new InAppSqlGuard(new ScopeValidator(mock(SubjectDAO.class)), sources, metadata,
        permissions, resolver, new QueryExecutionPipeline(500, 1024, 15, 500_000, null, null));
    private final SnapshotContent content = new SnapshotContent();

    @BeforeEach
    void setUp() {
        var source = TestFixtures.createTestDataSource();
        source.setName("Shop");
        source.setDefaultSchema("shop");
        when(sources.getDataSourceInternal(DS)).thenReturn(Optional.of(source));
        when(metadata.getTableMeta(any(), any(), any())).thenReturn(Optional.empty());
        table("orders", "id", "customer_id", "amount", "status", "created_at");
        table("customers", "id", "region", "phone");
        table("items", "id", "order_id", "qty");
        table("lines", "id", "workshop");
        content.setDataScopes(List.of(subject("sales", "orders", "customers", "items", "unlisted"), subject("retail", "orders"),
            subject("factory", "lines", "items")));
        var user = new User();
        user.setId("reader");
        user.setRole(UserRole.USER);
        RequestContext.setUser(user);
    }

    @AfterEach
    void clear() {
        RequestContext.clear();
    }

    private void table(String name, String... columns) {
        when(metadata.getTableMeta(DS, "shop", name)).thenReturn(Optional.of(new TableMeta(name, "shop", name, null,
            List.of(), DS, Stream.of(columns).map(column -> new ColumnDef(column, "VARCHAR", null, List.of(), List.of("sample"))).toList())));
    }

    private static DataScopeDraft subject(String id, String... tables) {
        return new DataScopeDraft("service", McpDataScopeType.SUBJECT, id, McpDataScopeAccessMode.IMPORTED_TABLES, List.of(),
            Stream.of(tables).map(table -> new McpResolvedTable(DS, "shop", table)).toList());
    }

    private VisibleScopes visible(String... subjects) {
        var ids = List.of(subjects);
        return new VisibleScopes(false, resolver.buildScopeItems("service", content).stream()
            .filter(scope -> ids.contains(scope.getReferenceId())).toList(), ids);
    }

    private Inspection inspect(String sql) {
        return guard.inspect("service", content, visible("sales", "retail"), DS, sql, null);
    }

    private void assertRefused(ToolError error, String sql) {
        assertThatThrownBy(() -> inspect(sql)).as(sql).isInstanceOfSatisfying(ToolExecuteException.class,
            e -> assertThat(e.getToolError()).as(e.getMessage()).isEqualTo(error));
    }

    private static MetricDraft protectedMetric(String subject, String fact, MetricDimension dimension) {
        return new MetricDraft("m-" + fact, subject, DS, "code", "Secret metric", null, List.of(), null, null, null, "UTC",
            List.of(dimension.getName()), List.of(dimension), "SUM(amount)", null, null, dimension.getName(), "shop", fact,
            null, List.of(), 10, 10, 1);
    }

    @Test
    void reportsTablesAndEveryVisibleSubjectThatContainsThem() {
        var found = inspect("SELECT status, SUM(amount) AS total FROM orders GROUP BY status");
        assertThat(found.dataSourceName()).isEqualTo("Shop");
        assertThat(found.tables()).containsExactly("shop.orders");
        assertThat(found.subjects()).containsExactlyInAnyOrder("sales", "retail");
        assertThat(found.subjectCovered()).isTrue();
    }

    @Test
    void aTableReachedOnlyThroughADataSourceScopeHasNoSubject() {
        content.setDataScopes(List.of(new DataScopeDraft("service", McpDataScopeType.DATA_SOURCE, DS,
            McpDataScopeAccessMode.SCHEMA_SCOPE, List.of("shop"))));
        var found = guard.inspect("service", content, new VisibleScopes(true,
            resolver.buildScopeItems("service", content), List.of()), DS, "SELECT amount FROM orders", null);
        assertThat(found.subjects()).isEmpty();
        assertThat(found.subjectCovered()).isFalse();
    }

    @Test
    void acceptsOneReadOnlyStatementOverPublishedTables() {
        assertRefused(ToolError.SQL_POLICY_VIOLATION, "SELECT id FROM orders; SELECT id FROM items");
        assertRefused(ToolError.SQL_POLICY_VIOLATION, "DELETE FROM orders");
        assertRefused(ToolError.PARAM_INVALID, "SELECT 1");
        assertRefused(ToolError.SCOPE_VIOLATION, "SELECT id FROM lines");
        assertRefused(ToolError.PARAM_MISSING, " ");
        assertThatThrownBy(() -> guard.inspect("service", content, visible("sales"), "other", "SELECT id FROM orders", null))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    @Test
    void tablesMustHaveBeenDescribedInThisTurn() {
        var described = Set.of(new SourceTable(DS, "shop", "ORDERS"));
        String join = "SELECT SUM(i.qty) FROM orders o JOIN items i ON i.order_id = o.id";
        assertThatThrownBy(() -> guard.inspect("service", content, visible("sales"), DS, join, described))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.TABLE_SCHEMA_REQUIRED))
            .hasMessageContaining("shop.items").hasMessageNotContaining("shop.orders");
        assertThatCode(() -> guard.inspect("service", content, visible("sales"), DS, "SELECT amount FROM orders", described))
            .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT phone FROM customers",
        "SELECT * FROM customers",
        "SELECT c.* FROM customers c",
        "SELECT o.id, c.* FROM orders o JOIN customers c ON c.id = o.customer_id",
        "SELECT c.PHONE AS x FROM customers c",
        "SELECT \"phone\" FROM customers",
        "SELECT `phone` FROM customers",
        "WITH q AS (SELECT phone AS p FROM customers) SELECT p FROM q",
        "WITH q AS (SELECT * FROM customers) SELECT id FROM q",
        "SELECT id FROM customers WHERE phone LIKE '138%'",
        "SELECT CONCAT('x', LEFT(phone, 3)) FROM customers",
        "SELECT id FROM customers ORDER BY phone",
        "SELECT id FROM orders ORDER BY (SELECT MAX(phone) FROM customers)",
        "SELECT COUNT(*) FROM customers GROUP BY phone",
        "SELECT COUNT(*) FROM customers HAVING MAX(phone) > '1'",
        "SELECT SUM(id) OVER (PARTITION BY phone) FROM customers",
        "SELECT SUM(id) OVER w FROM customers WINDOW w AS (ORDER BY phone)",
        "SELECT o.id FROM orders o JOIN customers c ON c.phone = o.status",
        "SELECT o.id FROM orders o WHERE EXISTS (SELECT 1 FROM customers c WHERE c.phone = o.status)",
        "SELECT id FROM orders UNION ALL SELECT phone FROM customers",
        "SELECT id FROM customers WHERE created_at > NOW() - INTERVAL phone DAY"
    })
    @DisplayName("a sensitive column is refused wherever it appears")
    void sensitiveColumns(String sql) {
        assertThatThrownBy(() -> inspect(sql)).as(sql).isInstanceOfSatisfying(ToolExecuteException.class,
            e -> assertThat(e.getToolError()).as(e.getMessage()).isIn(ToolError.SENSITIVE_COLUMN,
                ToolError.SQL_POLICY_VIOLATION, ToolError.COLUMN_UNRESOLVED));
    }

    @Test
    void ordinarySensitiveReadsNameTheReason() {
        assertRefused(ToolError.SENSITIVE_COLUMN, "SELECT phone FROM customers");
        assertRefused(ToolError.SENSITIVE_COLUMN, "SELECT * FROM customers");
        assertRefused(ToolError.SENSITIVE_COLUMN, "WITH q AS (SELECT * FROM customers) SELECT id FROM q");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT c FROM customers c",
        "SELECT TO_JSON(c) FROM customers c",
        "SELECT (c).phone FROM customers c",
        "SELECT TO_JSON(c.*) FROM customers c",
        "SELECT id FROM (TABLE customers) q",
        "SELECT o.id FROM orders o NATURAL JOIN customers c",
        "SELECT missing FROM orders",
        "SELECT o.region FROM orders o JOIN customers c ON c.id = o.customer_id",
        "SELECT x.amount FROM orders o",
        "SELECT amount FROM unlisted",
        // Only some databases read these as strings; others would run the subquery inside them.
        "SELECT q'{ ', (SELECT MAX(workshop) FROM lines), '}' FROM (SELECT id AS q FROM orders) t",
        "SELECT id, $$ , (SELECT MAX(workshop) FROM lines) $$ FROM orders",
        // MySQL reads \\' as an escaped quote, so its string ends elsewhere than the parser's.
        "SELECT id FROM orders WHERE status = '\\' AND status <> ' UNION SELECT phone FROM customers -- '",
        "SELECT QUERY_TO_XML('select phone from customers', true, true, '') FROM orders"
    })
    @DisplayName("what cannot be resolved from metadata is refused")
    void unresolvable(String sql) {
        assertThatThrownBy(() -> inspect(sql)).as(sql).isInstanceOfSatisfying(ToolExecuteException.class,
            e -> assertThat(e.getToolError()).as(e.getMessage()).isIn(ToolError.COLUMN_UNRESOLVED,
                ToolError.SQL_POLICY_VIOLATION, ToolError.SENSITIVE_COLUMN, ToolError.SCOPE_VIOLATION));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT * FROM orders",
        "SELECT o.*, c.region FROM orders o JOIN customers c ON c.id = o.customer_id",
        "WITH q AS (SELECT id, region FROM customers) SELECT * FROM q",
        "SELECT COUNT(*) AS name_count, COUNT(*) * 2 AS doubled FROM customers",
        "SELECT shop.orders.amount FROM shop.orders WHERE status = 'phone'",
        "WITH q(oid, n) AS (SELECT order_id, SUM(qty) FROM items GROUP BY order_id) SELECT o.id, q.n FROM orders o JOIN q ON q.oid = o.id",
        "SELECT TIMESTAMPDIFF(DAY, created_at, CURRENT_DATE) d FROM orders ORDER BY d",
        "SELECT CASE WHEN amount > 1 THEN 'a' ELSE 'b' END AS bucket, SUM(amount * 2) FROM orders GROUP BY bucket",
        "SELECT o.id FROM orders o WHERE o.customer_id IN (SELECT c.id FROM customers c WHERE c.region = 'N')"
    })
    void ordinaryQueriesPass(String sql) {
        assertThatCode(() -> inspect(sql)).as(sql).doesNotThrowAnyException();
    }

    private void businessTables() {
        table("customers", "id", "region", "phone", "name", "customer_name", "company_name");
        table("items", "id", "order_id", "qty", "name", "product_name", "org_name", "product_manager_name");
        table("orders", "id", "customer_id", "amount", "status", "created_at");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT product_name, org_name FROM items",
        "SELECT i.`product_name`, i.ORG_NAME FROM items i WHERE i.product_name LIKE 'A%' ORDER BY i.org_name",
        "SELECT name FROM items",
        "SELECT i.name, c.company_name FROM items i JOIN customers c ON c.id = i.id",
        "WITH q AS (SELECT i.name FROM items i JOIN customers c ON c.id = i.id) SELECT q.name FROM q",
        "WITH q AS (SELECT product_name, SUM(qty) AS n FROM items GROUP BY product_name) SELECT q.product_name, q.n FROM q",
        "SELECT * FROM (SELECT name FROM items) q",
        "SELECT UPPER(product_name) AS customer_label_name FROM items ORDER BY customer_label_name",
        "SELECT product_name AS name FROM items ORDER BY name",
        "SELECT COUNT(*) AS name_count FROM orders HAVING name_count > 0 ORDER BY name_count",
        "WITH q AS (SELECT status, COUNT(*) AS name_count FROM orders GROUP BY status) SELECT name_count FROM q",
        "SELECT i.product_name AS name FROM items i JOIN customers c ON c.id = i.id",
        "WITH q(name) AS (SELECT status FROM orders) SELECT q.name FROM q"
    })
    @DisplayName("names of business objects and aliases of allowed values pass")
    void businessNamesPass(String sql) {
        businessTables();
        assertThatCode(() -> inspect(sql)).as(sql).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "SELECT customer_name FROM customers",
        "SELECT name FROM customers",
        "SELECT c.name FROM customers c",
        "SELECT customer_name AS product_name FROM customers",
        "SELECT product_manager_name FROM items",
        "SELECT * FROM items",
        "WITH q AS (SELECT name AS product_name FROM customers) SELECT product_name FROM q",
        "SELECT id FROM customers WHERE name = 'x'",
        "SELECT CONCAT(product_name, product_manager_name) AS product_name FROM items",
        // The unqualified name could come from either table.
        "SELECT name FROM items i JOIN customers c ON c.id = i.id",
        "WITH q AS (SELECT name FROM items i JOIN customers c ON c.id = i.id) SELECT q.name FROM q",
        "SELECT q.name FROM (SELECT name FROM customers) q JOIN items i ON i.id = 1",
        // The alias does not stand for the column read next to it.
        "SELECT user_name, 1 AS user_name FROM orders",
        "SELECT id, 1 AS user_name FROM orders WHERE user_name = 'x'"
    })
    @DisplayName("names of people stay blocked, also behind aliases, CTEs and ambiguous references")
    void personNamesAreRefused(String sql) {
        businessTables();
        assertRefused(ToolError.SENSITIVE_COLUMN, sql);
    }

    @Test
    void aMissingNeutralNameIsReportedAsUnknownWithAllowedSuggestionsOnly() {
        table("items", "id", "product_name", "product_manager_name");
        assertThatThrownBy(() -> inspect("SELECT i.name FROM items i")).isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.COLUMN_UNRESOLVED))
            .hasMessageContaining("shop.items.product_name").hasMessageNotContaining("product_manager_name");
    }

    @Test
    void wildcardResultLabelsAreCheckedAgainstTheTablesTheyCameFrom() {
        businessTables();
        table("items", "id", "name", "product_name");
        var items = inspect("SELECT * FROM items");
        assertThatCode(() -> guard.checkResult(items, List.of("id", "name", "product_name"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.checkResult(items, List.of("id", "customer_name"))).hasMessageContaining("customer_name");
        assertThatThrownBy(() -> guard.checkResult(items, List.of("id", "姓名"))).hasMessageContaining("姓名");

        var mixed = inspect("SELECT o.*, i.name FROM orders o JOIN items i ON i.id = o.id");
        assertThatCode(() -> guard.checkResult(mixed, List.of("id", "amount", "name"))).doesNotThrowAnyException();
        // A second label of that name comes from a column the metadata of orders does not list.
        assertThatThrownBy(() -> guard.checkResult(mixed, List.of("id", "name", "name"))).hasMessageContaining("name");
    }

    @Test
    void anUnlistedSensitiveColumnReturnedByAWildcardIsRefused() {
        var found = inspect("SELECT * FROM orders");
        assertThatThrownBy(() -> guard.checkResult(found, List.of("id", "PASSWORD"))).hasMessageContaining("PASSWORD");
        assertThatCode(() -> guard.checkResult(found, List.of("id", "amount"))).doesNotThrowAnyException();
    }

    @Test
    void metricRestrictedTablesOfAnInvisibleSubjectAreRefusedWithoutNamingThem() {
        content.setMetrics(List.of(protectedMetric("factory", "items", new MetricDimension("workshop", "shop", "lines", "workshop", null))));
        content.setRelations(List.of(new TableRelationDraft("factory", "items", DS, "shop", "items", "id", "lines", DS, "shop",
            "lines", "id", "MANY_TO_ONE", null, 1)));
        assertThatThrownBy(() -> inspect("SELECT SUM(qty) FROM items")).isInstanceOfSatisfying(ToolExecuteException.class,
            e -> assertThat(e.getToolError()).isEqualTo(ToolError.USER_RESTRICTED_DATA))
            .hasMessageNotContainingAny("items", "lines", "workshop", "factory", "Secret metric");
        assertThatThrownBy(() -> guard.inspect("service", content, visible("factory"), DS, "SELECT workshop FROM lines", null))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                e -> assertThat(e.getToolError()).isEqualTo(ToolError.USER_RESTRICTED_DATA));
        assertThatCode(() -> inspect("SELECT SUM(amount) FROM orders")).doesNotThrowAnyException();

        when(permissions.isAdmin(any())).thenReturn(true);
        assertThatCode(() -> inspect("SELECT SUM(qty) FROM items")).doesNotThrowAnyException();
    }

    @Test
    void aPermissionPathThatCannotBeResolvedRestrictsTheWholeDataSource() {
        content.setMetrics(List.of(protectedMetric("factory", "items", new MetricDimension("workshop", "shop", "lines", "workshop", null))));
        assertRefused(ToolError.USER_RESTRICTED_DATA, "SELECT SUM(amount) FROM orders");
    }

    @Test
    void unknownColumnsSuggestCloseNamesFromTheReferencedTables() {
        assertThatThrownBy(() -> inspect("SELECT o.amout FROM orders o JOIN customers c ON c.id = o.customer_id"))
            .hasMessageContaining("o.amout").hasMessageContaining("Similar columns: shop.orders.amount")
            .hasMessageNotContaining("phone").hasMessageNotContaining("qty");
        var found = inspect("SELECT amount FROM orders");
        var error = guard.explain(new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR,
            "Column \"O.STATUSS\" not found; SQL statement:\nSELECT x FROM orders WHERE secret_policy = 1 [42122-1]"), found);
        assertThat(error.getToolError()).isEqualTo(ToolError.SQL_EXECUTION_ERROR);
        assertThat(error.getMessage()).contains("shop.orders.status").doesNotContain("secret_policy");
    }

    @Test
    void atMostFiveSuggestions() {
        table("orders", "amount1", "amount2", "amount3", "amount4", "amount5", "amount6", "amount7");
        assertThatThrownBy(() -> inspect("SELECT amount FROM orders")).satisfies(e ->
            assertThat(e.getMessage().split("shop\\.orders\\.")).hasSize(6));
    }

    @Test
    void sampleValuesOfSensitiveColumnsAreRemoved() {
        var columns = List.of(new ColumnDef("phone", "VARCHAR", null, List.of(), List.of("13800000000")),
            new ColumnDef("region", "VARCHAR", null, List.of(), List.of("North")));
        assertThat(guard.withoutProtectedSamples("customers", columns, false)).extracting(ColumnDef::sampleValues)
            .containsExactly(List.of(), List.of("North"));
        assertThat(guard.withoutProtectedSamples("customers", columns, true)).extracting(ColumnDef::sampleValues)
            .containsExactly(List.of(), List.of());
    }

    @Test
    void sampleValuesOfNamesFollowTheTable() {
        var columns = List.of(new ColumnDef("name", "VARCHAR", null, List.of(), List.of("sample")),
            new ColumnDef("product_name", "VARCHAR", null, List.of(), List.of("sample")),
            new ColumnDef("product_manager_name", "VARCHAR", null, List.of(), List.of("sample")));
        assertThat(guard.withoutProtectedSamples("products", columns, false)).extracting(ColumnDef::sampleValues)
            .containsExactly(List.of("sample"), List.of("sample"), List.of());
        assertThat(guard.withoutProtectedSamples("customers", columns, false)).extracting(ColumnDef::sampleValues)
            .containsExactly(List.of(), List.of("sample"), List.of());
    }

    @Test
    void aColumnTheDatabaseDoesNotHaveIsNotSuggestedAgain() {
        table("orders", "id", "amount", "amount_total");
        var error = guard.explain(new ToolExecuteException(ToolError.SQL_EXECUTION_ERROR,
            "Unknown column 'o.amount' in 'field list'"), inspect("SELECT o.amount FROM orders o"));
        assertThat(error.getMessage()).endsWith("Similar columns: shop.orders.amount_total.");
    }
}
