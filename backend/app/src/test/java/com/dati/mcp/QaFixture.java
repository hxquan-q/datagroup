package com.dati.mcp;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.service.McpServiceDataScopeService;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.domain.service.OntologyService;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.domain.service.MetricService;
import com.dati.semantic.domain.service.TermService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("test")
public abstract class QaFixture {
    @Value("${local.server.port}") private int port;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private BCryptPasswordEncoder encoder;
    @Autowired private McpServiceService services;
    @Autowired private McpServiceDataScopeService scopes;
    @Autowired private McpServicePublishService publisher;
    @Autowired private MetricService metrics;
    @Autowired private TermService terms;
    @Autowired private OntologyService ontology;
    private final Map<String, String> tags = new HashMap<>();
    private final Map<String, String> published = new HashMap<>();
    private final Map<String, User> actors = new HashMap<>();
    protected final Map<String, String> credentials = new HashMap<>();
    private String url;
    private String salesId;

    protected String origin() { return "http://127.0.0.1:" + port; }
    protected String serviceId(QaTrial trial) { return published.get(trial.service()); }
    protected User actor(QaTrial trial) { return actors.get(trial.actor()); }

    @FunctionalInterface
    protected interface Runner { void run(QaTrial trial) throws Exception; }

    static JsonNode resource(String name) throws Exception {
        return JsonUtils.parseJson(new ClassPathResource("qa/" + name + ".json").getContentAsString(StandardCharsets.UTF_8));
    }

    protected void evaluate(String entry, Runner runner) throws Exception {
        url = "jdbc:h2:mem:qa-data-" + entry;
        seed();
        if (entry.equals("assistant") && System.getProperty("qa.python") != null) checkDraftScript();
        var report = new QaReport(entry);
        for (var sample : resource(Boolean.getBoolean("qa.blind") ? "blind-questions" : "questions")) {
            var input = sample.path("input");
            if (entry.equals("assistant") && input.path("actor").asText().equals("service_key")) continue;
            if (entry.equals("sdk") && Set.of("operator", "ungranted").contains(input.path("actor").asText())) continue;
            if (sample.path("split").asText().equals("holdout") && !Boolean.getBoolean("qa.holdout")) continue;
            for (String mode : sample.path("group").asText().matches("exact|phrase|group|concept")
                ? List.of("keyword", "raw") : List.of("keyword")) {
                var trial = new QaTrial(entry, mode, input);
                long start = System.nanoTime();
                try {
                    runner.run(trial);
                } catch (Exception ex) {
                    trial.error = ex.getClass().getSimpleName();
                } finally {
                    if (trial.disconnected) seedData();
                }
                report.add(sample, trial, (System.nanoTime() - start) / 1_000_000);
            }
        }
        report.finish();
    }

    private void checkDraftScript() throws Exception {
        String service = published.get("qa-main");
        String operator = actors.get("operator").getId();
        String update = "update resource_acl set permission=? where resource_id=? and principal_id=?";
        assertThat(jdbc.update(update, "EDIT", service, operator)).isOne();
        try {
            var process = new ProcessBuilder(System.getProperty("qa.python"), "../../scripts/verify_fpy.py",
                "--base-url", origin(), "--service-id", service);
            process.environment().put("FPY_ADMIN_PASSWORD", credentials.get("quality_admin"));
            process.environment().put("FPY_OPERATOR_PASSWORD", credentials.get("operator"));
            process.redirectErrorStream(true);
            process.redirectOutput(new java.io.File("target/qa-draft.log"));
            assertThat(process.start().waitFor()).as("isolated draft checks").isZero();
        } finally {
            jdbc.update(update, "VIEW", service, operator);
        }
    }

    protected void beforeQuery(QaTrial trial) {
        if (trial.scenario().equals("switch")) {
            var previous = RequestContext.snapshot();
            try {
                RequestContext.setUser(actors.get("quality_admin"));
                var metric = metrics.getMetricById(salesId);
                metric.setMeasureExpression("SUM(amount) * 2");
                metrics.updateMetric(salesId, metric);
                assertThat(publisher.publish(serviceId(trial), "New calculation").getVersionNumber()).isEqualTo(2);
                trial.switched = true;
            } finally {
                RequestContext.restore(previous);
            }
        }
        if (trial.scenario().equals("offline")) {
            try (var db = DriverManager.getConnection(url + ";IFEXISTS=TRUE", "sa", "");
                 var sql = db.createStatement()) {
                sql.execute("SHUTDOWN");
                trial.disconnected = true;
            } catch (SQLException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }

    private void seed() throws Exception {
        seedData();
        for (String name : List.of("quality_admin", "operator", "ungranted")) {
            User user = new User();
            user.setName(name.equals("quality_admin") ? "admin" : name);
            user.setDisplayName(name);
            user.setRole(name.equals("quality_admin") ? UserRole.ADMIN : UserRole.USER);
            credentials.put(name, UUID.randomUUID().toString());
            user.setId(users.save(UserMapper.toUserPO(user, encoder.encode(credentials.get(name)))).getId());
            actors.put(name, user);
        }
        User owner = actors.get("quality_admin");
        RequestContext.setUser(owner);
        try {
            jdbc.update("""
                insert into data_source (id,name,jdbc_url,type,user_name,default_schema,created_by,created_at,updated_at)
                values ('qa-source','QA',?,'UNKNOWN','qa_reader','factory',?,current_timestamp,current_timestamp)
                """, url + ";IFEXISTS=TRUE", owner.getId());
            register("quality", "inspections", List.of("inspection_id", "unit_id", "line", "stage", "outcome", "inspect_time"));
            register("sales", "orders", List.of("product", "amount", "inspect_time"));
            if (Boolean.getBoolean("qa.tagged")) {
                for (var item : resource("catalog")) {
                    var concept = new Concept(null, null, item.path("code").asText(), item.path("name").asText(),
                        item.path("definition").asText(), JsonUtils.toList(item.path("synonyms").toString(), String.class),
                        item.path("table").asText(), item.path("key").asText(), null, owner.getId(), owner.getId());
                    tags.put(item.path("metric").asText(), ontology.createConcept(item.path("subject").asText(), concept).id());
                }
            }
            var first = metric("fpy", "首检合格率", false);
            first.setDescription("首检合格品占首次送检产品的比例");
            first.setAliases(List.of("一次通过率", "直通率"));
            first.setNumeratorExpression("COUNT(CASE WHEN stage = 'FIRST' AND outcome = 'PASS' THEN 1 END)");
            first.setDenominatorExpression("COUNT(CASE WHEN stage = 'FIRST' THEN 1 END)");
            first.setPermissionDimension("line");
            metrics.createMetric("quality", first);
            var last = metric("final_yield", "最终通过率", false);
            last.setDescription("含复检的最终合格比例");
            last.setNumeratorExpression("COUNT(DISTINCT CASE WHEN outcome = 'PASS' THEN unit_id END)");
            last.setDenominatorExpression("COUNT(DISTINCT unit_id)");
            metrics.createMetric("quality", last);
            var sales = metric("sales_amount", "销售额", true);
            sales.setAliases(List.of("销售收入", "销售金额", "营收"));
            sales.setDescription("按产品统计销售金额");
            sales.setMeasureExpression("SUM(amount)");
            salesId = metrics.createMetric("sales", sales).getId();
            var limited = metric("limited_sales", "限行销售额", true);
            limited.setMeasureExpression("SUM(amount)");
            limited.setMaxRows(1);
            metrics.createMetric("sales", limited);
            for (String subject : List.of("quality", "sales")) {
                var duplicate = metric(subject + "_pass", "通过率", subject.equals("sales"));
                duplicate.setMeasureExpression("COUNT(*)");
                metrics.createMetric(subject, duplicate);
            }
            var names = List.of("首检次数", "一次送检量", "复检次数", "质量复核量", "首检不合格数", "送检批数",
                "产线合格数", "最终质检量", "初检通过量", "二次检验量", "首检良品数", "销售笔数", "订单数",
                "销售产品数", "销售明细数", "商品订单量", "订单总笔数", "履约量", "订单行数", "产品订单数量");
            for (int i = 0; i < names.size(); i++) {
                boolean order = i >= 11;
                var other = metric("count_" + i, names.get(i), order);
                other.setMeasureExpression("COUNT(*)");
                other.setDescription(order ? "产品与销售统计" : "首检与最终检验统计");
                metrics.createMetric(order ? "sales" : "quality", other);
            }
            publish("qa-main", List.of(scope("quality"), scope("sales")));
            publish("qa-switch", List.of(scope("sales")));
            publish("qa-offline", List.of(scope("sales")));
            publish("qa-scope", List.of(scope("quality")));
            var draft = scope("sales");
            draft.setServiceId(published.get("qa-scope"));
            scopes.saveDataScope(draft.getServiceId(), List.of(draft));
            first.setCode("draft_only");
            first.setConceptId(null);
            first.setId(null);
            first.setAliases(List.of("能耗"));
            metrics.createMetric("quality", first);
            for (String name : List.of("operator", "ungranted")) {
                String user = actors.get(name).getId();
                grant(user, "MCP_SERVICE", published.get("qa-main"));
                grant(user, "SUBJECT", "quality");
            }
            jdbc.update("""
                insert into user_data_grant (id,user_id,grant_key,grant_value,data_source_id,created_at,updated_at)
                values ('qa-line',?,'line','L1','qa-source',current_timestamp,current_timestamp)
                """, actors.get("operator").getId());
        } finally {
            RequestContext.clear();
        }
    }

    protected void grant(String user, String type, String resource) {
        jdbc.update("""
            insert into resource_acl (id,resource_id,principal_id,principal_type,resource_type,permission,created_at,updated_at)
            values (?,?,?,'USER',?,'VIEW',current_timestamp,current_timestamp)
            """, UUID.randomUUID().toString(), resource, user, type);
    }

    private McpServiceDataScope scope(String subject) {
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId(subject);
        return scope;
    }

    private void publish(String code, List<McpServiceDataScope> bindings) {
        var service = new McpService();
        service.setCode(code);
        service.setName(code);
        service.setCreatedBy(actors.get("quality_admin").getId());
        String id = services.createMcpService(service, bindings);
        var publishedVersion = publisher.publish(id, "Initial release");
        assertThat(publishedVersion.getVersionNumber()).isEqualTo(1);
        if (code.equals("qa-main")) {
            var content = publishedVersion.getContent();
            assertThat(content.getMetrics()).hasSizeGreaterThanOrEqualTo(25);
            int tags = Boolean.getBoolean("qa.tagged") ? 3 : 0;
            assertThat(content.getOntology().concepts()).hasSize(tags);
            assertThat(content.getOntology().metricTags()).hasSize(tags);
        }
        published.put(code, id);
    }

    private Metric metric(String code, String name, boolean order) {
        var metric = new Metric();
        metric.setName(name);
        metric.setCode(code);
        metric.setFactSchema("factory");
        metric.setFactTableName(order ? "orders" : "inspections");
        metric.setTimeField("inspect_time");
        metric.setConceptId(tags.get(code));
        metric.setTimeZone("Asia/Shanghai");
        String dimension = order ? "product" : "line";
        metric.setAllowedDimensions(List.of(dimension));
        metric.setDimensionMappings(List.of(new MetricDimension(dimension, "factory", metric.getFactTableName(), dimension, dimension)));
        return metric;
    }

    private void register(String subject, String table, List<String> columns) {
        jdbc.update("""
            insert into subject (id,datasource_id,name,created_by,created_at,updated_at)
            values (?,'qa-source',?,?,current_timestamp,current_timestamp)
            """, subject, subject, actors.get("quality_admin").getId());
        jdbc.update("""
            insert into table_info (id,data_source_id,table_schema,name,created_at,updated_at)
            values (?,'qa-source','factory',?,current_timestamp,current_timestamp)
            """, table, table);
        jdbc.update("""
            insert into subject_table (id,subject_id,table_id,created_at,updated_at)
            values (?,?,?,current_timestamp,current_timestamp)
            """, subject, subject, table);
        for (String column : columns) {
            String type = switch (column) {
                case "inspect_time" -> "TIMESTAMP";
                case "amount", "unit_id", "inspection_id" -> "INTEGER";
                default -> "VARCHAR";
            };
            jdbc.update("""
                insert into column_info (id,table_id,name,column_type,created_at,updated_at)
                values (?,?,?,?,current_timestamp,current_timestamp)
                """, table + column, table, column, type);
        }
        var term = new Term();
        term.setName("qa-" + subject);
        term.setSubjectId(subject);
        term.setDescription("Synthetic term");
        terms.createTerm(term);
    }

    private void seedData() throws SQLException {
        try (var db = DriverManager.getConnection(url + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
             var sql = db.createStatement()) {
            sql.execute("create schema factory");
            sql.execute("create user qa_reader password ''");
            sql.execute("create table factory.orders(product varchar primary key, amount int, inspect_time timestamp)");
            sql.execute("insert into factory.orders values ('A',100,'2026-11-01'),('B',50,'2026-11-02'),('C',25,'2026-11-03')");
            sql.execute("create table factory.inspections(inspection_id int generated always as identity primary key,"
                + "unit_id int, line varchar, stage varchar, outcome varchar, inspect_time timestamp)");
            try (var insert = db.prepareStatement("insert into factory.inspections(unit_id,line,stage,outcome,inspect_time) values (?,?,?,?,?)")) {
                for (int i = 1; i <= 111; i++) {
                    boolean october = i > 100 && i <= 110;
                    boolean firstLine = october ? i <= 102 : i <= 50;
                    boolean passed = october ? i != 102 : i <= 48 || i > 50 && i <= 92;
                    insert.setInt(1, i);
                    insert.setString(2, firstLine ? "L1" : "L2");
                    insert.setString(3, "FIRST");
                    insert.setString(4, passed ? "PASS" : "FAIL");
                    insert.setString(5, october ? "2026-10-01" : i > 110 ? "2026-12-01" : "2026-11-01");
                    insert.executeUpdate();
                    if (!passed && i <= 100) {
                        insert.setString(3, "RETEST");
                        insert.setString(4, i <= 98 ? "PASS" : "FAIL");
                        insert.executeUpdate();
                    }
                }
            }
            sql.execute("grant select on factory.inspections to qa_reader");
            sql.execute("grant select on factory.orders to qa_reader");
        }
    }
}
