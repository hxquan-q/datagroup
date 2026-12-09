package com.dati.mcp.domain.service;

import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.param.SearchObjectsArgs;
import com.dati.mcp.server.pojo.DbObjectSearch;
import com.dati.semantic.repository.dao.SubjectDAO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs against a disposable schema supplied by the caller or CI. */
@EnabledIfEnvironmentVariable(named = "DATI_TEST_MYSQL_URL", matches = "jdbc:mysql:.*")
class SearchObjectsMysqlTest {

    @Test
    @DisplayName("finds scoped tables and views, all routines, triggers, and events, with their DDL")
    void searchesObjectsOfTheTestSchema() throws SQLException {
        var source = new DataSource();
        source.setId("objects-" + UUID.randomUUID());
        source.setType(DbType.MYSQL);
        source.setJdbcUrl(System.getenv("DATI_TEST_MYSQL_URL"));
        source.setUsername(System.getenv().getOrDefault("DATI_TEST_MYSQL_USERNAME", "root"));
        source.setPassword(System.getenv().getOrDefault("DATI_TEST_MYSQL_PASSWORD", ""));
        String p = "dso_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        try (var setup = DriverManager.getConnection(source.getJdbcUrl(), source.getUsername(), source.getPassword());
             var sql = setup.createStatement()) {
            source.setDefaultSchema(setup.getCatalog());
            assertThat(source.getDefaultSchema()).as("test database in DATI_TEST_MYSQL_URL").isNotBlank();
            try {
                sql.execute("CREATE TABLE " + p + "_orders (id INT PRIMARY KEY, org_id INT) COMMENT 'sales orders'");
                sql.execute("CREATE TABLE " + p + "_secret (id INT PRIMARY KEY)");
                sql.execute("CREATE VIEW " + p + "_order_view AS SELECT id FROM " + p + "_orders");
                sql.execute("CREATE PROCEDURE " + p + "_Report(IN p_org INT, IN billNo VARCHAR(50)) COMMENT 'daily report'"
                    + " BEGIN SELECT org_id, COUNT(*) FROM " + p + "_orders WHERE org_id = p_org GROUP BY org_id; END");
                sql.execute("CREATE FUNCTION " + p + "_fn(x INT) RETURNS INT DETERMINISTIC RETURN x + 1");
                sql.execute("CREATE TRIGGER " + p + "_trg BEFORE INSERT ON " + p + "_orders"
                    + " FOR EACH ROW SET NEW.org_id = COALESCE(NEW.org_id, 0)");
                sql.execute("CREATE EVENT " + p + "_evt ON SCHEDULE EVERY 1 DAY STARTS '2030-01-01 00:00:00'"
                    + " ENDS '2030-02-01 00:00:00' DISABLE COMMENT 'nightly purge'"
                    + " DO DELETE FROM " + p + "_secret WHERE id < 0");

                verifySearch(source, p);
            } finally {
                HikariPoolManager.close(new JdbcConnector(source));
                sql.execute("DROP EVENT IF EXISTS " + p + "_evt");
                sql.execute("DROP FUNCTION IF EXISTS " + p + "_fn");
                sql.execute("DROP PROCEDURE IF EXISTS " + p + "_Report");
                sql.execute("DROP VIEW IF EXISTS " + p + "_order_view");
                sql.execute("DROP TABLE IF EXISTS " + p + "_secret, " + p + "_orders");
            }
        }
    }

    private void verifySearch(DataSource source, String p) {
        var sources = mock(DataSourceService.class);
        when(sources.getDataSourceInternal(source.getId())).thenReturn(Optional.of(source));
        var executor = new SearchObjectsExecutor(new ScopeValidator(mock(SubjectDAO.class)), sources);
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(source.getId());
        scope.setResolvedTables(List.of(
            new McpResolvedTable(source.getId(), source.getDefaultSchema(), p + "_orders"),
            new McpResolvedTable(source.getId(), null, p + "_order_view")));
        String schema = source.getDefaultSchema();

        var tables = search(executor, scope, source, "table", p, "summary", null, null);
        assertThat(tables.schema()).isEqualTo(schema);
        assertThat(tables.total()).isOne();
        assertThat(tables.objects()).singleElement().satisfies(table -> {
            assertThat(table.name()).isEqualTo(p + "_orders");
            assertThat(table.type()).isEqualTo("TABLE");
            assertThat(table.comment()).isEqualTo("sales orders");
            assertThat(table.ddl()).isNull();
        });
        assertThat(search(executor, scope, source, "table", "SALES ORDERS", "names", null, null).objects())
            .extracting(DbObjectSearch.DbObject::name).contains(p + "_orders").doesNotContain(p + "_secret");
        assertThat(search(executor, scope, source, "table", p + "%", "names", null, null).total()).isZero();

        var view = search(executor, scope, source, "view", p, "full_ddl", null, null);
        assertThat(view.objects()).singleElement().satisfies(object -> {
            assertThat(object.name()).isEqualTo(p + "_order_view");
            assertThat(object.type()).isEqualTo("VIEW");
            assertThat(object.ddl()).containsIgnoringCase("CREATE").containsIgnoringCase("VIEW");
        });

        var report = search(executor, scope, source, "routine", (p + "_report").toUpperCase(), "full_ddl", null, null);
        assertThat(report.objects()).singleElement().satisfies(routine -> {
            assertThat(routine.name()).isEqualTo(p + "_Report");
            assertThat(routine.type()).isEqualTo("PROCEDURE");
            assertThat(routine.comment()).isEqualTo("daily report");
            assertThat(routine.parameters()).isEqualTo("IN p_org int, IN billNo varchar(50)");
            assertThat(routine.ddl()).contains("CREATE").contains("PROCEDURE").contains("GROUP BY org_id");
            assertThat(routine.error()).isNull();
        });

        var routines = search(executor, scope, source, "routine", p, "summary", 1, 0);
        var nextPage = search(executor, scope, source, "routine", p, "summary", 1, 1);
        assertThat(routines.total()).isEqualTo(2);
        assertThat(nextPage.offset()).isOne();
        assertThat(List.of(routines.objects().getFirst().name(), nextPage.objects().getFirst().name()))
            .containsExactlyInAnyOrder(p + "_Report", p + "_fn");
        var function = routines.objects().getFirst().type().equals("FUNCTION")
            ? routines.objects().getFirst() : nextPage.objects().getFirst();
        assertThat(function.returns()).isEqualTo("int");
        assertThat(function.parameters()).isEqualTo("IN x int");

        var trigger = search(executor, scope, source, "trigger", p, "full_ddl", null, null);
        assertThat(trigger.objects()).singleElement().satisfies(object -> {
            assertThat(object.table()).isEqualTo(p + "_orders");
            assertThat(object.timing()).isEqualTo("BEFORE INSERT");
            assertThat(object.ddl()).contains("CREATE").contains("TRIGGER");
        });

        var event = search(executor, scope, source, "event", "nightly", "summary", null, null);
        assertThat(event.objects()).singleElement().satisfies(object -> {
            assertThat(object.name()).isEqualTo(p + "_evt");
            assertThat(object.schedule())
                .startsWith("EVERY 1 DAY STARTS 2030-01-01 00:00:00 ENDS 2030-02-01 00:00:00 (time zone ");
            assertThat(object.status()).isEqualTo("DISABLED");
            assertThat(object.comment()).isEqualTo("nightly purge");
        });

        var names = search(executor, scope, source, "routine", p, "names", null, null);
        assertThat(names.objects()).hasSize(2).allSatisfy(object -> {
            assertThat(object.schema()).isEqualTo(schema);
            assertThat(object.comment()).isNull();
            assertThat(object.parameters()).isNull();
            assertThat(object.ddl()).isNull();
        });
    }

    private DbObjectSearch search(SearchObjectsExecutor executor, McpServiceDataScope scope, DataSource source,
                                  String type, String pattern, String detail, Integer limit, Integer offset) {
        return (DbObjectSearch) executor.execute(new ToolExecutionContext("svc", McpToolType.SEARCH_OBJECTS,
            new ToolConfig.QueryMetricConfig(),
            new SearchObjectsArgs(source.getId(), type, pattern, null, detail, limit, offset), List.of(scope)));
    }
}
