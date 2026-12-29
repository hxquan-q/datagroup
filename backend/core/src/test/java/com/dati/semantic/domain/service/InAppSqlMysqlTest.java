package com.dati.semantic.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.datasource.domain.model.ColumnDef;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.datasource.domain.service.TableMetadataService;
import com.dati.datasource.domain.service.TableMetadataService.TableMeta;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.db.DbType;
import com.dati.db.HikariPoolManager;
import com.dati.db.JdbcConnector;
import com.dati.db.client.MysqlDbClient;
import com.dati.db.execution.QueryExecutionPipeline;
import com.dati.db.execution.QueryTableRules;
import com.dati.db.rewrite.jsqlparser.JsqlParserPolicyPredicateEngine;
import com.dati.db.rewrite.jsqlparser.JsqlParserRewriteEngine;
import com.dati.mcp.audit.LogSpool;
import com.dati.mcp.audit.McpAuditTrail;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceSnapshot.DataScopeDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.PrebuiltToolDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.ExecuteSqlExecutor;
import com.dati.mcp.domain.service.InAppSqlGuard;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.domain.service.PublishedToolDispatcher;
import com.dati.mcp.domain.service.RowPolicyEnforcer;
import com.dati.mcp.domain.service.ScopeValidator;
import com.dati.mcp.domain.service.SystemVariableResolver;
import com.dati.mcp.domain.service.ToolParameterBinder;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.server.pojo.JoinCheck;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.permission.domain.model.RowPolicy;
import com.dati.permission.domain.model.UserAttributeDef;
import com.dati.permission.domain.model.UserAttributeState;
import com.dati.permission.domain.model.UserAttributeType;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.permission.domain.service.UserAttributeService;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.service.AssistantGovernedQuery.Publication;
import com.dati.semantic.domain.service.AssistantGovernedQuery.ToolRefused;
import com.dati.semantic.repository.dao.SubjectDAO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs in-app SQL from the guard to a real MySQL server, in a database and with an account of its own. */
@EnabledIfEnvironmentVariable(named = "DATI_TEST_MYSQL_URL", matches = ".+")
@DisplayName("In-app SQL on MySQL")
class InAppSqlMysqlTest {
    private static final String DS = "source";
    private static final String SUFFIX = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private static final String SCHEMA = "in_app_" + SUFFIX;
    private static final String READER = "reader_" + SUFFIX;
    private static final String READER_PASSWORD = UUID.randomUUID().toString();
    private static final List<String> TABLES =
        List.of("product", "organization", "customer", "orders", "order_line", "产品", "audit_entry");
    private static Connection admin;
    private static String url;

    private final DataSourceService sources = mock(DataSourceService.class);
    private final TableMetadataService metadata = mock(TableMetadataService.class);
    private final PermissionService permissions = mock(PermissionService.class);
    private final RowPolicyService rowPolicies = mock(RowPolicyService.class);
    private final UserAttributeService attributes = mock(UserAttributeService.class);
    private final Map<String, List<String>> columns = new HashMap<>();
    private final SnapshotContent content = new SnapshotContent();
    private DataSource source;
    private AssistantGovernedQuery query;

    @BeforeAll
    static void createDatabase() throws SQLException {
        String configured = System.getenv("DATI_TEST_MYSQL_URL");
        admin = DriverManager.getConnection(configured, System.getenv().getOrDefault("DATI_TEST_MYSQL_USERNAME", "root"),
            System.getenv().getOrDefault("DATI_TEST_MYSQL_PASSWORD", ""));
        url = configured.replaceFirst("^(jdbc:mysql://[^/]+/)[^?]*", "$1" + SCHEMA);
        try (var sql = admin.createStatement()) {
            sql.execute("CREATE DATABASE " + SCHEMA + " CHARACTER SET utf8mb4");
            sql.execute("USE " + SCHEMA);
            sql.execute("CREATE TABLE product (id INT PRIMARY KEY, name VARCHAR(40), product_manager_name VARCHAR(40))");
            sql.execute("CREATE TABLE organization (id INT PRIMARY KEY, OrgName VARCHAR(40))");
            sql.execute("CREATE TABLE customer (id INT PRIMARY KEY, name VARCHAR(40), phone VARCHAR(20))");
            sql.execute("CREATE TABLE orders (id INT PRIMARY KEY, org_id INT, customer_id INT, freight DECIMAL(12,2), `order` INT)");
            sql.execute("CREATE TABLE order_line (id INT PRIMARY KEY, order_id INT, product_id INT, amount DECIMAL(12,2))");
            sql.execute("CREATE TABLE `产品` (id INT PRIMARY KEY, `产品名称` VARCHAR(40), `联系人` VARCHAR(40))");
            sql.execute("CREATE TABLE audit_entry (id INT PRIMARY KEY)");
            sql.execute("INSERT INTO product VALUES (1,'Lamp','Private Person'),(2,'Desk','Private Person')");
            sql.execute("INSERT INTO organization VALUES (1,'North plant'),(2,'South plant')");
            sql.execute("INSERT INTO customer VALUES (1,'Private Person','13800000000')");
            sql.execute("INSERT INTO orders VALUES (1,1,1,10.10,3),(2,1,1,20.20,1),(3,2,1,40.40,2)");
            sql.execute("INSERT INTO order_line VALUES (1,1,1,1.10),(2,1,2,2.20),(3,2,1,3.30),(4,3,1,4.40),(5,3,2,5.50)");
            sql.execute("INSERT INTO `产品` VALUES (1,'台灯','某人')");
            sql.execute("CREATE USER '" + READER + "'@'%' IDENTIFIED BY '" + READER_PASSWORD + "'");
            for (String table : TABLES) {
                if (!"audit_entry".equals(table)) {
                    sql.execute("GRANT SELECT ON " + SCHEMA + ".`" + table + "` TO '" + READER + "'@'%'");
                }
            }
        }
    }

    @AfterAll
    static void dropDatabase() throws SQLException {
        if (admin == null) {
            return;
        }
        try (var connection = admin; var sql = connection.createStatement()) {
            sql.execute("DROP DATABASE IF EXISTS " + SCHEMA);
            sql.execute("DROP USER IF EXISTS '" + READER + "'@'%'");
        }
    }

    @BeforeEach
    void setUp() throws SQLException {
        source = source(READER_PASSWORD);
        when(sources.getDataSourceInternal(DS)).thenAnswer(call -> Optional.of(source));
        for (String table : TABLES) {
            columns.put(table, new MysqlDbClient().getColumns(admin, SCHEMA, table).stream()
                .map(com.dati.db.Column::name).toList());
        }
        // Stored metadata is looked up without case, as on the metadata database.
        when(metadata.getTableMeta(eq(DS), any(), any())).thenAnswer(call -> TABLES.stream()
            .filter(table -> table.equalsIgnoreCase(call.getArgument(2))).findFirst()
            .map(table -> new TableMeta(table, SCHEMA, table, null, List.of(), DS, columns.get(table).stream()
                .map(column -> new ColumnDef(column, "VARCHAR", null, List.of(), List.of())).toList())));
        content.setPrebuiltTools(List.of(new PrebuiltToolDraft("service", McpToolType.EXECUTE_SQL, true,
            McpToolType.EXECUTE_SQL.getDefaultConfig())));
        content.setDataScopes(List.of(new DataScopeDraft("service", McpDataScopeType.SUBJECT, "sales",
            McpDataScopeAccessMode.IMPORTED_TABLES, List.of(),
            TABLES.stream().map(table -> new McpResolvedTable(DS, SCHEMA, table)).toList())));
        content.setRelations(List.of(relation("order_line", "order_id", "orders"),
            relation("order_line", "product_id", "product"), relation("orders", "org_id", "organization")));
        when(permissions.canSubject(any(), any())).thenReturn(true);
        var user = new User();
        user.setId("u");
        user.setName("analyst");
        user.setRole(UserRole.USER);
        RequestContext.setUser(user);

        var scopes = new ScopeValidator(mock(SubjectDAO.class));
        var resolver = new SnapshotToolResolver();
        var pipeline = new QueryExecutionPipeline(500, 2 * 1024 * 1024, 15, 500_000,
            new QueryTableRules(mock(TableInfoDAO.class)), new RowPolicyEnforcer(rowPolicies, attributes, permissions,
                new SystemVariableResolver(), new JsqlParserPolicyPredicateEngine(), new JsqlParserRewriteEngine()));
        query = new AssistantGovernedQuery(mock(McpServiceDAO.class), mock(McpActiveSnapshotCache.class),
            new PublishedToolDispatcher(resolver, new ToolParameterBinder(),
                List.of(new ExecuteSqlExecutor(scopes, sources, pipeline)), permissions), permissions,
            new McpAuditTrail(null, new LogSpool("target/test-spool"), 30),
            new InAppSqlGuard(scopes, sources, metadata, permissions, resolver, pipeline));
    }

    @AfterEach
    void close() {
        RequestContext.clear();
        HikariPoolManager.close(new JdbcConnector(source));
    }

    private static DataSource source(String password) {
        var source = TestFixtures.createTestDataSource();
        source.setId(DS);
        source.setName("Shop");
        source.setType(DbType.MYSQL);
        source.setJdbcUrl(url);
        source.setUsername(READER);
        source.setPassword(password);
        source.setDefaultSchema(SCHEMA);
        return source;
    }

    private static TableRelationDraft relation(String fact, String factColumn, String dimension) {
        return new TableRelationDraft("sales", fact, DS, SCHEMA, fact, factColumn, dimension, DS, SCHEMA, dimension, "id",
            "MANY_TO_ONE", null, 1);
    }

    private QueryResult run(String sql) {
        return query.runSql(new Publication("service", "v1", 1, content, Set.of("sales")), DS, sql, null, null).result();
    }

    private List<String> firstColumn(String sql) {
        return run(sql).rows().stream().map(row -> row.getFirst().toString()).toList();
    }

    private ToolRefused refused(String sql) {
        var refused = catchThrowableOfType(ToolRefused.class, () -> run(sql));
        assertThat(refused).as(sql).isNotNull();
        assertThat(refused.toolMessage()).doesNotContain(READER, READER_PASSWORD, "jdbc:", "@")
            .doesNotContainPattern("\\d{1,3}(\\.\\d{1,3}){3}");
        return refused;
    }

    private void assertRefused(ToolError error, String... statements) {
        for (String sql : statements) {
            assertThat(refused(sql).toolError()).as(sql).isEqualTo(error);
        }
    }

    @Test
    void namesOfProductsAndOrganizationsAreReadable() {
        assertThat(firstColumn("SELECT name FROM product ORDER BY name")).containsExactly("Desk", "Lamp");
        assertThat(firstColumn("SELECT OrgName FROM organization ORDER BY id")).containsExactly("North plant", "South plant");
        var all = run("SELECT * FROM organization");
        assertThat(all.columns()).containsExactly("id", "OrgName");
        assertThat(firstColumn("SELECT `产品名称` FROM `产品`")).containsExactly("台灯");
        assertThat(firstColumn("SELECT UPPER(p.name) AS name FROM product p JOIN order_line l ON l.product_id = p.id "
            + "GROUP BY p.name ORDER BY SUM(l.amount) DESC")).containsExactly("LAMP", "DESK");
    }

    @Test
    void namesOfPeopleAndPhonesAreRefused() {
        assertRefused(ToolError.SENSITIVE_COLUMN, "SELECT name FROM customer", "SELECT c.name AS product_name FROM customer c",
            "SELECT product_manager_name FROM product", "SELECT * FROM product", "SELECT phone FROM customer",
            "SELECT id FROM customer WHERE `PHONE` LIKE '138%'", "SELECT `联系人` FROM `产品`",
            "WITH q AS (SELECT name AS org_name FROM customer) SELECT org_name FROM q");
    }

    @Test
    void aWildcardColumnMissingFromTheMetadataIsWithheld() {
        columns.put("customer", List.of("id"));
        assertRefused(ToolError.SENSITIVE_COLUMN, "SELECT * FROM customer");
    }

    @Test
    void aRepeatedValueIsRefusedBeforeTheDatabaseIsReached() {
        String repeated = "SELECT SUM(o.freight) FROM orders o JOIN order_line l ON l.order_id = o.id";
        // An account that cannot log in shows whether a statement gets as far as the database.
        source = source("wrong");
        assertRefused(ToolError.JOIN_REPEATS_VALUES, repeated);
        assertRefused(ToolError.DATA_SOURCE_UNAVAILABLE, "SELECT SUM(freight) FROM orders");
    }

    @Test
    void aPreAggregatedJoinIsExact() {
        var result = run("WITH lines_per_order AS (SELECT order_id, SUM(amount) AS amount FROM order_line GROUP BY order_id) "
            + "SELECT g.OrgName AS org_name, SUM(o.freight) AS freight, SUM(q.amount) AS amount FROM orders o "
            + "JOIN lines_per_order q ON q.order_id = o.id JOIN organization g ON g.id = o.org_id "
            + "GROUP BY g.OrgName ORDER BY org_name");
        assertThat(result.columns()).containsExactly("org_name", "freight", "amount");
        assertThat(result.rows()).hasSize(2);
        assertRow(result.rows().get(0), "North plant", "30.30", "6.60");
        assertRow(result.rows().get(1), "South plant", "40.40", "9.90");
        assertThat(result.sqlEvidence().joinCheck()).isEqualTo(JoinCheck.verified);
    }

    private static void assertRow(List<Object> row, String name, String freight, String amount) {
        assertThat(row.getFirst()).isEqualTo(name);
        assertThat(new BigDecimal(row.get(1).toString())).isEqualByComparingTo(freight);
        assertThat(new BigDecimal(row.get(2).toString())).isEqualByComparingTo(amount);
    }

    @Test
    void anUnknownColumnComesWithReadableSuggestions() {
        var unknown = refused("SELECT o.freigth FROM orders o");
        assertThat(unknown.toolError()).isEqualTo(ToolError.COLUMN_UNRESOLVED);
        assertThat(unknown.toolMessage()).contains("o.freigth", SCHEMA + ".orders.freight");

        // The metadata still lists a column that the database no longer has.
        var stale = new ArrayList<>(columns.get("product"));
        stale.add("product_name");
        columns.put("product", stale);
        var missing = refused("SELECT p.product_name FROM product p");
        assertThat(missing.toolError()).isEqualTo(ToolError.SQL_EXECUTION_ERROR);
        assertThat(missing.toolMessage()).contains("Unknown column 'p.product_name'", SCHEMA + ".product.name")
            .doesNotContain(SCHEMA + ".product.product_name", "product_manager_name");
    }

    @Test
    void databaseErrorsNameNeitherTheAccountNorTheAddress() {
        var denied = refused("SELECT id FROM audit_entry");
        assertThat(denied.toolError()).isEqualTo(ToolError.SQL_EXECUTION_ERROR);
        assertThat(denied.toolMessage()).contains("command denied");
    }

    @Test
    void rowPoliciesFilterEveryReadOfTheTable() {
        var policy = new RowPolicy();
        policy.setDataSourceId(DS);
        policy.setSchema(SCHEMA);
        policy.setTableName("orders");
        policy.setPredicate("org_id = _attr.org");
        policy.setEnabled(true);
        when(rowPolicies.findEnabled(DS)).thenReturn(List.of(policy));
        var definition = new UserAttributeDef();
        definition.setKey("org");
        definition.setDisplayName("Organization");
        definition.setType(UserAttributeType.NUMBER);
        when(attributes.resolveUserAttributes("u")).thenReturn(List.of(new UserAttributeState(definition, "1")));

        Stream.of("SELECT SUM(freight) FROM orders", "SELECT SUM(`o`.`freight`) FROM `orders` `o`",
            "SELECT SUM(orders.freight) FROM " + SCHEMA + ".orders",
            "WITH q AS (SELECT id, freight FROM orders) SELECT SUM(q.freight) FROM q",
            "WITH q AS (SELECT order_id, SUM(amount) AS amount FROM order_line GROUP BY order_id) "
                + "SELECT SUM(o.freight) FROM orders o JOIN q ON q.order_id = o.id").forEach(sql -> {
            var result = run(sql);
            assertThat(result.rowFiltered()).as(sql).isTrue();
            assertThat(new BigDecimal(result.rows().getFirst().getFirst().toString())).as(sql).isEqualByComparingTo("30.30");
        });
        assertThat(run("SELECT id FROM organization").rowFiltered()).isFalse();
    }

    @Test
    void quotedNamesAndColumnCaseFollowMysql() {
        assertThat(firstColumn("SELECT `order` FROM `orders` ORDER BY `order`")).containsExactly("1", "2", "3");
        assertThat(firstColumn("SELECT `p`.`NAME` FROM `" + SCHEMA + "`.`product` AS `p` WHERE p.Name = 'Lamp'"))
            .containsExactly("Lamp");
        assertThat(firstColumn("SELECT ORGNAME FROM organization WHERE orgname LIKE 'North%'")).containsExactly("North plant");
        assertThat(firstColumn("SELECT " + SCHEMA + ".product.name FROM " + SCHEMA + ".product ORDER BY 1"))
            .containsExactly("Desk", "Lamp");
        // Table names are case-sensitive on this server, and the published scope is compared the same way.
        assertRefused(ToolError.SCOPE_VIOLATION, "SELECT name FROM PRODUCT");
    }
}
