package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.service.McpServiceDataScopeService;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.domain.service.McpToolService;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.domain.service.AssistantProposalRegistry;
import com.dati.semantic.domain.service.AssistantProposalService;
import com.dati.semantic.domain.service.PlatformAssistantTools;
import com.dati.semantic.domain.service.SubjectPublishGate;
import com.dati.semantic.repository.dao.AssistantProposalDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.po.AssistantProposalPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The platform assistant delivering data as MCP services, against the real MCP services and metadata database. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:assistant-mcp;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@DisplayName("Platform assistant MCP service proposals")
class AssistantMcpProposalsTest {
    private static final String OWNER = "mcp-assistant-owner";
    private static final String STRANGER = "mcp-assistant-stranger";

    @Autowired private AssistantProposalRegistry registry;
    @Autowired private AssistantProposalService proposals;
    @Autowired private AssistantProposalDAO proposalDAO;
    @Autowired private PlatformAssistantTools tools;
    @Autowired private DataSourceDAO dataSources;
    @Autowired private SubjectDAO subjects;
    @Autowired private SubjectTableDAO subjectTables;
    @Autowired private McpServiceDAO serviceDAO;
    @Autowired private McpServiceService services;
    @Autowired private McpServiceDataScopeService scopes;
    @Autowired private McpServicePublishService publisher;
    @Autowired private McpToolService toolService;
    @Autowired private SubjectPublishGate gate;

    private String sourceId;
    private String subjectId;

    @BeforeEach
    void seed() {
        signIn(OWNER);
        var source = new DataSourcePO();
        source.setName("MES");
        source.setType(DbType.MYSQL);
        source.setJdbcUrl("jdbc:mysql://db.example:3306/mes");
        source.setUserName("reader");
        source.setDefaultSchema("mes");
        source.setCreatedBy(OWNER);
        sourceId = dataSources.save(source).getId();
        subjectId = subject("Sales");
    }

    @AfterEach
    void signOut() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("a create draft is rejected for what the create API rejects, with its error code, and writes nothing")
    void createRejectsWhatTheCreateApiRejects() {
        String taken = "taken-" + suffix();
        service(taken);
        long before = serviceDAO.count();

        assertCode(() -> draftCreate("Bad Code", subjectScope()), ErrorCode.MS_SERVICE_CODE_INVALID);
        assertCode(() -> draftCreate(taken, subjectScope()), ErrorCode.MS_SERVICE_CODE_EXISTS);
        assertCode(() -> draftCreate("empty-" + suffix(), ""), ErrorCode.INVALID_PARAMETER);
        signIn(STRANGER);
        assertCode(() -> draftCreate("foreign-" + suffix(), subjectScope()), ErrorCode.PERMISSION_DENIED);

        assertThat(serviceDAO.count()).isEqualTo(before);
    }

    @Test
    @DisplayName("a create draft names its scopes, writes nothing, and confirming it returns the new service")
    void createDraftAppliesOnConfirmation() {
        String code = "sales-" + suffix();
        Proposal draft = draftCreate(code, subjectScope() + ", {\"scope_type\":\"DATA_SOURCE\",\"reference_id\":\""
            + sourceId + "\",\"access_mode\":\"SCHEMA_SCOPE\",\"allowed_schemas\":[\"mes\",\" archive \",\"mes\"]}");

        JsonNode proposed = JsonUtils.parseJson(draft.proposedValue());
        assertThat(proposed.path("scopes").values().stream().map(JsonNode::asText))
            .containsExactly("主题 Sales", "数据源 MES · schema mes, archive");
        assertThat(proposed.path("scope_refs").get(0)).isEqualTo(JsonUtils.parseJson("""
            {"scope_type":"SUBJECT","reference_id":"%s","access_mode":"IMPORTED_TABLES","allowed_schemas":[]}
            """.formatted(subjectId)));
        assertThat(draft.objectVersion()).isEqualTo("new");
        assertThat(serviceDAO.findAll()).noneMatch(service -> code.equals(service.getCode()));

        String created = proposals.decide(OWNER, store(draft), true, null).resultId();

        McpServicePO service = serviceDAO.findById(created).orElseThrow();
        assertThat(service.getCode()).isEqualTo(code);
        assertThat(service.getStatus()).isEqualTo(McpServiceStatus.DRAFT);
        assertThat(scopes.getDataScope(created)).extracting(McpServiceDataScope::getScopeType)
            .containsExactlyInAnyOrder(McpDataScopeType.SUBJECT, McpDataScopeType.DATA_SOURCE);
    }

    @Test
    @DisplayName("a scope replacement made stale by another scope edit is a conflict; a fresh one replaces the scope")
    void scopeUpdateConflictsWithAConcurrentEdit() {
        String serviceId = service("scoped-" + suffix());
        String other = subject("Finance");
        Proposal draft = scopeUpdate(serviceId, other);
        assertThat(JsonUtils.parseJson(draft.currentValue())).isEqualTo(JsonUtils.parseJson("{\"scopes\":[\"主题 Sales\"]}"));
        assertThat(JsonUtils.parseJson(draft.proposedValue()).path("scopes").get(0).asText()).isEqualTo("主题 Finance");
        String proposalId = store(draft);

        scopes.saveDataScope(serviceId, new ArrayList<>(List.of(scope(McpDataScopeType.DATA_SOURCE, sourceId, serviceId))));
        assertCode(() -> proposals.decide(OWNER, proposalId, true, null), ErrorCode.SM_ASSISTANT_CONFLICT);
        assertThat(proposalDAO.findById(proposalId).orElseThrow().getStatus()).isEqualTo(AssistantProposalPO.Status.PENDING);

        proposals.decide(OWNER, store(scopeUpdate(serviceId, other)), true, null);
        assertThat(scopes.getDataScope(serviceId)).extracting(McpServiceDataScope::getReferenceId).containsExactly(other);
    }

    @Test
    @DisplayName("the assistant may switch read-only tools and disable write tools, but never enable a write tool")
    void toolToggleNeverEnablesAWriteTool() {
        String serviceId = service("tools-" + suffix());

        assertCode(() -> toggle(serviceId, McpToolType.UPDATE_TABLE_INFO, true), ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
        assertCode(() -> toggle(serviceId, McpToolType.PARAMETERIZED_SQL, false), ErrorCode.SM_ASSISTANT_INVALID_DRAFT);

        Proposal enableSql = toggle(serviceId, McpToolType.EXECUTE_SQL, true);
        assertThat(enableSql.targetName()).endsWith(" / execute_sql");
        assertThat(List.of(enableSql.currentValue(), enableSql.proposedValue())).containsExactly("disabled", "enabled");
        proposals.decide(OWNER, store(enableSql), true, null);
        assertThat(enabled(serviceId, McpToolType.EXECUTE_SQL)).isTrue();

        toolService.updatePrebuiltTool(serviceId, McpToolType.UPSERT_TERM, null, true);
        proposals.decide(OWNER, store(toggle(serviceId, McpToolType.UPSERT_TERM, false)), true, null);
        assertThat(enabled(serviceId, McpToolType.UPSERT_TERM)).isFalse();

        String stale = store(toggle(serviceId, McpToolType.GET_TABLE_INFO, true));
        toolService.updatePrebuiltTool(serviceId, McpToolType.GET_TABLE_INFO, null, true);
        assertCode(() -> proposals.decide(OWNER, stale, true, null), ErrorCode.SM_ASSISTANT_CONFLICT);
    }

    @Test
    @DisplayName("publishing is drafted only without blockers and with changes, and conflicts when the draft is edited")
    void publishFollowsThePublishGate() {
        String blockedService = service("blocked-" + suffix(), brokenSubject("Broken", "missing-table"));
        assertThatThrownBy(() -> publish(blockedService)).isInstanceOfSatisfying(DatiException.class, error -> {
            assertThat(error.getCode()).isEqualTo(ErrorCode.MS_SERVICE_VALIDATION_FAILED);
            assertThat(error.getMessage()).contains("missing-table");
        });

        String serviceId = service("release-" + suffix());
        String edited = store(publish(serviceId));
        toolService.updatePrebuiltTool(serviceId, McpToolType.LIST_TABLES, null, true);
        assertCode(() -> proposals.decide(OWNER, edited, true, null), ErrorCode.SM_ASSISTANT_CONFLICT);
        assertThat(serviceDAO.findById(serviceId).orElseThrow().getActiveVersionNumber()).isNull();

        Proposal release = publish(serviceId);
        assertThat(JsonUtils.parseJson(release.currentValue())).isEqualTo(JsonUtils.parseJson(
            "{\"active_version\":null,\"changes\":[\"INITIAL_RELEASE\"]}"));
        assertThat(JsonUtils.parseJson(release.proposedValue()).path("release_note").asText()).isEqualTo("first release");
        String releaseSnapshotId = proposals.decide(OWNER, store(release), true, null).resultId();

        McpServicePO published = serviceDAO.findById(serviceId).orElseThrow();
        assertThat(published.getStatus()).isEqualTo(McpServiceStatus.PUBLISHED);
        assertThat(published.getActiveVersionNumber()).isEqualTo(1);
        assertThat(releaseSnapshotId).isNotBlank().isEqualTo(published.getActiveVersionId());
        assertCode(() -> publish(serviceId), ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
    }

    @Test
    @DisplayName("a service is disabled only when published and enabled only when disabled")
    void statusTransitionsFollowTheLifecycle() {
        String serviceId = service("status-" + suffix());
        assertCode(() -> status(serviceId, "mcp_service_disable"), ErrorCode.MS_SERVICE_STATUS_INVALID);
        publisher.publish(serviceId, null);
        assertCode(() -> status(serviceId, "mcp_service_enable"), ErrorCode.MS_SERVICE_STATUS_INVALID);

        Proposal disable = status(serviceId, "mcp_service_disable");
        assertThat(List.of(disable.field(), disable.currentValue(), disable.proposedValue()))
            .containsExactly("status", "PUBLISHED", "DISABLED");
        proposals.decide(OWNER, store(disable), true, null);
        assertThat(serviceDAO.findById(serviceId).orElseThrow().getStatus()).isEqualTo(McpServiceStatus.DISABLED);

        proposals.decide(OWNER, store(status(serviceId, "mcp_service_enable")), true, null);
        assertThat(serviceDAO.findById(serviceId).orElseThrow().getStatus()).isEqualTo(McpServiceStatus.PUBLISHED);
    }

    @Test
    @DisplayName("the read tools show only viewable services, count enabled tools, and report the publish gate")
    void readToolsShowViewableServicesAndThePublishGate() {
        String blocked = brokenSubject("Unlinked", "gone-table");
        String code = "readable-" + suffix();
        String serviceId = service(code, blocked);
        toolService.updatePrebuiltTool(serviceId, McpToolType.EXECUTE_SQL, null, true);

        JsonNode listed = JsonUtils.parseJson(tools.listMcpServices(code)).path("services");
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).path("enabled_tools").asInt()).isEqualTo(5);
        assertThat(listed.get(0).path("editable").asBoolean()).isTrue();

        JsonNode inspected = JsonUtils.parseJson(tools.inspectMcpService(serviceId));
        assertThat(inspected.path("endpoint_path").asText()).endsWith("/" + code + "/mcp");
        assertThat(inspected.path("scopes").get(0).path("name").asText()).isEqualTo("Unlinked");
        assertThat(inspected.path("tools").values().stream()
            .filter(tool -> tool.path("write").asBoolean()).map(tool -> tool.path("type").asText()))
            .containsExactlyInAnyOrder("UPDATE_TABLE_INFO", "UPDATE_COLUMN_INFO", "UPSERT_TERM");
        assertThat(inspected.path("changes").path("modified_components").get(0).asText()).isEqualTo("INITIAL_RELEASE");
        var expected = gate.preflight(blocked).blockers().stream()
            .map(issue -> Map.of("code", issue.code(), "message", issue.message())).toList();
        assertThat(expected).isNotEmpty();
        assertThat(JsonUtils.parseJson(JsonUtils.toJson(inspected.path("publish_check").path("blockers"))))
            .isEqualTo(JsonUtils.parseJson(JsonUtils.toJson(expected)));
        assertThatThrownBy(() -> publisher.publish(serviceId, null)).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getMessage()).contains(expected.getFirst().get("message")));

        signIn(STRANGER);
        assertThat(JsonUtils.parseJson(tools.listMcpServices(code)).path("services")).isEmpty();
        assertCode(() -> tools.inspectMcpService(serviceId), ErrorCode.PERMISSION_DENIED);
    }

    private Proposal draftCreate(String code, String scopeItems) {
        return registry.propose("mcp_service_create", "mcp_services", JsonUtils.parseJson("""
            {"code":"%s","name":"Sales service","description":"Sales data","data_scopes":[%s]}
            """.formatted(code, scopeItems)), "deliver sales data");
    }

    private Proposal scopeUpdate(String serviceId, String subject) {
        return registry.propose("mcp_scope_update", serviceId,
            JsonUtils.parseJson("{\"data_scopes\":[" + subjectScope(subject) + "]}"), "focus on " + subject);
    }

    private Proposal toggle(String serviceId, McpToolType type, boolean enabled) {
        return registry.propose("mcp_tool_toggle", serviceId,
            JsonUtils.parseJson("{\"tool_type\":\"" + type.name() + "\",\"enabled\":" + enabled + "}"), "tools");
    }

    private Proposal publish(String serviceId) {
        return registry.propose("mcp_publish", serviceId, JsonUtils.parseJson("{\"release_note\":\"first release\"}"),
            "go live");
    }

    private Proposal status(String serviceId, String kind) {
        return registry.propose(kind, serviceId, JsonUtils.parseJson("{}"), "status change");
    }

    private boolean enabled(String serviceId, McpToolType type) {
        return toolService.listTools(serviceId).prebuilt().stream()
            .filter(tool -> tool.getToolType() == type).findFirst().orElseThrow().isEnabled();
    }

    private String subjectScope() {
        return subjectScope(subjectId);
    }

    private static String subjectScope(String id) {
        return "{\"scope_type\":\"SUBJECT\",\"reference_id\":\"" + id + "\"}";
    }

    private String service(String code) {
        return service(code, subjectId);
    }

    private String service(String code, String subject) {
        var service = new McpService();
        service.setCode(code);
        service.setName("Service " + code);
        service.setCreatedBy(OWNER);
        return services.createMcpService(service, new ArrayList<>(List.of(scope(McpDataScopeType.SUBJECT, subject, null))));
    }

    private static McpServiceDataScope scope(McpDataScopeType type, String referenceId, String serviceId) {
        var scope = new McpServiceDataScope();
        scope.setServiceId(serviceId);
        scope.setScopeType(type);
        scope.setReferenceId(referenceId);
        return scope;
    }

    private String subject(String name) {
        var subject = new SubjectPO();
        subject.setName(name);
        subject.setDatasourceId(sourceId);
        subject.setCreatedBy(OWNER);
        return subjects.save(subject).getId();
    }

    /** A subject linked to a table that does not exist, which the publish gate reports as a blocker. */
    private String brokenSubject(String name, String missingTableId) {
        String id = subject(name);
        var link = new SubjectTablePO();
        link.setSubjectId(id);
        link.setTableId(missingTableId);
        link.setCreatedBy(OWNER);
        subjectTables.save(link);
        return id;
    }

    private String store(Proposal draft) {
        var stored = new AssistantProposalPO();
        stored.setConversationId(UUID.randomUUID().toString());
        stored.setTurnId(UUID.randomUUID().toString());
        stored.setStatus(AssistantProposalPO.Status.PENDING);
        stored.setCreatedBy(OWNER);
        stored.setDraft(JsonUtils.toJson(draft));
        return proposalDAO.save(stored).getId();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static void signIn(String userId) {
        var user = new User();
        user.setId(userId);
        user.setName(userId);
        RequestContext.setUser(user);
    }

    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(code));
    }
}
