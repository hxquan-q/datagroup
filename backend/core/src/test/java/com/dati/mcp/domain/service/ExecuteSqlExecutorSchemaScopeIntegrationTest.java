package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.db.execution.QueryTableRules;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig.ExecuteSqlConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.ExecuteSqlArgs;
import com.dati.semantic.repository.dao.SubjectDAO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("ExecuteSqlExecutor schema scope integration tests")
class ExecuteSqlExecutorSchemaScopeIntegrationTest {

    private static final String DS_ID = "ds-h2";
    private static final String JDBC_URL =
            "jdbc:h2:mem:schema_scope_ddl_test;DB_CLOSE_DELAY=-1;MODE=PostgreSQL";

    @Mock
    private TableInfoDAO tableInfoDAO;

    @Mock
    private SubjectDAO subjectDAO;

    @Mock
    private DataSourceService dataSourceService;

    private ExecuteSqlExecutor executor;
    private JdbcConnector connector;

    @BeforeEach
    void setUp() throws Exception {
        DataSource dataSource = new DataSource();
        dataSource.setId(DS_ID);
        dataSource.setType(DbType.UNKNOWN);
        dataSource.setJdbcUrl(JDBC_URL);
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        dataSource.setDefaultSchema("PUBLIC");
        lenient().when(dataSourceService.getDataSourceInternal(DS_ID)).thenReturn(Optional.of(dataSource));
        connector = new JdbcConnector(dataSource);

        try (Connection conn = DriverManager.getConnection(JDBC_URL, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP ALL OBJECTS");
        }

        ScopeValidator scopeValidator = new ScopeValidator(subjectDAO);
        executor = new ExecuteSqlExecutor(scopeValidator, dataSourceService, new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000, new QueryTableRules(tableInfoDAO), TestFixtures.noRowPolicies()));
    }

    @AfterEach
    void tearDown() {
        HikariPoolManager.close(connector);
    }

    private ToolExecutionContext ctx(String sql, boolean allowDdl) {
        ExecuteSqlConfig config = new ExecuteSqlConfig();
        config.getSqlPolicy().setAllowDdl(allowDdl);
        config.getSqlPolicy().setAllowMulti(true);
        config.getSqlPolicy().setAllowSelect(true);
        config.getSqlPolicy().setAllowInsert(true);
        return new ToolExecutionContext("svc-h2", McpToolType.EXECUTE_SQL, config,
                new ExecuteSqlArgs(DS_ID, sql, null), schemaScope("PUBLIC"));
    }

    private List<McpServiceDataScope> schemaScope(String... schemas) {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId("svc-h2");
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(DS_ID);
        scope.setAccessMode(McpDataScopeAccessMode.SCHEMA_SCOPE);
        scope.setAllowedSchemas(List.of(schemas));
        return List.of(scope);
    }

    @Test
    @DisplayName("CREATE and INSERT in one call are blocked even in schema scope")
    void createAndInsertInSameMultiStatementAreRejected() {
        assertThatThrownBy(() -> executor.execute(ctx(
            "CREATE TABLE sandbox_t (id INT, name VARCHAR(20)); "
                + "INSERT INTO sandbox_t VALUES (1, 'a');", true)))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                error -> assertThat(error.getToolError()).isEqualTo(ToolError.SQL_POLICY_VIOLATION));
        verifyNoInteractions(dataSourceService, tableInfoDAO);
    }

    @Test
    @DisplayName("SELECT from unimported table in schema scope is allowed")
    void selectUnimportedTableInSchemaScope_shouldSucceed() throws Exception {
        try (Connection conn = DriverManager.getConnection(JDBC_URL, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE TABLE existing_unimported (id INT)");
            stmt.execute("INSERT INTO existing_unimported VALUES (7)");
        }

        // No table_info rows: access is granted by the schema scope.
        var result = executor.execute(ctx("SELECT * FROM existing_unimported", false));

        assertThat(result).isNotNull();
    }

    @Test
    @DisplayName("SELECT from table outside schema scope is rejected")
    void selectTableOutsideSchemaScope_shouldReject() throws Exception {
        try (Connection conn = DriverManager.getConnection(JDBC_URL, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE SCHEMA other_schema");
            stmt.execute("CREATE TABLE other_schema.orders (id INT)");
        }

        assertThatThrownBy(() -> executor.execute(ctx("SELECT * FROM other_schema.orders", false)))
                .isInstanceOf(ToolExecuteException.class)
                .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                        .isEqualTo(ToolError.SCOPE_VIOLATION));
    }
}
