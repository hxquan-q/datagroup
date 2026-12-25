package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.common.template.SqlRenderer;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.db.execution.QueryTableRules;
import com.dati.db.rewrite.jsqlparser.JsqlParserPolicyPredicateEngine;
import com.dati.db.rewrite.jsqlparser.JsqlParserRewriteEngine;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.ToolParameter;
import com.dati.mcp.domain.model.param.ExecuteSqlArgs;
import com.dati.mcp.domain.model.param.GetSampleDataArgs;
import com.dati.mcp.server.pojo.SampleData;
import com.dati.mcp.server.pojo.SqlExecution;
import com.dati.mcp.server.pojo.MetricExecution;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.permission.repository.po.UserDataGrantPO;
import com.dati.mcp.server.pojo.StatementResult;
import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.permission.domain.service.UserAttributeService;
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
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Row policy enforcement through the query pipeline")
class RowPolicyExecutorIntegrationTest {

    private static final String DS_ID = "ds-1";
    private static final String JDBC_URL =
            "jdbc:h2:mem:row_policy_executor;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE";

    @Mock
    private DataSourceService dataSourceService;

    @Mock
    private RowPolicyService rowPolicyService;

    @Mock
    private UserAttributeService userAttributeService;

    @Mock
    private PermissionService permissionService;

    private ExecuteSqlExecutor executeSqlExecutor;
    private ParameterizedSqlExecutor parameterizedSqlExecutor;
    private GetSampleDataExecutor getSampleDataExecutor;
    private JdbcConnector connector;

    @BeforeEach
    void setUp() throws Exception {
        DataSource dataSource = new DataSource();
        dataSource.setId(DS_ID);
        dataSource.setType(DbType.UNKNOWN);
        dataSource.setJdbcUrl(JDBC_URL);
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        dataSource.setDefaultSchema("public");
        lenient().when(dataSourceService.getDataSourceInternal(DS_ID)).thenReturn(Optional.of(dataSource));
        connector = new JdbcConnector(dataSource);

        try (Connection connection = DriverManager.getConnection(JDBC_URL, "sa", "");
             Statement statement = connection.createStatement()) {
            statement.execute("DROP ALL OBJECTS");
            statement.execute("CREATE TABLE orders (id INT PRIMARY KEY, tenant_id VARCHAR(20))");
            statement.execute("INSERT INTO orders VALUES (1, 'acme'), (2, 'beta')");
        }

        ScopeValidator scopeValidator = new ScopeValidator(mock(SubjectDAO.class));
        RowPolicyEnforcer enforcer = new RowPolicyEnforcer(rowPolicyService, userAttributeService,
                permissionService, new SystemVariableResolver(),
                new JsqlParserPolicyPredicateEngine(), new JsqlParserRewriteEngine());
        QueryExecutionPipeline pipeline = new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000,
                new QueryTableRules(mock(TableInfoDAO.class)), enforcer);
        executeSqlExecutor = new ExecuteSqlExecutor(scopeValidator, dataSourceService, pipeline);
        parameterizedSqlExecutor = new ParameterizedSqlExecutor(scopeValidator, dataSourceService,
                new HandlebarsStyleParser(), new SqlRenderer(), new SystemVariableResolver(), pipeline);
        getSampleDataExecutor = new GetSampleDataExecutor(scopeValidator, dataSourceService, pipeline);

        lenient().when(rowPolicyService.findEnabled(DS_ID))
                .thenReturn(List.of(policy("public", "orders", "tenant_id = _attr.org")));
        lenient().when(userAttributeService.resolveUserAttributes("u-acme"))
                .thenReturn(List.of(attribute("org", "acme")));
        lenient().when(userAttributeService.resolveUserAttributes("u-beta"))
                .thenReturn(List.of(attribute("org", "beta")));
        lenient().when(userAttributeService.resolveUserAttributes("u-none")).thenReturn(List.of());
        lenient().when(permissionService.isAdmin(any(User.class))).thenReturn(false);
        lenient().when(permissionService.isAdmin(argThat(u -> u != null && "root".equals(u.getName())))).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        HikariPoolManager.close(connector);
        RequestContext.clear();
    }

    @Test
    @DisplayName("two users see different rows of the same table through execute_sql")
    void twoUsersSeeDifferentRows() {
        assertThat(tenants(executeSql("u-acme", "alice", "SELECT id, tenant_id FROM orders ORDER BY id")))
                .containsExactly("acme");
        assertThat(tenants(executeSql("u-beta", "bob", "SELECT id, tenant_id FROM orders ORDER BY id")))
                .containsExactly("beta");
    }

    @Test
    @DisplayName("joins and subqueries are filtered on every reference of the protected table")
    void joinsAndSubqueriesAreFiltered() {
        SqlExecution execution = executeSql("u-acme", "alice",
                "SELECT a.tenant_id FROM orders a JOIN orders b ON a.id = b.id "
                        + "WHERE a.id IN (SELECT id FROM orders) ORDER BY a.id");

        assertThat(rows(execution)).extracting(row -> row.getFirst()).containsExactly("acme");
    }

    @Test
    @DisplayName("a user without the referenced attribute sees no rows instead of all rows")
    void missingAttributeReturnsNoRows() {
        assertThat(rows(executeSql("u-none", "carol", "SELECT id, tenant_id FROM orders"))).isEmpty();
    }

    @Test
    @DisplayName("an administrator sees all rows")
    void adminSeesAllRows() {
        assertThat(rows(executeSql("root", "root", "SELECT id, tenant_id FROM orders ORDER BY id"))).hasSize(2);
    }

    @Test
    @DisplayName("without enabled policies the SQL runs unchanged")
    void noPolicyKeepsAllRows() {
        when(rowPolicyService.findEnabled(DS_ID)).thenReturn(List.of());

        assertThat(rows(executeSql("u-acme", "alice", "SELECT id, tenant_id FROM orders ORDER BY id")))
                .hasSize(2);
    }

    @Test
    @DisplayName("a result reports whether row policies narrowed the rows it could read")
    void resultsReportRowPolicyFiltering() {
        String sql = "SELECT id, tenant_id FROM orders ORDER BY id";
        assertThat(select(executeSql("u-acme", "alice", sql)).rowFiltered()).isTrue();
        assertThat(select(executeSql("u-none", "carol", sql)).rowFiltered()).isTrue();
        assertThat(select(executeSql("root", "root", sql)).rowFiltered()).isFalse();

        when(rowPolicyService.findEnabled(DS_ID)).thenReturn(List.of());
        assertThat(select(executeSql("u-acme", "alice", sql)).rowFiltered()).isFalse();
    }

    @Test
    @DisplayName("parameterized SQL keeps its binding and applies the filter")
    void parameterizedSqlAppliesFilter() {
        ToolConfig.ParamSqlConfig config = new ToolConfig.ParamSqlConfig();
        config.setDataSourceId(DS_ID);
        config.setSqlTemplate("SELECT id, tenant_id FROM orders WHERE id = {{id}} ORDER BY id");
        config.setParameters(List.of(new ToolParameter("id", "Number", true, null, null)));
        RequestContext.setUser(user("u-acme", "alice"));

        SqlExecution own = (SqlExecution) parameterizedSqlExecutor.execute(new ToolExecutionContext("svc-1",
                McpToolType.PARAMETERIZED_SQL, config, Map.of("id", 1), scope()));
        SqlExecution foreign = (SqlExecution) parameterizedSqlExecutor.execute(new ToolExecutionContext("svc-1",
                McpToolType.PARAMETERIZED_SQL, config, Map.of("id", 2), scope()));

        assertThat(tenants(own)).containsExactly("acme");
        assertThat(own.bindings()).containsExactly(1);
        assertThat(rows(foreign)).isEmpty();
    }

    @Test
    @DisplayName("get_sample_data only previews rows the caller may see")
    void sampleDataIsFiltered() {
        RequestContext.setUser(user("u-beta", "bob"));

        SampleData sample = (SampleData) getSampleDataExecutor.execute(new ToolExecutionContext("svc-1",
                McpToolType.GET_SAMPLE_DATA, null, new GetSampleDataArgs(DS_ID, "orders", List.of(), 10), scope()));

        assertThat(sample.rows()).extracting(row -> row.get(1)).containsExactly("beta");
    }

    @Test
    @DisplayName("get_sample_data refuses user-scoped row-policy tables under a service-key call")
    void sampleDataRefusesIdentityRestrictedPolicyUnderServiceKey() {
        RequestContext.markServiceKeyCall();

        assertThatThrownBy(() -> getSampleDataExecutor.execute(new ToolExecutionContext("svc-1",
                McpToolType.GET_SAMPLE_DATA, null, new GetSampleDataArgs(DS_ID, "orders", List.of(), 10), scope())))
            .isInstanceOfSatisfying(ToolExecuteException.class,
                error -> assertThat(error.getToolError()).isEqualTo(ToolError.USER_IDENTITY_REQUIRED));
    }

    @Test
    @DisplayName("writes to a protected table are rejected and leave data unchanged")
    void writeToProtectedTableIsRejected() throws Exception {
        ToolConfig.ExecuteSqlConfig config = new ToolConfig.ExecuteSqlConfig();
        config.getSqlPolicy().setAllowDelete(true);
        RequestContext.setUser(user("u-acme", "alice"));

        assertThatThrownBy(() -> executeSqlExecutor.execute(new ToolExecutionContext("svc-1",
                McpToolType.EXECUTE_SQL, config, new ExecuteSqlArgs(DS_ID, "DELETE FROM orders", null), scope())))
                .isInstanceOfSatisfying(ToolExecuteException.class,
                        error -> assertThat(error.getToolError()).isEqualTo(ToolError.SQL_POLICY_VIOLATION));

        try (Connection connection = DriverManager.getConnection(JDBC_URL, "sa", "");
             Statement statement = connection.createStatement();
             ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM orders")) {
            count.next();
            assertThat(count.getInt(1)).isEqualTo(2);
        }
    }

    @Test
    void salesPreserveNullsAndApplyIntermediatePoliciesBeforeAggregation() throws Exception {
        try (var db = DriverManager.getConnection(JDBC_URL, "sa", ""); var statement = db.createStatement()) {
            statement.execute("CREATE TABLE sales (product_id INT, amount INT)");
            statement.execute("INSERT INTO sales VALUES (1,60),(1,40),(2,50),(3,25)");
            statement.execute("CREATE TABLE dimproduct (id INT PRIMARY KEY, label VARCHAR, sub_id INT)");
            statement.execute("INSERT INTO dimproduct VALUES (1,'P1',11),(2,'P2',12),(3,'P3',NULL)");
            statement.execute("CREATE TABLE subcategory (id INT PRIMARY KEY, label VARCHAR, category_id INT)");
            statement.execute("INSERT INTO subcategory VALUES (11,'S1',21),(12,'S2',22)");
            statement.execute("CREATE TABLE category (id INT PRIMARY KEY, label VARCHAR)");
            statement.execute("INSERT INTO category VALUES (21,'Bikes'),(22,'Accessories')");
        }
        RequestContext.setUser(user("u-acme", "alice"));
        var grants = mock(UserDataGrantDAO.class);
        var executor = new QueryMetricExecutor(parameterizedSqlExecutor, grants, permissionService, mock(MetricTrendTime.class));
        for (String group : List.of("", "product", "sub", "category")) {
            var execution = (MetricExecution) executor.execute(MetricJoinPlannerTest.query(null,
                group.isEmpty() ? List.of() : List.of(group), Map.of(), MetricJoinPlannerTest.RELATIONS));
            var result = rows(execution.execution());
            assertThat(result.stream().mapToInt(row -> ((Number) row.getLast()).intValue()).sum()).isEqualTo(175);
            if (group.equals("category")) {
                assertThat(result).containsExactlyInAnyOrder(List.of("Bikes", 100L), List.of("Accessories", 50L),
                    java.util.Arrays.asList(null, 25L));
            }
        }
        var filtered = (MetricExecution) executor.execute(MetricJoinPlannerTest.query(null, List.of("sub", "category"),
            Map.of("category", "Bikes"), MetricJoinPlannerTest.RELATIONS));
        assertThat(rows(filtered.execution())).containsExactly(List.of("S1", "Bikes", 100L));
        assertThat(filtered.execution().executedSql().split("LEFT JOIN")).hasSize(4);
        var grant = new UserDataGrantPO();
        grant.setGrantValue("Bikes");
        when(grants.findByUserIdAndGrantKeyAndDataSourceId("u-acme", "category", DS_ID)).thenReturn(List.of(grant));
        var authorized = MetricJoinPlannerTest.query("category", List.of("category"), Map.of(), MetricJoinPlannerTest.RELATIONS);
        assertThat(rows(((MetricExecution) executor.execute(authorized)).execution())).containsExactly(List.of("Bikes", 100L));
        when(rowPolicyService.findEnabled(DS_ID)).thenReturn(List.of(policy("public", "dimproduct", "id <> 1")));
        assertThat(rows(((MetricExecution) executor.execute(authorized)).execution())).isEmpty();
        when(rowPolicyService.findEnabled(DS_ID)).thenReturn(List.of());
        assertThat(rows(((MetricExecution) executor.execute(authorized)).execution())).containsExactly(List.of("Bikes", 100L));
    }

    private SqlExecution executeSql(String userId, String userName, String sql) {
        RequestContext.setUser(user(userId, userName));
        ToolExecutionContext ctx = new ToolExecutionContext("svc-1", McpToolType.EXECUTE_SQL,
                new ToolConfig.ExecuteSqlConfig(), new ExecuteSqlArgs(DS_ID, sql, null), scope());
        return (SqlExecution) executeSqlExecutor.execute(ctx);
    }

    private static List<Object> tenants(SqlExecution execution) {
        return rows(execution).stream().map(row -> row.get(1)).toList();
    }

    private static List<List<Object>> rows(SqlExecution execution) {
        return select(execution).rows();
    }

    private static StatementResult.SelectResult select(SqlExecution execution) {
        StatementResult result = execution.results().getFirst();
        assertThat(result).isInstanceOf(StatementResult.SelectResult.class);
        return (StatementResult.SelectResult) result;
    }

    private static List<McpServiceDataScope> scope() {
        McpServiceDataScope scope = new McpServiceDataScope();
        scope.setServiceId("svc-1");
        scope.setScopeType(McpDataScopeType.DATA_SOURCE);
        scope.setReferenceId(DS_ID);
        scope.setAccessMode(McpDataScopeAccessMode.SCHEMA_SCOPE);
        scope.setAllowedSchemas(List.of("public"));
        return List.of(scope);
    }

    private static User user(String id, String name) {
        User user = new User();
        user.setId(id);
        user.setName(name);
        return user;
    }

    private static RowPolicy policy(String schema, String table, String predicate) {
        RowPolicy policy = new RowPolicy();
        policy.setDataSourceId(DS_ID);
        policy.setSchema(schema);
        policy.setTableName(table);
        policy.setPredicate(predicate);
        policy.setEnabled(true);
        return policy;
    }

    private static UserAttributeState attribute(String key, String value) {
        UserAttributeDef definition = new UserAttributeDef();
        definition.setKey(key);
        definition.setDisplayName(key);
        definition.setType(UserAttributeType.STRING);
        return new UserAttributeState(definition, value);
    }
}
