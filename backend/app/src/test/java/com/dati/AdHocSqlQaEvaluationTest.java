package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.service.AssistantChatLlmClient;
import com.dati.semantic.domain.service.MetricService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** Runs a fixed set of ad hoc SQL questions through the chat endpoint with a scripted model and H2 data. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1", "spring.datasource.url=jdbc:h2:mem:qa-ad-hoc;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "dati.llm.base-url=http://127.0.0.1:1", "dati.llm.model=qa-controlled"
})
@ActiveProfiles("test")
class AdHocSqlQaEvaluationTest {
    private static final String DATA = "jdbc:h2:mem:qa-ad-hoc-data";

    @MockitoBean private AssistantChatLlmClient model;
    @Value("${local.server.port}") private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private BCryptPasswordEncoder encoder;
    @Autowired private McpServiceService services;
    @Autowired private McpServicePublishService publisher;
    @Autowired private MetricService metrics;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Map<String, String> tokens = new HashMap<>();
    private String readerId;
    private String serviceId;

    private record Answer(String session, JsonNode turn, List<JsonNode> toolResults) {}

    @Test
    void answersAreExactOrRefusedAndStayGovernedAfterwards() throws Exception {
        seed();
        var answers = new HashMap<String, Answer>();
        var questions = JsonUtils.parseJson(new ClassPathResource("qa/ad-hoc-sql.json").getContentAsString(StandardCharsets.UTF_8));
        for (var question : questions) {
            String id = question.path("id").asText();
            var answer = ask(question);
            answers.put(id, answer);
            var expected = new ArrayList<JsonNode>();
            for (int i = 0; i < question.path("attempts").size(); i++) {
                var attempt = question.path("attempts").get(i);
                var observed = answer.toolResults().get(i);
                if (attempt.has("error")) {
                    assertThat(observed.path("error").asText()).as("%s: %s", id, observed).isEqualTo(attempt.path("error").asText());
                    assertThat(observed.path("message").asText()).as(id).isNotBlank();
                } else {
                    assertThat(observed.path("results").path(0).path("rows")).as("%s: %s", id, observed).isEqualTo(attempt.path("rows"));
                    expected.add(attempt);
                }
            }
            checkArtifacts(id, answer.turn().path("artifacts"), expected);
        }
        assertThat(answers.get("restricted-reader").toolResults().toString()).doesNotContain("Payroll", "hr", "dept");
        checkRerun(answers.get("total"));
        checkHistory(answers.get("many-side"));
    }

    private void checkArtifacts(String id, JsonNode artifacts, List<JsonNode> expected) {
        assertThat(artifacts.path("results").size()).as(id).isEqualTo(expected.size());
        assertThat(artifacts.path("queries").size()).as(id).isEqualTo(expected.size());
        for (int i = 0; i < expected.size(); i++) {
            var result = artifacts.path("results").get(i);
            var attempt = expected.get(i);
            assertThat(result.path("kind").asText()).isEqualTo("sql");
            assertThat(result.has("evidence")).isTrue();
            assertThat(result.path("evidence").isNull()).isTrue();
            assertThat(result.path("rows")).as(id).isEqualTo(attempt.path("rows"));
            var evidence = result.path("sql_evidence");
            assertThat(evidence.propertyNames()).containsExactlyInAnyOrder("sql", "data_source_name", "tables",
                "executed_at", "row_limit", "service_version", "join_check");
            assertThat(evidence.path("sql").asText()).isEqualTo(attempt.path("sql").asText());
            assertThat(evidence.path("join_check").asText()).as(id).isEqualTo(attempt.path("join_check").asText());
            assertThat(evidence.path("data_source_name").asText()).isEqualTo("Shop");
            assertThat(evidence.path("service_version").asInt()).isEqualTo(1);
            assertThat(evidence.path("row_limit").asInt()).isEqualTo(50);
            assertThat(evidence.path("executed_at").asText()).endsWith("Z");
            assertThat(Instant.parse(evidence.path("executed_at").asText())).isBefore(Instant.now().plusSeconds(1));
            var query = artifacts.path("queries").get(i);
            assertThat(query.propertyNames()).containsExactlyInAnyOrder("id", "kind", "service_id", "subject_id", "arguments");
            assertThat(query.path("kind").asText()).isEqualTo("sql");
            assertThat(query.path("subject_id").asText()).isIn("sales", "hr");
            assertThat(query.path("arguments").isObject()).isTrue();
            assertThat(query.path("arguments").size()).isZero();
        }
    }

    /** A rerun needs no schema step, applies current row policies and still reports the submitted statement. */
    private void checkRerun(Answer answer) throws Exception {
        String path = "/sessions/" + answer.session() + "/turns/" + answer.turn().path("id").asText() + "/queries/"
            + answer.turn().path("artifacts").path("queries").path(0).path("id").asText();
        var first = rerun(path);
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        assertThat(JsonUtils.parseJson(first.body()).path(0).path("rows").toString()).isEqualTo("[[180]]");
        jdbc.update("""
            insert into row_policy (id, data_source_id, schema_name, table_name, predicate, enabled, created_at, updated_at)
            values ('own-orders', 'shop-ds', 'shop', 'orders', 'customer_id = 1', true, current_timestamp, current_timestamp)
            """);
        try {
            var narrowed = JsonUtils.parseJson(rerun(path).body()).path(0);
            assertThat(narrowed.path("rows").toString()).isEqualTo("[[150]]");
            assertThat(narrowed.path("row_filtered").asBoolean()).isTrue();
            assertThat(narrowed.path("sql_evidence").path("sql").asText()).isEqualTo("SELECT SUM(o.amount) AS total FROM orders o");
        } finally {
            jdbc.update("delete from row_policy where id = 'own-orders'");
        }
        revoke("SUBJECT", "sales");
        try {
            assertThat(rerun(path).statusCode()).isGreaterThanOrEqualTo(400);
        } finally {
            grant("SUBJECT", "sales");
        }
    }

    private void checkHistory(Answer answer) throws Exception {
        String path = "/sessions/" + answer.session();
        var open = JsonUtils.parseJson(request("reader", path, null)).path("turns").path(0);
        assertThat(open.path("artifacts")).isEqualTo(answer.turn().path("artifacts"));
        assertThat(open.path("reply").asText()).isEqualTo("Done");
        revoke("SUBJECT", "sales");
        try {
            var hidden = JsonUtils.parseJson(request("reader", path, null)).path("turns").path(0);
            assertThat(hidden.path("reply").asText()).isNotEqualTo("Done");
            assertThat(hidden.path("artifacts").path("results").size()).isZero();
        } finally {
            grant("SUBJECT", "sales");
        }
    }

    private Answer ask(JsonNode question) throws Exception {
        String actor = question.path("actor").asText();
        var calls = new ArrayList<AssistantChatLlmClient.ToolCall>();
        var tables = StreamSupport.stream(question.path("tables").spliterator(), false)
            .map(table -> Map.of("table", table.asText())).toList();
        calls.add(new AssistantChatLlmClient.ToolCall("search", "search_tables",
            JsonUtils.toJson(Map.of("keywords", List.of(question.path("question").asText())))));
        calls.add(new AssistantChatLlmClient.ToolCall("schema", "get_table_schema",
            JsonUtils.toJson(Map.of("data_source_id", "shop-ds", "tables", tables))));
        question.path("attempts").forEach(attempt -> calls.add(new AssistantChatLlmClient.ToolCall("sql", "execute_sql",
            JsonUtils.toJson(Map.of("data_source_id", "shop-ds", "sql", attempt.path("sql").asText())))));
        var results = new ArrayList<JsonNode>();
        var pending = calls.iterator();
        doAnswer(call -> {
            List<Map<String, Object>> messages = call.getArgument(1);
            var last = messages.getLast();
            if ("tool".equals(last.get("role"))) {
                var content = JsonUtils.parseJson((String) last.get("content"));
                if ("sql".equals(last.get("tool_call_id"))) results.add(content);
                else assertThat(content.has("error")).as("%s", content).isFalse();
            }
            return pending.hasNext()
                ? new AssistantChatLlmClient.ChatResult(null, List.of(pending.next()), Map.of("role", "assistant"))
                : new AssistantChatLlmClient.ChatResult("Done", List.of(), Map.of("role", "assistant", "content", "Done"));
        }).when(model).chat(any(), any(), any(), any(), any(), any());
        String session = JsonUtils.parseJson(request(actor, "/sessions", Map.of("mode", "chat"))).path("id").asText();
        String events = request(actor, "/chat", Map.of("conversation_id", session, "message", question.path("question").asText(),
            "context", Map.of("mcp_service_id", serviceId)));
        String type = "";
        for (String line : events.lines().toList()) {
            if (line.startsWith("event:")) type = line.substring(6).trim();
            if (line.startsWith("data:") && "done".equals(type)) {
                return new Answer(session, JsonUtils.parseJson(line.substring(5)).path("turn"), results);
            }
        }
        throw new IllegalStateException("Incomplete SSE stream: " + events);
    }

    private HttpResponse<String> rerun(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/assistant" + path))
            .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + tokens.get("reader"))
            .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
    }

    private String request(String actor, String path, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1"
                + (actor == null ? "" : "/assistant") + path))
            .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json");
        if (actor != null) request.header("Authorization", "Bearer " + tokens.get(actor));
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body)));
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return response.body();
    }

    private void seed() throws Exception {
        try (var db = DriverManager.getConnection(DATA + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
             var sql = db.createStatement()) {
            sql.execute("create schema shop");
            sql.execute("create table shop.customers (id int primary key, region varchar, phone varchar)");
            sql.execute("insert into shop.customers values (1,'N','13800000001'),(2,'S','13800000002')");
            sql.execute("create table shop.orders (id int primary key, customer_id int, amount int)");
            sql.execute("insert into shop.orders values (1,1,100),(2,1,50),(3,2,30)");
            sql.execute("create table shop.items (id int primary key, order_id int, qty int)");
            sql.execute("insert into shop.items values (1,1,2),(2,1,3),(3,2,1),(4,3,4)");
            sql.execute("create table shop.payments (id int primary key, customer_id int, amount int)");
            sql.execute("insert into shop.payments values (1,1,80),(2,1,20),(3,2,30)");
            sql.execute("create table shop.shipments (id int primary key, order_id int)");
            sql.execute("insert into shop.shipments values (1,1),(2,2)");
            sql.execute("create table shop.salaries (id int primary key, dept varchar, pay int)");
            sql.execute("insert into shop.salaries values (1,'A',400),(2,'B',500)");
        }
        String admin = user("admin", UserRole.ADMIN);
        readerId = user("reader", UserRole.USER);
        jdbc.update("""
            insert into data_source (id, name, jdbc_url, type, user_name, default_schema, created_by, created_at, updated_at)
            values ('shop-ds', 'Shop', ?, 'UNKNOWN', 'sa', 'shop', ?, current_timestamp, current_timestamp)
            """, DATA + ";SCHEMA=shop", admin);
        for (String subject : List.of("sales", "hr")) {
            jdbc.update("""
                insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
                values (?, 'shop-ds', ?, ?, current_timestamp, current_timestamp)
                """, subject, subject, admin);
        }
        table("customers", "id", "region", "phone");
        table("orders", "id", "customer_id", "amount");
        table("items", "id", "order_id", "qty");
        table("payments", "id", "customer_id", "amount");
        table("shipments", "id", "order_id");
        table("salaries", "id", "dept", "pay");
        bind("hr", "salaries");
        relation("orders", "customer_id", "customers");
        relation("payments", "customer_id", "customers");
        relation("items", "order_id", "orders");

        var owner = new User();
        owner.setId(admin);
        owner.setName("admin");
        owner.setRole(UserRole.ADMIN);
        RequestContext.setUser(owner);
        try {
            var payroll = new Metric();
            payroll.setName("Payroll");
            payroll.setCode("payroll");
            payroll.setDescription("Payroll by department");
            payroll.setFactSchema("shop");
            payroll.setFactTableName("salaries");
            payroll.setMeasureExpression("SUM(pay)");
            payroll.setAllowedDimensions(List.of("dept"));
            payroll.setDimensionMappings(List.of(new MetricDimension("dept", "shop", "salaries", "dept", null)));
            payroll.setPermissionDimension("dept");
            metrics.createMetric("hr", payroll);
            var service = new McpService();
            service.setName("Shop");
            service.setCode("shop");
            service.setCreatedBy(admin);
            serviceId = services.createMcpService(service, List.of(scope("sales"), scope("hr")));
            assertThat(jdbc.update("update mcp_prebuilt_tool_config set enabled = true where service_id = ? and tool_type = 'EXECUTE_SQL'",
                serviceId)).isOne();
            publisher.publish(serviceId, "First version");
        } finally {
            RequestContext.clear();
        }
        grant("SUBJECT", "sales");
        grant("MCP_SERVICE", serviceId);
    }

    private String user(String name, UserRole role) throws Exception {
        var user = new User();
        user.setName(name);
        user.setDisplayName(name);
        user.setRole(role);
        String password = UUID.randomUUID().toString();
        String id = users.save(UserMapper.toUserPO(user, encoder.encode(password))).getId();
        tokens.put(name, JsonUtils.parseJson(request(null, "/auth/login",
            Map.of("type", "local", "name", name, "password", password))).path("token").asText());
        return id;
    }

    private static McpServiceDataScope scope(String subject) {
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId(subject);
        return scope;
    }

    private void table(String table, String... columns) {
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values (?, 'shop-ds', 'shop', ?, current_timestamp, current_timestamp)
            """, table, table);
        bind("sales", table);
        for (String column : columns) {
            jdbc.update("""
                insert into column_info (id, table_id, name, column_type, is_primary_key, created_at, updated_at)
                values (?, ?, ?, ?, ?, current_timestamp, current_timestamp)
                """, table + "-" + column, table, column,
                List.of("region", "phone", "dept").contains(column) ? "VARCHAR" : "INTEGER", column.equals("id"));
        }
    }

    private void bind(String subject, String table) {
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values (?, ?, ?, current_timestamp, current_timestamp)
            """, subject + "-" + table, subject, table);
    }

    private void relation(String from, String column, String to) {
        jdbc.update("""
            insert into table_relation (id, subject_id, fact_table_id, dimension_table_id, fact_column,
                dimension_column, cardinality, revision, created_at, updated_at)
            values (?, 'sales', ?, ?, ?, 'id', 'MANY_TO_ONE', 1, current_timestamp, current_timestamp)
            """, from + "-" + to, from, to, column);
    }

    private void grant(String type, String resource) {
        jdbc.update("""
            insert into resource_acl (id, resource_id, principal_id, principal_type, resource_type, permission, created_at, updated_at)
            values (?, ?, ?, 'USER', ?, 'VIEW', current_timestamp, current_timestamp)
            """, UUID.randomUUID().toString(), resource, readerId, type);
    }

    private void revoke(String type, String resource) {
        assertThat(jdbc.update("delete from resource_acl where principal_id = ? and resource_id = ? and resource_type = ?",
            readerId, resource, type)).isOne();
    }
}
