package com.dati.auth;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantArtifacts.Source;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantConversationService;
import com.dati.semantic.domain.service.AssistantConversationService.StartedTurn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties =
    "spring.datasource.url=jdbc:h2:mem:permission-rules-http;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("Permission rules HTTP integration tests")
class PermissionRulesHttpTest {

    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    @Autowired private MockMvc http;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private ResourceAclDAO aclDAO;
    @Autowired private AssistantConversationService conversations;
    @Autowired private McpServicePublishService publishService;

    private String suffix;
    private User admin;
    private User creator;
    private String adminAuth;
    private String creatorAuth;
    private String datasourceId;
    private String subjectId;
    private String otherSubjectId;
    private String tableIn;
    private String tableOut;
    private String columnIn;
    private String columnOut;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        admin = account("b7-admin-" + suffix, UserRole.ADMIN);
        creator = account("b7-creator-" + suffix, UserRole.USER);
        adminAuth = bearer(admin);
        creatorAuth = bearer(creator);

        datasourceId = "b7-ds-" + suffix;
        subjectId = "b7-sub-" + suffix;
        otherSubjectId = "b7-sub-other-" + suffix;
        tableIn = "b7-tin-" + suffix;
        tableOut = "b7-tout-" + suffix;
        columnIn = "b7-cin-" + suffix;
        columnOut = "b7-cout-" + suffix;

        jdbc.update("""
            insert into data_source (id, name, jdbc_url, type, user_name, default_schema, created_by, created_at, updated_at)
            values (?, ?, ?, 'UNKNOWN', 'reader', 'factory', ?, current_timestamp, current_timestamp)
            """, datasourceId, "B7 source " + suffix, "jdbc:h2:mem:b7-source-" + suffix, creator.getId());
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, ?, ?, current_timestamp, current_timestamp)
            """, subjectId, datasourceId, "B7 subject " + suffix, creator.getId());
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, ?, ?, current_timestamp, current_timestamp)
            """, otherSubjectId, datasourceId, "B7 other subject " + suffix, admin.getId());
        table(tableIn, "orders");
        table(tableOut, "secrets");
        column(columnIn, tableIn, "status");
        column(columnOut, tableOut, "secret_code");
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values (?, ?, ?, current_timestamp, current_timestamp)
            """, "b7-link-" + suffix, subjectId, tableIn);
        jdbc.update("""
            insert into column_value (id, column_id, data_source_id, table_id, value_text, created_at, updated_at)
            values (?, ?, ?, ?, ?, current_timestamp, current_timestamp)
            """, "b7-val-in-" + suffix, columnIn, datasourceId, tableIn, "PUBLIC_VALUE");
        jdbc.update("""
            insert into column_value (id, column_id, data_source_id, table_id, value_text, created_at, updated_at)
            values (?, ?, ?, ?, ?, current_timestamp, current_timestamp)
            """, "b7-val-out-" + suffix, columnOut, datasourceId, tableOut, "SECRET_VALUE");
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("creator without any grant cannot see or edit the subject; an administrator can")
    void creatorWithoutGrantCannotSeeOrEditOwnSubject() throws Exception {
        JsonNode creatorList = json(http.perform(get("/v1/subjects?page=1&size=100")
            .header(HttpHeaders.AUTHORIZATION, creatorAuth)));
        assertThat(ids(creatorList)).doesNotContain(subjectId, otherSubjectId);

        http.perform(get("/v1/subjects/" + subjectId).header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        http.perform(put("/v1/subjects/" + subjectId).header(HttpHeaders.AUTHORIZATION, creatorAuth)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Hijacked\"}"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));

        JsonNode adminList = json(http.perform(get("/v1/subjects?page=1&size=100")
            .header(HttpHeaders.AUTHORIZATION, adminAuth)));
        assertThat(ids(adminList)).contains(subjectId, otherSubjectId);
        http.perform(get("/v1/subjects/" + subjectId).header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(subjectId));
        String renamed = "Renamed " + suffix;
        http.perform(put("/v1/subjects/" + subjectId).header(HttpHeaders.AUTHORIZATION, adminAuth)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(Map.of("name", renamed))))
            .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select name from subject where id = ?", String.class, subjectId))
            .isEqualTo(renamed);
    }

    @Test
    @DisplayName("a subject VIEW grant opens table detail, columns and values inside the subject only")
    void subjectGrantOpensTablesInsideTheSubjectOnly() throws Exception {
        http.perform(get(table(tableIn)).header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden());
        http.perform(get(table(tableIn) + "/columns").header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden());
        http.perform(get(table(tableIn) + "/columns/" + columnIn + "/values")
                .header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden());

        grant(subjectId, creator.getId());

        http.perform(get(table(tableIn)).header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(tableIn));
        http.perform(get(table(tableIn) + "/columns").header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].id").value(columnIn));
        http.perform(get(table(tableIn) + "/columns/" + columnIn + "/values")
                .header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].value").value("PUBLIC_VALUE"));

        http.perform(get(table(tableOut)).header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get(table(tableOut) + "/columns").header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden());
        http.perform(get(table(tableOut) + "/columns/" + columnOut + "/values")
                .header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden());

        http.perform(get(table(tableOut)).header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(tableOut));
        http.perform(get(table(tableOut) + "/columns/" + columnOut + "/values")
                .header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].value").value("SECRET_VALUE"));

        revoke(subjectId, creator.getId());
        http.perform(get(table(tableIn)).header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("service list follows subject grants on the next request and reads only published active snapshots")
    void serviceListFollowsSubjectGrantsAndActiveSnapshots() throws Exception {
        String publishedId = publishService("b7-svc-" + suffix, subjectId);
        String draftId = createService("b7-draft-" + suffix, subjectId);
        String draftChangedId = publishService("b7-change-" + suffix, otherSubjectId);
        putDataScope(draftChangedId, subjectId).andExpect(status().isOk());

        assertThat(serviceIds(creatorAuth)).doesNotContain(publishedId, draftId, draftChangedId);

        grant(subjectId, creator.getId());
        assertThat(serviceIds(creatorAuth)).contains(publishedId).doesNotContain(draftId, draftChangedId);
        http.perform(get("/v1/mcp-services/" + publishedId).header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get("/v1/mcp-services/" + publishedId).header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk());

        http.perform(post("/v1/mcp-services/" + publishedId + "/disable")
                .header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk());
        assertThat(serviceIds(creatorAuth)).doesNotContain(publishedId);
        http.perform(get("/v1/mcp-services/" + publishedId).header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        http.perform(get("/v1/mcp-services/" + publishedId).header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk());

        http.perform(post("/v1/mcp-services/" + publishedId + "/enable")
                .header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk());
        assertThat(serviceIds(creatorAuth)).contains(publishedId);

        revoke(subjectId, creator.getId());
        assertThat(serviceIds(creatorAuth)).doesNotContain(publishedId);
    }

    @Test
    @DisplayName("Ask Data finds only the requested subject in currently readable published snapshots")
    void publishedCatalogIsFilteredByRequestedSubject() throws Exception {
        String quality = publishService("by-topic-a-" + suffix, subjectId);
        String production = publishService("by-topic-b-" + suffix, otherSubjectId);
        putDataScope(production, subjectId).andExpect(status().isOk());
        grant(subjectId, creator.getId());
        grant(otherSubjectId, creator.getId());

        assertThat(serviceIds(creatorAuth)).contains(quality, production);
        for (String auth : List.of(creatorAuth, adminAuth)) {
            var first = json(http.perform(get("/v1/mcp-services?status=PUBLISHED&page=1&size=1")
                .param("subject_id", subjectId).header(HttpHeaders.AUTHORIZATION, auth)));
            assertThat(first.path("total").asInt()).isEqualTo(1);
            assertThat(ids(first)).containsExactly(quality);
            assertThat(ids(json(http.perform(get("/v1/mcp-services?status=PUBLISHED&page=1&size=10")
                .param("subject_id", otherSubjectId).header(HttpHeaders.AUTHORIZATION, auth)))))
                .containsExactly(production);
        }
        http.perform(post("/v1/mcp-services/" + quality + "/disable")
            .header(HttpHeaders.AUTHORIZATION, adminAuth)).andExpect(status().isOk());
        assertThat(ids(json(http.perform(get("/v1/mcp-services?subject_id={id}", subjectId)
            .header(HttpHeaders.AUTHORIZATION, creatorAuth))))).isEmpty();
        revoke(subjectId, creator.getId());
        http.perform(get("/v1/mcp-services?subject_id={id}", subjectId)
            .header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PM001"));
        assertThat(serviceIds(creatorAuth)).contains(production);
    }

    @Test
    @DisplayName("a disabled service still exposes historical answers to a user who can query its subject")
    void disabledServiceKeepsHistoricalAnswerVisible() throws Exception {
        String serviceId = publishService("b7-history-" + suffix, subjectId);
        grant(subjectId, creator.getId());

        String answer = "Historical answer " + suffix;
        String sessionId = createChatSessionWithAnswer(creator, serviceId, subjectId, answer);

        http.perform(get("/v1/assistant/sessions/" + sessionId).header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.turns[0].reply").value(answer));

        http.perform(post("/v1/mcp-services/" + serviceId + "/disable")
                .header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk());

        http.perform(get("/v1/assistant/sessions/" + sessionId).header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.turns[0].reply").value(answer));
    }

    @Test
    @DisplayName("published-services is administrator only and follows active snapshots, never drafts")
    void publishedServicesEndpointIsAdminOnlyAndSnapshotBased() throws Exception {
        http.perform(get("/v1/subjects/" + subjectId + "/published-services")
                .header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));

        assertThat(publishedServiceIds(http.perform(get("/v1/subjects/" + subjectId + "/published-services")
                .header(HttpHeaders.AUTHORIZATION, adminAuth)))).isEmpty();

        String publishedId = publishService("b7-pub-" + suffix, subjectId);
        createService("b7-unpublished-" + suffix, subjectId);
        String draftChangedId = publishService("b7-draft-scope-" + suffix, otherSubjectId);
        putDataScope(draftChangedId, subjectId).andExpect(status().isOk());

        assertThat(publishedServiceIds(http.perform(get("/v1/subjects/" + subjectId + "/published-services")
                .header(HttpHeaders.AUTHORIZATION, adminAuth)))).containsExactly(publishedId);

        http.perform(post("/v1/mcp-services/" + publishedId + "/disable")
                .header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk());
        assertThat(publishedServiceIds(http.perform(get("/v1/subjects/" + subjectId + "/published-services")
                .header(HttpHeaders.AUTHORIZATION, adminAuth)))).isEmpty();

        http.perform(post("/v1/mcp-services/" + publishedId + "/enable")
                .header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk());
        assertThat(publishedServiceIds(http.perform(get("/v1/subjects/" + subjectId + "/published-services")
                .header(HttpHeaders.AUTHORIZATION, adminAuth)))).containsExactly(publishedId);

        http.perform(get("/v1/subjects/missing-" + suffix + "/published-services")
                .header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("an enabled row policy empties column values for regular users while administrators still see them")
    void rowPolicyHidesColumnValuesFromRegularUsers() throws Exception {
        grant(subjectId, creator.getId());
        String policyId = "b7-policy-" + suffix;
        jdbc.update("""
            insert into row_policy (id, data_source_id, schema_name, table_name, predicate, enabled,
                                    created_at, updated_at)
            values (?, ?, 'factory', 'orders', '1 = 1', true, current_timestamp, current_timestamp)
            """, policyId, datasourceId);

        http.perform(get(table(tableIn) + "/columns/" + columnIn + "/values")
                .header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isEmpty())
            .andExpect(jsonPath("$.total").value(0));
        http.perform(get(table(tableIn) + "/columns/" + columnIn + "/values")
                .header(HttpHeaders.AUTHORIZATION, adminAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].value").value("PUBLIC_VALUE"));

        jdbc.update("update row_policy set enabled = false where id = ?", policyId);
        http.perform(get(table(tableIn) + "/columns/" + columnIn + "/values")
                .header(HttpHeaders.AUTHORIZATION, creatorAuth))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].value").value("PUBLIC_VALUE"));
    }

    @Test
    @DisplayName("publish preview requires an administrator even when the caller can query the service's subject")
    void publishPreviewIsAdministratorOnly() throws Exception {
        String serviceId = publishService("b7-preview-" + suffix, subjectId);
        grant(subjectId, creator.getId());

        RequestContext.setUser(creator);
        try {
            assertThatThrownBy(() -> publishService.previewPublish(serviceId))
                .isInstanceOfSatisfying(DatiException.class,
                    error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        } finally {
            RequestContext.clear();
        }

        RequestContext.setUser(admin);
        try {
            var preview = publishService.previewPublish(serviceId);
            assertThat(preview.draftVersion()).isNotBlank();
            assertThat(preview.blockers()).isEmpty();
        } finally {
            RequestContext.clear();
        }
    }

    @Test
    @DisplayName("a downgraded administrator cannot read or list a platform conversation")
    void downgradedAdministratorCannotReadPlatformConversations() throws Exception {
        User formerAdmin = account("b7-former-admin-" + suffix, UserRole.ADMIN);
        String auth = bearer(formerAdmin);
        String platformId = json(write(auth, post("/v1/assistant/sessions"), Map.of("mode", "platform")))
            .path("id").asText();
        String chatId = json(write(auth, post("/v1/assistant/sessions"), Map.of("mode", "chat")))
            .path("id").asText();
        RequestContext.setUser(formerAdmin);
        try {
            conversations.start(formerAdmin.getName(), platformId, "Admin question", false, null, null, TIMEOUT);
            conversations.start(formerAdmin.getName(), chatId, "Chat question", false, null, null, TIMEOUT);
        } finally {
            RequestContext.clear();
        }
        List<String> adminPlatformIds = new ArrayList<>();
        json(http.perform(get("/v1/assistant/sessions?mode=platform").header(HttpHeaders.AUTHORIZATION, auth)))
            .forEach(node -> adminPlatformIds.add(node.path("id").asText()));
        assertThat(adminPlatformIds).containsExactly(platformId);
        http.perform(get("/v1/assistant/sessions/" + platformId).header(HttpHeaders.AUTHORIZATION, auth))
            .andExpect(status().isOk());

        var stored = users.findById(formerAdmin.getId()).orElseThrow();
        stored.setRole(UserRole.USER);
        users.saveAndFlush(stored);

        http.perform(get("/v1/assistant/sessions/" + platformId).header(HttpHeaders.AUTHORIZATION, auth))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        JsonNode platformList = json(http.perform(get("/v1/assistant/sessions?mode=platform")
            .header(HttpHeaders.AUTHORIZATION, auth)));
        assertThat(platformList.isArray()).isTrue();
        assertThat(platformList).isEmpty();
        JsonNode chatList = json(http.perform(get("/v1/assistant/sessions?mode=chat")
            .header(HttpHeaders.AUTHORIZATION, auth)));
        List<String> chatIds = new ArrayList<>();
        chatList.forEach(node -> chatIds.add(node.path("id").asText()));
        assertThat(chatIds).containsExactly(chatId);
        http.perform(get("/v1/assistant/sessions/" + chatId).header(HttpHeaders.AUTHORIZATION, auth))
            .andExpect(status().isOk());
    }

    @Test
    @DisplayName("a user group grant opens all sixteen subject endpoints until the member leaves the group")
    void groupGrantOpensAllSubjectEndpointsUntilMembershipEnds() throws Exception {
        String groupId = "b7-group-" + suffix;
        String groupSubjectId = "b7-gsub-" + suffix;
        String groupTableA = "b7-gta-" + suffix;
        String groupTableB = "b7-gtb-" + suffix;
        String groupColumnA = "b7-gca-" + suffix;
        String groupColumnB = "b7-gcb-" + suffix;
        String groupTableAName = "group_orders_" + suffix;
        String groupTableBName = "group_customers_" + suffix;
        User member = account("b7-member-" + suffix, UserRole.USER);
        String memberAuth = bearer(member);

        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values (?, ?, ?, ?, current_timestamp, current_timestamp)
            """, groupSubjectId, datasourceId, "B7 group subject " + suffix, admin.getId());
        table(groupTableA, groupTableAName);
        table(groupTableB, groupTableBName);
        column(groupColumnA, groupTableA, "status");
        column(groupColumnB, groupTableB, "code");
        link(groupSubjectId, groupTableA, "b7-glink-a-" + suffix);
        link(groupSubjectId, groupTableB, "b7-glink-b-" + suffix);
        jdbc.update("""
            insert into column_value (id, column_id, data_source_id, table_id, value_text, created_at, updated_at)
            values (?, ?, ?, ?, ?, current_timestamp, current_timestamp)
            """, "b7-gval-" + suffix, groupColumnA, datasourceId, groupTableA, "GROUP_VALUE");

        String tableRelationId = json(write(adminAuth, post("/v1/subjects/" + groupSubjectId + "/relations"), Map.of(
            "fact_table_id", groupTableA, "fact_column", "status",
            "dimension_table_id", groupTableB, "dimension_column", "code",
            "cardinality", "MANY_TO_ONE"))).path("id").asText();
        String conceptA = json(write(adminAuth, post("/v1/subjects/" + groupSubjectId + "/concepts"), Map.of(
            "code", "group_a_" + suffix, "name", "Group A", "definition", "Group concept A",
            "table_id", groupTableA, "primary_key_column", "status"))).path("id").asText();
        String conceptB = json(write(adminAuth, post("/v1/subjects/" + groupSubjectId + "/concepts"), Map.of(
            "code", "group_b_" + suffix, "name", "Group B", "definition", "Group concept B",
            "table_id", groupTableB, "primary_key_column", "code"))).path("id").asText();
        String conceptRelationId = json(write(adminAuth,
            post("/v1/subjects/" + groupSubjectId + "/concept-relations"), Map.of(
                "from_concept_id", conceptA, "to_concept_id", conceptB, "name", "group_rel_" + suffix,
                "cardinality", "MANY_TO_ONE", "definition", "Group relation",
                "table_relation_id", tableRelationId))).path("id").asText();
        String metricId = json(write(adminAuth, post("/v1/subjects/" + groupSubjectId + "/metrics"), Map.of(
            "code", "group_metric_" + suffix, "name", "Group metric", "description", "Group metric",
            "fact_schema", "factory", "fact_table_name", groupTableAName,
            "measure_expression", "COUNT(*)"))).path("id").asText();
        String termId = json(write(adminAuth, post("/v1/subjects/" + groupSubjectId + "/terms"), Map.of(
            "name", "Group term " + suffix, "description", "Group term"))).path("id").asText();

        List<String> endpoints = List.of(
            "/v1/subjects/" + groupSubjectId,
            "/v1/subjects/" + groupSubjectId + "/tables",
            "/v1/subjects/" + groupSubjectId + "/metrics",
            "/v1/metrics/" + metricId,
            "/v1/metrics/" + metricId + "/join-plan",
            "/v1/subjects/" + groupSubjectId + "/relations",
            "/v1/subjects/" + groupSubjectId + "/concepts",
            "/v1/subjects/" + groupSubjectId + "/concepts/" + conceptA,
            "/v1/subjects/" + groupSubjectId + "/concept-relations",
            "/v1/subjects/" + groupSubjectId + "/concept-relations/" + conceptRelationId,
            "/v1/subjects/" + groupSubjectId + "/terms",
            "/v1/terms/" + termId,
            "/v1/subjects/" + groupSubjectId + "/tables/" + groupTableA + "/relation-columns",
            "/v1/data-sources/" + datasourceId + "/tables/" + groupTableA,
            "/v1/data-sources/" + datasourceId + "/tables/" + groupTableA + "/columns",
            "/v1/data-sources/" + datasourceId + "/tables/" + groupTableA
                + "/columns/" + groupColumnA + "/values"
        );
        assertThat(endpoints).hasSize(16);

        jdbc.update("""
            insert into user_group (id, name, description, created_at, updated_at)
            values (?, ?, ?, current_timestamp, current_timestamp)
            """, groupId, "b7 group " + suffix, "B7 group");
        grantToGroup(groupSubjectId, groupId);

        http.perform(get(endpoints.getFirst()).header(HttpHeaders.AUTHORIZATION, memberAuth))
            .andExpect(status().isForbidden());

        jdbc.update("""
            insert into user_group_member (id, group_id, user_id, created_at, updated_at)
            values (?, ?, ?, current_timestamp, current_timestamp)
            """, "b7-gm-" + suffix, groupId, member.getId());
        for (String endpoint : endpoints) {
            http.perform(get(endpoint).header(HttpHeaders.AUTHORIZATION, memberAuth))
                .andExpect(status().isOk());
        }

        jdbc.update("delete from user_group_member where group_id = ? and user_id = ?", groupId, member.getId());
        for (String endpoint : endpoints) {
            http.perform(get(endpoint).header(HttpHeaders.AUTHORIZATION, memberAuth))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        }
    }

    private void link(String subject, String tableId, String linkId) {
        jdbc.update("""
            insert into subject_table (id, subject_id, table_id, created_at, updated_at)
            values (?, ?, ?, current_timestamp, current_timestamp)
            """, linkId, subject, tableId);
    }

    private void table(String id, String name) {
        jdbc.update("""
            insert into table_info (id, data_source_id, table_schema, name, created_at, updated_at)
            values (?, ?, 'factory', ?, current_timestamp, current_timestamp)
            """, id, datasourceId, name);
    }

    private void column(String id, String tableId, String name) {
        jdbc.update("""
            insert into column_info (id, table_id, name, column_type, created_at, updated_at)
            values (?, ?, ?, 'VARCHAR', current_timestamp, current_timestamp)
            """, id, tableId, name);
    }

    private String table(String tableId) {
        return "/v1/data-sources/" + datasourceId + "/tables/" + tableId;
    }

    private User account(String login, UserRole role) {
        var user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        var saved = users.save(UserMapper.toUserPO(user, "unused"));
        user.setId(saved.getId());
        return user;
    }

    private String bearer(User user) {
        return "Bearer " + keys.create(user.getId(), "permission rules test", null).plaintext();
    }

    private String createService(String code, String subject) throws Exception {
        return json(write(adminAuth, post("/v1/mcp-services"), Map.of(
            "code", code, "name", code,
            "data_scopes", List.of(Map.of("scope_type", "SUBJECT", "reference_id", subject))))).path("id").asText();
    }

    private String publishService(String code, String subject) throws Exception {
        String id = createService(code, subject);
        json(write(adminAuth, post("/v1/mcp-services/" + id + "/publish"), Map.of("release_note", "B7 release")));
        return id;
    }

    private ResultActions putDataScope(String serviceId, String subject) throws Exception {
        return write(adminAuth, put("/v1/mcp-services/" + serviceId + "/data-scope"),
            Map.of("items", List.of(Map.of("scope_type", "SUBJECT", "reference_id", subject))));
    }

    private ResultActions write(String auth, MockHttpServletRequestBuilder request, Map<String, ?> body)
            throws Exception {
        return http.perform(request.header(HttpHeaders.AUTHORIZATION, auth)
            .contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body)));
    }

    private List<String> serviceIds(String auth) throws Exception {
        JsonNode page = json(http.perform(get("/v1/mcp-services?status=PUBLISHED&page=1&size=100")
            .header(HttpHeaders.AUTHORIZATION, auth)));
        return ids(page);
    }

    private List<String> publishedServiceIds(ResultActions result) throws Exception {
        JsonNode list = json(result);
        List<String> values = new ArrayList<>();
        list.forEach(node -> values.add(node.path("id").asText()));
        return values;
    }

    private static List<String> ids(JsonNode page) {
        List<String> values = new ArrayList<>();
        page.path("data").forEach(node -> values.add(node.path("id").asText()));
        return values;
    }

    private static JsonNode json(ResultActions result) throws Exception {
        return JsonUtils.parseJson(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void grant(String subject, String userId) {
        grant(subject, PrincipalType.USER, userId);
    }

    private void grantToGroup(String subject, String groupId) {
        grant(subject, PrincipalType.GROUP, groupId);
    }

    private void grant(String subject, PrincipalType principalType, String principalId) {
        ResourceAclPO acl = aclDAO
            .findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, subject, principalType, principalId)
            .orElseGet(() -> {
                var created = new ResourceAclPO();
                created.setResourceType(ResourceType.SUBJECT);
                created.setResourceId(subject);
                created.setPrincipalType(principalType);
                created.setPrincipalId(principalId);
                return created;
            });
        acl.setPermission(Permission.VIEW);
        aclDAO.saveAndFlush(acl);
    }

    private void revoke(String subject, String userId) {
        aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, subject, PrincipalType.USER, userId)
            .ifPresent(acl -> {
                aclDAO.delete(acl);
                aclDAO.flush();
            });
    }

    private String createChatSessionWithAnswer(User actor, String serviceId, String subject, String answer) {
        RequestContext.setUser(actor);
        try {
            String sessionId = conversations.create(actor.getName(), AssistantMode.chat).id();
            var context = new AssistantPageContext(null, serviceId, null, null, null);
            StartedTurn started = conversations.start(actor.getName(), sessionId, "Historical question", false, null,
                context, TIMEOUT);
            var artifacts = new AssistantArtifacts(
                List.of(new Source("metric", "m-1", "Metric", subject)),
                List.of(),
                List.of(new QueryReference("q-1", serviceId, subject, Map.of("metric", "m"))));
            var reply = new ChatReply(answer, List.of(), true, artifacts, AssistantTrace.EMPTY,
                Set.of(subject), Set.of());
            conversations.finish(actor.getName(), started, reply);
            return sessionId;
        } finally {
            RequestContext.clear();
        }
    }
}
