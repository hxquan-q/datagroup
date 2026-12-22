package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantArtifacts.MetricEvidence;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryReference;
import com.dati.semantic.domain.model.AssistantArtifacts.QueryResult;
import com.dati.semantic.domain.model.AssistantArtifacts.Source;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantConversationService;
import com.dati.semantic.domain.service.AssistantConversationService.StartedTurn;
import com.dati.semantic.domain.service.SubjectService;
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

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:chat-gap-http-workflow;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "auth.admin-users=admin"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("Experience Chat active feedback HTTP workflow integration tests")
class ChatGapHttpWorkflowIntegrationTest {

    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    @Autowired private MockMvc http;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;
    @Autowired private DataSourceDAO dataSourceDAO;
    @Autowired private SubjectService subjectService;
    @Autowired private McpServiceService mcpServiceService;
    @Autowired private ResourceAclDAO resourceAclDAO;
    @Autowired private AssistantConversationService conversations;
    @Autowired private McpQaLogDAO qaLogDAO;

    private String suffix;
    private User owner;
    private User reporter;
    private User peer;
    private String reporterToken;
    private String peerToken;
    private String subjectId;
    private String serviceId;
    private String otherServiceId;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        owner = createUser("chat-gap-owner-" + suffix);
        reporter = createUser("chat-gap-reporter-" + suffix);
        peer = createUser("chat-gap-peer-" + suffix);
        reporterToken = bearer(reporter.getId());
        peerToken = bearer(peer.getId());

        as(owner);
        var dataSource = new DataSourcePO();
        dataSource.setName("Chat Gap DS " + suffix);
        dataSource.setType(DbType.MYSQL);
        dataSource.setJdbcUrl("jdbc:mysql://example.invalid/chat_gap_" + suffix);
        dataSource.setUserName("reader");
        dataSource.setDefaultSchema("mes");
        dataSource.setCreatedBy(owner.getId());
        String dataSourceId = dataSourceDAO.saveAndFlush(dataSource).getId();

        var subject = new Subject();
        subject.setName("Chat Gap Subject " + suffix);
        subject.setDatasourceId(dataSourceId);
        subject.setCreatedBy(owner.getId());
        subject.setUpdatedBy(owner.getId());
        subjectId = subjectService.createSubject(subject).getId();

        serviceId = createService("chat-gap-svc-" + suffix, "Chat Gap Service " + suffix);
        otherServiceId = createService("chat-gap-other-" + suffix, "Other Service " + suffix);

        grantSubject(reporter.getId(), Permission.VIEW);
        grantService(serviceId, reporter.getId(), Permission.VIEW);
        grantService(serviceId, peer.getId(), Permission.VIEW);
        grantService(otherServiceId, reporter.getId(), Permission.VIEW);
        RequestContext.clear();
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("plain rating stores feedback without creating a QA log, while active DOWN reports minimal evidence and withdraws on UP or null")
    void plainRatingActiveDownReportAndWithdraw() throws Exception {
        String sessionId = createChatSession(reporter);
        var answer = finishAnsweredTurn(reporter, sessionId, "Why is line 1 FPY down?", 14);

        assertTurn(reporterToken, sessionId, answer.turnId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turns[0].gap_reportable").value(true));

        putFeedback(reporterToken, answer.replyId(), Map.of("feedback", "DOWN"))
                .andExpect(status().isNoContent());
        assertThat(qaLogDAO.findBySourceMessageId(answer.replyId())).isEmpty();
        assertTurn(reporterToken, sessionId, answer.turnId())
                .andExpect(jsonPath("$.turns[0].feedback").value("DOWN"));

        putFeedback(reporterToken, answer.replyId(), Map.of(
                "feedback", "DOWN",
                "report_gap", true,
                "category", "WRONG_ANSWER",
                "description", "FPY should exclude rework units"))
                .andExpect(status().isNoContent());

        McpQaLogPO reported = qaLogDAO.findBySourceMessageId(answer.replyId()).orElseThrow();
        assertThat(reported.getServiceId()).isEqualTo(serviceId);
        assertThat(reported.getSnapshotVersion()).isEqualTo(14);
        assertThat(reported.getSourceType()).isEqualTo(McpQaSourceType.CHAT_FEEDBACK);
        assertThat(reported.getSourceCategory()).isEqualTo("WRONG_ANSWER");
        assertThat(reported.getOutcome()).isEqualTo("answered");
        assertThat(reported.getQuestion()).isEqualTo("Why is line 1 FPY down?");
        assertThat(reported.getKnowledgeGaps()).isEqualTo("FPY should exclude rework units");
        assertThat(reported.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);

        Map<String, Object> summary = JsonUtils.toMap(reported.getAnswerSummary());
        assertThat(summary).containsOnlyKeys("category", "metrics")
                .containsEntry("category", "WRONG_ANSWER");
        assertThat(summary.get("metrics")).isEqualTo(List.of(
                Map.of("name", "First Pass Yield", "code", "fpy", "revision", 7)));
        assertThat(reported.getAnswerSummary()).doesNotContain(
                "SECRET_ANSWER_BODY", "SECRET_ROW_VALUE", "SECRET_FILTER_VALUE",
                "SECRET_REASONING", "FPY should exclude rework units");

        putFeedback(reporterToken, answer.replyId(), Map.of("feedback", "UP"))
                .andExpect(status().isNoContent());
        assertThat(qaLogDAO.findBySourceMessageId(answer.replyId()).orElseThrow().getTriageStatus())
                .isEqualTo(McpQaTriageStatus.WITHDRAWN);

        putFeedback(reporterToken, answer.replyId(), Map.of(
                "feedback", "DOWN",
                "report_gap", true,
                "category", "MISSING_KNOWLEDGE",
                "description", "Reopened with clearer note"))
                .andExpect(status().isNoContent());
        McpQaLogPO reopened = qaLogDAO.findBySourceMessageId(answer.replyId()).orElseThrow();
        assertThat(reopened.getId()).isEqualTo(reported.getId());
        assertThat(reopened.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(reopened.getSourceCategory()).isEqualTo("MISSING_KNOWLEDGE");
        assertThat(reopened.getKnowledgeGaps()).isEqualTo("Reopened with clearer note");
        assertThat(qaCount(answer.replyId())).isEqualTo(1L);

        http.perform(put("/v1/assistant/messages/" + answer.replyId() + "/feedback")
                        .header(HttpHeaders.AUTHORIZATION, reporterToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"feedback\":null}"))
                .andExpect(status().isNoContent());
        assertThat(qaLogDAO.findBySourceMessageId(answer.replyId()).orElseThrow().getTriageStatus())
                .isEqualTo(McpQaTriageStatus.WITHDRAWN);
    }

    @Test
    @DisplayName("FAILED turn owner reports and deduplicates in place, while another user with VIEW on the same service is rejected")
    void failedTurnReportDeduplicatesAndRejectsForeignViewer() throws Exception {
        String sessionId = createChatSession(reporter);
        String failedTurnId = createFailedTurn(reporter, sessionId, "Query timed out for workshop A");

        assertTurn(reporterToken, sessionId, failedTurnId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turns[0].status").value("FAILED"))
                .andExpect(jsonPath("$.turns[0].gap_reportable").value(true));

        postReportGap(peerToken, failedTurnId, Map.of(
                "category", "QUERY_FAILED",
                "description", "foreign user attempt"))
                .andExpect(status().isNotFound());
        assertThat(qaLogDAO.findBySourceMessageId(failedTurnId)).isEmpty();

        postReportGap(reporterToken, failedTurnId, Map.of(
                "category", "QUERY_FAILED",
                "description", "initial timeout note"))
                .andExpect(status().isNoContent());

        McpQaLogPO first = qaLogDAO.findBySourceMessageId(failedTurnId).orElseThrow();
        assertThat(first.getServiceId()).isEqualTo(serviceId);
        assertThat(first.getSnapshotVersion()).isNull();
        assertThat(first.getOutcome()).isEqualTo("failed");
        assertThat(first.getSourceType()).isEqualTo(McpQaSourceType.CHAT_FEEDBACK);
        assertThat(first.getSourceCategory()).isEqualTo("QUERY_FAILED");
        assertThat(first.getKnowledgeGaps()).isEqualTo("initial timeout note");
        assertThat(first.getTriageStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(JsonUtils.toMap(first.getAnswerSummary())).isEqualTo(Map.of("category", "QUERY_FAILED"));

        postReportGap(reporterToken, failedTurnId, Map.of(
                "category", "OTHER",
                "description", "updated timeout details"))
                .andExpect(status().isNoContent());

        McpQaLogPO updated = qaLogDAO.findBySourceMessageId(failedTurnId).orElseThrow();
        assertThat(updated.getId()).isEqualTo(first.getId());
        assertThat(qaCount(failedTurnId)).isEqualTo(1L);
        assertThat(updated.getSourceCategory()).isEqualTo("OTHER");
        assertThat(updated.getKnowledgeGaps()).isEqualTo("updated timeout details");
        assertThat(updated.getSnapshotVersion()).isNull();

        String answeredSessionId = createChatSession(reporter);
        var answered = finishAnsweredTurn(reporter, answeredSessionId, "Answered turn", 9);
        postReportGap(reporterToken, answered.turnId(), Map.of(
                "category", "WRONG_ANSWER",
                "description", "must use feedback endpoint"))
                .andExpect(status().isBadRequest());
        putFeedback(peerToken, answered.replyId(), Map.of(
                "feedback", "DOWN",
                "report_gap", true,
                "category", "WRONG_ANSWER"))
                .andExpect(status().isNotFound());
        assertThat(qaLogDAO.findBySourceMessageId(answered.replyId())).isEmpty();
    }

    @Test
    @DisplayName("client-supplied service_id or snapshot_version and invalid report_gap combinations are rejected")
    void rejectsForgedServiceParametersAndInvalidCombinations() throws Exception {
        String sessionId = createChatSession(reporter);
        var answer = finishAnsweredTurn(reporter, sessionId, "Forged parameter check", 11);
        String failedSessionId = createChatSession(reporter);
        String failedTurnId = createFailedTurn(reporter, failedSessionId, "Forged failed turn");

        putFeedback(reporterToken, answer.replyId(), Map.of(
                "feedback", "DOWN",
                "report_gap", true,
                "category", "WRONG_ANSWER",
                "service_id", otherServiceId))
                .andExpect(status().isBadRequest());
        putFeedback(reporterToken, answer.replyId(), Map.of(
                "feedback", "DOWN",
                "report_gap", true,
                "category", "WRONG_ANSWER",
                "snapshot_version", 999))
                .andExpect(status().isBadRequest());
        putFeedback(reporterToken, answer.replyId(), Map.of(
                "feedback", "UP",
                "report_gap", true,
                "category", "WRONG_ANSWER"))
                .andExpect(status().isBadRequest());

        postReportGap(reporterToken, failedTurnId, Map.of(
                "category", "QUERY_FAILED",
                "service_id", otherServiceId))
                .andExpect(status().isBadRequest());
        postReportGap(reporterToken, failedTurnId, Map.of(
                "category", "QUERY_FAILED",
                "snapshot_version", 999))
                .andExpect(status().isBadRequest());

        assertThat(qaLogDAO.findBySourceMessageId(answer.replyId())).isEmpty();
        assertThat(qaLogDAO.findBySourceMessageId(failedTurnId)).isEmpty();
    }

    @Test
    @DisplayName("revoking service VIEW flips gap_reportable off and rejects active reporting for both answered and FAILED turns")
    void revokingServiceViewRejectsReporting() throws Exception {
        String answeredSession = createChatSession(reporter);
        var answer = finishAnsweredTurn(reporter, answeredSession, "Check after revoke", 16);
        String failedSession = createChatSession(reporter);
        String failedTurnId = createFailedTurn(reporter, failedSession, "Failed before revoke");

        revokeService(serviceId, reporter.getId());

        assertTurn(reporterToken, answeredSession, answer.turnId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turns[0].gap_reportable").value(false));
        assertTurn(reporterToken, failedSession, failedTurnId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turns[0].gap_reportable").value(false));

        putFeedback(reporterToken, answer.replyId(), Map.of(
                "feedback", "DOWN",
                "report_gap", true,
                "category", "WRONG_ANSWER",
                "description", "should fail after revoke"))
                .andExpect(status().isForbidden());
        postReportGap(reporterToken, failedTurnId, Map.of(
                "category", "QUERY_FAILED",
                "description", "should fail after revoke"))
                .andExpect(status().isForbidden());

        assertThat(qaLogDAO.findBySourceMessageId(answer.replyId())).isEmpty();
        assertThat(qaLogDAO.findBySourceMessageId(failedTurnId)).isEmpty();
    }

    private ResultActions putFeedback(String token, String replyId, Map<String, Object> body) throws Exception {
        return http.perform(put("/v1/assistant/messages/" + replyId + "/feedback")
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(body)));
    }

    private ResultActions postReportGap(String token, String turnId, Map<String, Object> body) throws Exception {
        return http.perform(post("/v1/assistant/turns/" + turnId + "/report-gap")
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JsonUtils.toJson(body)));
    }

    private ResultActions assertTurn(String token, String sessionId, String expectedTurnId) throws Exception {
        return http.perform(get("/v1/assistant/sessions/" + sessionId)
                        .header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(jsonPath("$.turns[0].id").value(expectedTurnId));
    }

    private String createChatSession(User actor) {
        as(actor);
        try {
            return conversations.create(actor.getName(), AssistantMode.chat).id();
        } finally {
            RequestContext.clear();
        }
    }

    private AnsweredTurn finishAnsweredTurn(User actor, String sessionId, String question, int serviceVersion) {
        as(actor);
        try {
            var context = new AssistantPageContext(null, serviceId, null, null, null);
            StartedTurn started = conversations.start(actor.getName(), sessionId, question, false, null, context, TIMEOUT);
            var evidence = new MetricEvidence("First Pass Yield", "fpy", 7, serviceVersion,
                    "Asia/Shanghai", List.of("workshop"), Map.of("workshop", "SECRET_FILTER_VALUE"));
            var artifacts = new AssistantArtifacts(
                    List.of(new Source("metric", "m-1", "First Pass Yield", subjectId)),
                    List.of(new QueryResult(List.of("fpy"), List.of(List.of("SECRET_ROW_VALUE")), false, true, evidence)),
                    List.of(new QueryReference("q-1", serviceId, subjectId, Map.of("metric", "fpy"))));
            var trace = new AssistantTrace("SECRET_REASONING", List.of(), null);
            var reply = new ChatReply("SECRET_ANSWER_BODY", List.of(), true, artifacts, trace, Set.of(subjectId), Set.of());
            var finished = conversations.finish(actor.getName(), started, reply);
            return new AnsweredTurn(started.turnId(), finished.turn().replyId());
        } finally {
            RequestContext.clear();
        }
    }

    private String createFailedTurn(User actor, String sessionId, String question) {
        as(actor);
        try {
            var context = new AssistantPageContext(null, serviceId, null, null, null);
            StartedTurn started = conversations.start(actor.getName(), sessionId, question, false, null, context, TIMEOUT);
            conversations.fail(actor.getName(), started);
            return started.turnId();
        } finally {
            RequestContext.clear();
        }
    }

    private long qaCount(String sourceMessageId) {
        Long count = jdbc.queryForObject(
                "select count(*) from mcp_qa_log where source_message_id = ?", Long.class, sourceMessageId);
        return count == null ? 0L : count;
    }

    private String createService(String code, String name) {
        var service = new McpService();
        service.setCode(code);
        service.setName(name);
        service.setCreatedBy(owner.getId());
        service.setUpdatedBy(owner.getId());
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId(subjectId);
        return mcpServiceService.createMcpService(service, List.of(scope));
    }

    private User createUser(String login) {
        var user = new User();
        user.setName(login);
        user.setDisplayName(login);
        var saved = users.save(UserMapper.toUserPO(user, "unused"));
        user.setId(saved.getId());
        return user;
    }

    private String bearer(String userId) {
        return "Bearer " + keys.create(userId, "chat-gap-http-test", null).plaintext();
    }

    private void grantService(String targetServiceId, String userId, Permission permission) {
        grant(ResourceType.MCP_SERVICE, targetServiceId, userId, permission);
    }

    private void grantSubject(String userId, Permission permission) {
        grant(ResourceType.SUBJECT, subjectId, userId, permission);
    }

    private void grant(ResourceType type, String resourceId, String userId, Permission permission) {
        ResourceAclPO acl = resourceAclDAO
                .findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                        type, resourceId, PrincipalType.USER, userId)
                .orElseGet(() -> {
                    var created = new ResourceAclPO();
                    created.setResourceType(type);
                    created.setResourceId(resourceId);
                    created.setPrincipalType(PrincipalType.USER);
                    created.setPrincipalId(userId);
                    return created;
                });
        acl.setPermission(permission);
        resourceAclDAO.saveAndFlush(acl);
    }

    private void revokeService(String targetServiceId, String userId) {
        resourceAclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.MCP_SERVICE, targetServiceId, PrincipalType.USER, userId)
                .ifPresent(acl -> {
                    resourceAclDAO.delete(acl);
                    resourceAclDAO.flush();
                });
    }

    private static void as(User user) {
        RequestContext.setUser(user);
    }

    private record AnsweredTurn(String turnId, String replyId) {}
}
