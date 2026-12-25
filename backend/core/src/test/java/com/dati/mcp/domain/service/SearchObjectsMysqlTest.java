package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.SearchObjectsArgs;
import com.dati.mcp.server.pojo.DbObjectSearch;
import com.dati.semantic.repository.dao.SubjectDAO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs against a disposable schema supplied by the caller or CI. */
@EnabledIfEnvironmentVariable(named = "DATI_TEST_MYSQL_URL", matches = "jdbc:mysql:.*")
class SearchObjectsMysqlTest {

    private DataSource source;
    private String prefix;
    private String schema;

    @BeforeEach
    void setUp() throws SQLException {
        source = new DataSource();
        source.setId("objects-" + UUID.randomUUID());
        source.setType(DbType.MYSQL);
        source.setJdbcUrl(System.getenv("DATI_TEST_MYSQL_URL"));
        source.setUsername(System.getenv().getOrDefault("DATI_TEST_MYSQL_USERNAME", "root"));
        source.setPassword(System.getenv().getOrDefault("DATI_TEST_MYSQL_PASSWORD", ""));
        prefix = "dso_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        try (Connection setup = DriverManager.getConnection(source.getJdbcUrl(), source.getUsername(), source.getPassword());
             Statement sql = setup.createStatement()) {
            source.setDefaultSchema(setup.getCatalog());
            schema = source.getDefaultSchema();
            assertThat(schema).as("test database in DATI_TEST_MYSQL_URL").isNotBlank();
            sql.execute("CREATE TABLE " + prefix + "_orders (id INT PRIMARY KEY, org_id INT) COMMENT 'sales orders'");
            sql.execute("CREATE TABLE " + prefix + "_secret (id INT PRIMARY KEY)");
            sql.execute("CREATE VIEW " + prefix + "_order_view AS SELECT id FROM " + prefix + "_orders");
            sql.execute("CREATE PROCEDURE " + prefix + "_Report(IN p_org INT, IN billNo VARCHAR(50)) COMMENT 'daily report'"
                + " BEGIN SELECT org_id, COUNT(*) FROM " + prefix + "_orders WHERE org_id = p_org GROUP BY org_id; END");
            sql.execute("CREATE FUNCTION " + prefix + "_fn(x INT) RETURNS INT DETERMINISTIC RETURN x + 1");
            sql.execute("CREATE TRIGGER " + prefix + "_trg BEFORE INSERT ON " + prefix + "_orders"
                + " FOR EACH ROW SET NEW.org_id = COALESCE(NEW.org_id, 0)");
            sql.execute("CREATE TRIGGER " + prefix + "_secret_trg BEFORE INSERT ON " + prefix + "_secret"
                + " FOR EACH ROW SET NEW.id = COALESCE(NEW.id, 0)");
            sql.execute("CREATE EVENT " + prefix + "_evt ON SCHEDULE EVERY 1 DAY STARTS '2030-01-01 00:00:00'"
                + " ENDS '2030-02-01 00:00:00' DISABLE COMMENT 'nightly purge'"
                + " DO DELETE FROM " + prefix + "_secret WHERE id < 0");
        }
    }

    @AfterEach
    void tearDown() throws SQLException {
        HikariPoolManager.close(new JdbcConnector(source));
        try (Connection setup = DriverManager.getConnection(source.getJdbcUrl(), source.getUsername(), source.getPassword());
             Statement sql = setup.createStatement()) {
            sql.execute("DROP EVENT IF EXISTS " + prefix + "_evt");
            sql.execute("DROP FUNCTION IF EXISTS " + prefix + "_fn");
            sql.execute("DROP PROCEDURE IF EXISTS " + prefix + "_Report");
            sql.execute("DROP VIEW IF EXISTS " + prefix + "_order_view");
            sql.execute("DROP TRIGGER IF EXISTS " + prefix + "_trg");
            sql.execute("DROP TRIGGER IF EXISTS " + prefix + "_secret_trg");
            sql.execute("DROP TABLE IF EXISTS " + prefix + "_secret, " + prefix + "_orders");
        }
    }

    @Test
    @DisplayName("finds scoped tables and views, all routines, scoped triggers, and events, with their DDL")
    void searchesObjectsOfTheTestSchema() {
        SearchObjectsExecutor executor = executor();
        McpServiceDataScope scope = importedScope(
            new McpResolvedTable(source.getId(), schema, prefix + "_orders"),
            new McpResolvedTable(source.getId(), schema, prefix + "_order_view"));

        var tables = search(executor, scope, "table", prefix, "summary", null, null);
        assertThat(tables.schema()).isEqualTo(schema);
        assertThat(tables.total()).isOne();
        assertThat(tables.objects()).singleElement().satisfies(table -> {
            assertThat(table.name()).isEqualTo(prefix + "_orders");
            assertThat(table.type()).isEqualTo("TABLE");
            assertThat(table.comment()).isEqualTo("sales orders");
            assertThat(table.ddl()).isNull();
        });
        assertThat(search(executor, scope, "table", "SALES ORDERS", "names", null, null).objects())
            .extracting(DbObjectSearch.DbObject::name).contains(prefix + "_orders").doesNotContain(prefix + "_secret");
        assertThat(search(executor, scope, "table", prefix + "%", "names", null, null).total()).isZero();

        var view = search(executor, scope, "view", prefix, "full_ddl", null, null);
        assertThat(view.objects()).singleElement().satisfies(object -> {
            assertThat(object.name()).isEqualTo(prefix + "_order_view");
            assertThat(object.type()).isEqualTo("VIEW");
            assertThat(object.ddl()).containsIgnoringCase("CREATE").containsIgnoringCase("VIEW");
        });

        var report = search(executor, scope, "routine", (prefix + "_report").toUpperCase(), "full_ddl", null, null);
        assertThat(report.objects()).singleElement().satisfies(routine -> {
            assertThat(routine.name()).isEqualTo(prefix + "_Report");
            assertThat(routine.type()).isEqualTo("PROCEDURE");
            assertThat(routine.comment()).isEqualTo("daily report");
            assertThat(routine.parameters()).isEqualTo("IN p_org int, IN billNo varchar(50)");
            assertThat(routine.ddl()).contains("CREATE").contains("PROCEDURE").contains("GROUP BY org_id");
            assertThat(routine.error()).isNull();
        });

        var routines = search(executor, scope, "routine", prefix, "summary", 1, 0);
        var nextPage = search(executor, scope, "routine", prefix, "summary", 1, 1);
        assertThat(routines.total()).isEqualTo(2);
        assertThat(nextPage.offset()).isOne();
        assertThat(List.of(routines.objects().getFirst().name(), nextPage.objects().getFirst().name()))
            .containsExactlyInAnyOrder(prefix + "_Report", prefix + "_fn");
        var function = routines.objects().getFirst().type().equals("FUNCTION")
            ? routines.objects().getFirst() : nextPage.objects().getFirst();
        assertThat(function.returns()).isEqualTo("int");
        assertThat(function.parameters()).isEqualTo("IN x int");

        var trigger = search(executor, scope, "trigger", prefix, "full_ddl", null, null);
        assertThat(trigger.objects()).singleElement().satisfies(object -> {
            assertThat(object.name()).isEqualTo(prefix + "_trg");
            assertThat(object.table()).isEqualTo(prefix + "_orders");
            assertThat(object.timing()).isEqualTo("BEFORE INSERT");
            assertThat(object.ddl()).contains("CREATE").contains("TRIGGER");
        });

        var event = search(executor, scope, "event", "nightly", "summary", null, null);
        assertThat(event.objects()).singleElement().satisfies(object -> {
            assertThat(object.name()).isEqualTo(prefix + "_evt");
            assertThat(object.schedule())
                .startsWith("EVERY 1 DAY STARTS 2030-01-01 00:00:00 ENDS 2030-02-01 00:00:00 (time zone ");
            assertThat(object.status()).isEqualTo("DISABLED");
            assertThat(object.comment()).isEqualTo("nightly purge");
        });

        var names = search(executor, scope, "routine", prefix, "names", null, null);
        assertThat(names.objects()).hasSize(2).allSatisfy(object -> {
            assertThat(object.schema()).isEqualTo(schema);
            assertThat(object.comment()).isNull();
            assertThat(object.parameters()).isNull();
            assertThat(object.ddl()).isNull();
        });
    }

    @Test
    @DisplayName("schema-wide scope without a schema argument searches the default schema")
    void schemaWideScopeWithoutSchemaArgumentSearchesDefaultSchema() {
        SearchObjectsExecutor executor = executor();
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(source.getId());
        scope.setAccessMode(McpDataScopeAccessMode.SCHEMA_SCOPE);
        scope.setAllowedSchemas(List.of(schema));

        var tables = search(executor, scope, "table", prefix, "names", null, null);
        assertThat(tables.schema()).isEqualTo(schema);
        assertThat(tables.objects()).extracting(DbObjectSearch.DbObject::name)
            .containsExactlyInAnyOrder(prefix + "_orders", prefix + "_secret");

        var routines = search(executor, scope, "routine", prefix, "summary", null, null);
        assertThat(routines.objects()).extracting(DbObjectSearch.DbObject::name)
            .containsExactlyInAnyOrder(prefix + "_Report", prefix + "_fn");

        var triggers = search(executor, scope, "trigger", prefix, "names", null, null);
        assertThat(triggers.objects()).extracting(DbObjectSearch.DbObject::name)
            .containsExactlyInAnyOrder(prefix + "_trg", prefix + "_secret_trg");
    }

    @Test
    @DisplayName("frozen table scope without a schema argument resolves the default schema")
    void frozenTableScopeWithoutSchemaArgumentResolvesDefaultSchema() {
        SearchObjectsExecutor executor = executor();
        McpServiceDataScope scope = importedScope(
            new McpResolvedTable(source.getId(), schema, prefix + "_orders"),
            new McpResolvedTable(source.getId(), schema, prefix + "_order_view"));

        var tables = search(executor, scope, "table", prefix, "names", null, null);
        assertThat(tables.total()).isOne();
        assertThat(tables.objects()).singleElement()
            .extracting(DbObjectSearch.DbObject::name).isEqualTo(prefix + "_orders");

        var triggers = search(executor, scope, "trigger", prefix, "names", null, null);
        assertThat(triggers.objects()).singleElement()
            .extracting(DbObjectSearch.DbObject::name).isEqualTo(prefix + "_trg");
    }

    @Test
    @DisplayName("rejects a schema outside the service data scope")
    void rejectsSchemaOutsideScope() {
        SearchObjectsExecutor executor = executor();
        McpServiceDataScope scope = importedScope(
            new McpResolvedTable(source.getId(), schema, prefix + "_orders"));
        String otherSchema = prefix + "_other";

        assertThatThrownBy(() -> search(executor, scope, "routine", prefix, "summary", null, null, otherSchema))
            .isInstanceOfSatisfying(ToolExecuteException.class, e -> {
                assertThat(e.getToolError()).isEqualTo(ToolError.SCOPE_VIOLATION);
                assertThat(e.getMessage()).contains(otherSchema);
            });
    }

    @Test
    @DisplayName("rejects the default schema when it is outside the service data scope")
    void rejectsDefaultSchemaOutsideScope() {
        SearchObjectsExecutor executor = executor();
        McpServiceDataScope scope = importedScope(
            new McpResolvedTable(source.getId(), schema + "_other", prefix + "_orders"));

        assertThatThrownBy(() -> search(executor, scope, "routine", prefix, "summary", null, null))
            .isInstanceOfSatisfying(ToolExecuteException.class, e -> {
                assertThat(e.getToolError()).isEqualTo(ToolError.SCOPE_VIOLATION);
                assertThat(e.getMessage()).contains(schema).contains("data scope");
            });
    }

    private SearchObjectsExecutor executor() {
        DataSourceService sources = mock(DataSourceService.class);
        when(sources.getDataSourceInternal(source.getId())).thenReturn(Optional.of(source));
        return new SearchObjectsExecutor(new ScopeValidator(mock(SubjectDAO.class)), sources);
    }

    private McpServiceDataScope importedScope(McpResolvedTable... tables) {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(source.getId());
        scope.setResolvedTables(List.of(tables));
        return scope;
    }

    private DbObjectSearch search(SearchObjectsExecutor executor, McpServiceDataScope scope, String type,
                                  String pattern, String detail, Integer limit, Integer offset) {
        return search(executor, scope, type, pattern, detail, limit, offset, null);
    }

    private DbObjectSearch search(SearchObjectsExecutor executor, McpServiceDataScope scope, String type,
                                  String pattern, String detail, Integer limit, Integer offset, String requestedSchema) {
        return (DbObjectSearch) executor.execute(new ToolExecutionContext("svc", McpToolType.SEARCH_OBJECTS,
            new ToolConfig.QueryMetricConfig(),
            new SearchObjectsArgs(source.getId(), type, pattern, requestedSchema, detail, limit, offset),
            List.of(scope)));
    }
}
