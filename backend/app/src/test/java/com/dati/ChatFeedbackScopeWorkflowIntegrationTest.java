package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.db.DbType;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpQaSourceType;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.param.ReportQuerySessionArgs;
import com.dati.mcp.domain.service.McpQaLogService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import com.dati.semantic.domain.model.AssistantArtifacts;
import com.dati.semantic.domain.model.AssistantMode;
import com.dati.semantic.domain.model.AssistantPageContext;
import com.dati.semantic.domain.model.AssistantTrace;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.domain.service.AssistantConversationService;
import com.dati.semantic.domain.service.AssistantConversationService.StartedTurn;
import com.dati.semantic.domain.service.AssistantConversationService.Turn;
import com.dati.semantic.domain.service.AssistantGapLogService;
import com.dati.semantic.domain.service.PlatformAssistantTools;
import com.dati.semantic.domain.service.SubjectService;
import com.dati.semantic.repository.dao.AssistantMessageDAO;
import com.dati.semantic.repository.po.AssistantMessagePO;
import com.dati.semantic.repository.po.AssistantProposalPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:chat-feedback-scope;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@ActiveProfiles("test")
@DisplayName("Chat feedback read scope persistence and revocation workflow integration tests")
class ChatFeedbackScopeWorkflowIntegrationTest {

    private static final String OWNER_ID = "feedback-scope-owner";
    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    @Autowired private DataSourceDAO dataSourceDAO;
    @Autowired private SubjectService subjectService;
    @Autowired private McpServiceService mcpServiceService;
    @Autowired private ResourceAclDAO resourceAclDAO;
    @Autowired private AssistantGapLogService gapLogs;
    @Autowired private McpQaLogService qaLogService;
    @Autowired private McpQaLogDAO qaLogDAO;
    @Autowired private PlatformAssistantTools platformTools;
    @Autowired private AssistantConversationService conversations;
    @Autowired private AssistantMessageDAO messageDAO;

    private String suffix;
    private String serviceId;
    private User editor;
    private User viewer;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        RequestContext.setUser(user(OWNER_ID, "admin"));

        var dataSource = new DataSourcePO();
        dataSource.setName("Feedback Scope DS " + suffix);
        dataSource.setType(DbType.MYSQL);
        dataSource.setJdbcUrl("jdbc:mysql://example.invalid/feedback_scope");
        dataSource.setUserName("reader");
        dataSource.setDefaultSchema("mes");
        dataSource.setCreatedBy(OWNER_ID);
        String dataSourceId = dataSourceDAO.saveAndFlush(dataSource).getId();

        var subject = new com.dati.semantic.domain.model.Subject();
        subject.setName("Feedback Scope Subject " + suffix);
        subject.setDatasourceId(dataSourceId);
        subject.setCreatedBy(OWNER_ID);
        subject.setUpdatedBy(OWNER_ID);
        String subjectId = subjectService.createSubject(subject).getId();

        var service = new McpService();
        service.setCode("feedback-scope-" + suffix);
        service.setName("Feedback Scope Service " + suffix);
        service.setCreatedBy(OWNER_ID);
        service.setUpdatedBy(OWNER_ID);
        var scope = new McpServiceDataScope();
        scope.setScopeType(McpDataScopeType.SUBJECT);
        scope.setReferenceId(subjectId);
        serviceId = mcpServiceService.createMcpService(service, List.of(scope));

        editor = user("editor-" + suffix, "editor-" + suffix);
        viewer = user("viewer-" + suffix, "viewer-" + suffix);
        grant(editor.getId(), Permission.EDIT);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("revoking EDIT hides the feedback answer and pending proposal in read and start")
    void revokingEditHidesAnswerProposalAndOutcomes() {
        var feedback = feedbackLog("SECRET_QUESTION_ONE");
        as(editor);
        var conversation = conversations.create(editor.getId(), AssistantMode.platform);

        var baselineTurn = start(editor, conversation.id(), "Baseline question", null);
        finish(editor, baselineTurn, "BASELINE_VISIBLE_ANSWER", List.of(), Set.of());

        var feedbackTurn = start(editor, conversation.id(), "Triage the feedback", null);
        var editServices = new LinkedHashSet<String>();
        String listed = platformTools.listQaLogs(serviceId, List.of(feedback.getId()), null, null, null, 10,
            editServices::add);
        assertThat(listed).contains(feedback.getId());
        assertThat(editServices).containsExactly(serviceId);

        var proposals = new ArrayList<Proposal>();
        String drafted = platformTools.proposePlatformAction(JsonUtils.parseJson("""
            {"kind":"qa_log_triage","target_id":"%s","reason":"hold for review",
             "payload":{"target_status":"IGNORED","reason":"needs later verification"}}
            """.formatted(feedback.getId())), proposals, editServices::add);
        assertThat(drafted).contains("proposal_created");
        assertThat(proposals).singleElement().satisfies(proposal ->
            assertThat(proposal.kind()).isEqualTo("qa_log_triage"));
        assertThat(editServices).containsExactly(serviceId);
        finish(editor, feedbackTurn, "FEEDBACK_ANSWER_SECRET_ONE", proposals, editServices);

        var visible = turn(editor, conversation.id(), feedbackTurn.turnId());
        assertThat(visible.reply()).isEqualTo("FEEDBACK_ANSWER_SECRET_ONE");
        assertThat(visible.proposals()).singleElement().satisfies(saved ->
            assertThat(saved.status()).isEqualTo(AssistantProposalPO.Status.PENDING));

        grant(editor.getId(), Permission.VIEW);

        var hidden = turn(editor, conversation.id(), feedbackTurn.turnId());
        assertThat(hidden.reply()).isNotBlank().doesNotContain("FEEDBACK_ANSWER_SECRET_ONE");
        assertThat(hidden.proposals()).isEmpty();
        assertThat(turn(editor, conversation.id(), baselineTurn.turnId()).reply())
            .isEqualTo("BASELINE_VISIBLE_ANSWER");

        var next = start(editor, conversation.id(), "Continue", null);
        List<String> contents = historyContents(next);
        assertThat(contents).contains("BASELINE_VISIBLE_ANSWER", "Continue");
        assertThat(contents).noneMatch(content -> content.contains("FEEDBACK_ANSWER_SECRET_ONE"));
        String historyText = String.join("\n", contents);
        assertThat(historyText).doesNotContain("qa_log_triage");
        assertThat(historyText).doesNotContain(proposals.getFirst().targetName());
        assertThat(historyText).doesNotContain("\"status\":\"pending\"");
        assertThat(next.historyScope().editServiceIds()).isEmpty();
    }

    @Test
    @DisplayName("feedback edit scope persists on the turn and carries into the next permission-retaining turn")
    void editScopeCarriesAcrossTurnsAndStaysStored() {
        var feedback = feedbackLog("SECRET_QUESTION_TWO");
        as(editor);
        var conversation = conversations.create(editor.getId(), AssistantMode.platform);

        var first = start(editor, conversation.id(), "Read the feedback", null);
        var editServices = new LinkedHashSet<String>();
        String listed = platformTools.listQaLogs(serviceId, List.of(feedback.getId()), null, null, null, 10,
            editServices::add);
        assertThat(listed).contains(feedback.getId());
        assertThat(editServices).containsExactly(serviceId);
        finish(editor, first, "FEEDBACK_ANSWER_SECRET_TWO", List.of(), editServices);

        var second = start(editor, conversation.id(), "Follow up", null);
        assertThat(historyContents(second)).contains("FEEDBACK_ANSWER_SECRET_TWO", "Follow up");
        assertThat(second.historyScope().editServiceIds()).containsExactly(serviceId);
        finish(editor, second, "DOWNSTREAM_ANSWER_SECRET_TWO", List.of(), Set.of());

        var assistantMessages = messageDAO.findBySessionIdOrderByCreatedAtAsc(conversation.id()).stream()
            .filter(message -> "assistant".equals(message.getRole())).toList();
        assertThat(assistantMessages).hasSize(2);
        assertThat(assistantMessages).allSatisfy(message ->
            assertThat(message.getArtifacts().readScope().editServiceIds()).contains(serviceId));
        assertThat(turn(editor, conversation.id(), second.turnId()).reply()).isEqualTo("DOWNSTREAM_ANSWER_SECRET_TWO");

        grant(editor.getId(), Permission.VIEW);

        assertThat(turn(editor, conversation.id(), first.turnId()).reply())
            .doesNotContain("FEEDBACK_ANSWER_SECRET_TWO");
        assertThat(turn(editor, conversation.id(), second.turnId()).reply())
            .doesNotContain("DOWNSTREAM_ANSWER_SECRET_TWO");
        var third = start(editor, conversation.id(), "After revoke", null);
        List<String> contents = historyContents(third);
        assertThat(contents).noneMatch(content -> content.contains("FEEDBACK_ANSWER_SECRET_TWO"));
        assertThat(contents).noneMatch(content -> content.contains("DOWNSTREAM_ANSWER_SECRET_TWO"));
        assertThat(third.historyScope().editServiceIds()).isEmpty();
    }

    @Test
    @DisplayName("VIEW-only users still read ordinary external QA logs without an edit scope")
    void viewOnlyExternalLogIsNotRestricted() {
        grant(viewer.getId(), Permission.VIEW);
        var external = qaLogService.record(serviceId, 1, "10.0.0.1", "10.0.0.1", "Cursor", null, "Cursor/1.0",
            new ReportQuerySessionArgs("External question", "External answer", "Cursor", "answered",
                "missing metric definition"));
        var feedback = feedbackLog("SECRET_QUESTION_THREE");

        as(viewer);
        var conversation = conversations.create(viewer.getId(), AssistantMode.platform);
        var context = new AssistantPageContext(null, serviceId, null, null, null);
        var first = start(viewer, conversation.id(), "Read external log", context);
        var editServices = new LinkedHashSet<String>();
        String listed = platformTools.listQaLogs(serviceId, List.of(external.getId(), feedback.getId()),
            null, null, null, 10, editServices::add);
        assertThat(listed).contains(external.getId()).doesNotContain(feedback.getId());
        assertThat(editServices).isEmpty();
        finish(viewer, first, "EXTERNAL_ANSWER_VISIBLE_THREE", List.of(), editServices);

        assertThat(turn(viewer, conversation.id(), first.turnId()).reply())
            .isEqualTo("EXTERNAL_ANSWER_VISIBLE_THREE");
        var next = start(viewer, conversation.id(), "Follow up external", null);
        assertThat(historyContents(next)).contains("EXTERNAL_ANSWER_VISIBLE_THREE", "Follow up external");
        assertThat(next.historyScope().editServiceIds()).isEmpty();
    }

    private McpQaLogPO feedbackLog(String question) {
        var prompt = new AssistantMessagePO();
        prompt.setId(UUID.randomUUID().toString());
        prompt.setRole("user");
        prompt.setContent(question);
        prompt.setContext(JsonUtils.toJson(new AssistantPageContext(null, serviceId, null, null, null)));
        var answer = new AssistantMessagePO();
        answer.setId(UUID.randomUUID().toString());
        answer.setRole("assistant");
        answer.setContent("Internal answer for " + question);
        answer.setArtifacts(new AssistantArtifacts(List.of(), List.of(), List.of()).persisted());
        gapLogs.report(prompt, answer, "WRONG_ANSWER", "answer needs review");
        McpQaLogPO row = qaLogDAO.findBySourceMessageId(answer.getId()).orElseThrow();
        assertThat(row.getSourceType()).isEqualTo(McpQaSourceType.CHAT_FEEDBACK);
        return row;
    }

    private void grant(String userId, Permission permission) {
        ResourceAclPO acl = resourceAclDAO
            .findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.MCP_SERVICE, serviceId, PrincipalType.USER, userId)
            .orElseGet(() -> {
                var created = new ResourceAclPO();
                created.setResourceType(ResourceType.MCP_SERVICE);
                created.setResourceId(serviceId);
                created.setPrincipalType(PrincipalType.USER);
                created.setPrincipalId(userId);
                return created;
            });
        acl.setPermission(permission);
        resourceAclDAO.saveAndFlush(acl);
    }

    private StartedTurn start(User actor, String conversationId, String message, AssistantPageContext context) {
        as(actor);
        return conversations.start(actor.getId(), conversationId, message, false, null, context, TIMEOUT);
    }

    private void finish(User actor, StartedTurn started, String reply, List<Proposal> proposals,
                        Set<String> editServiceIds) {
        as(actor);
        var chatReply = new ChatReply(reply, proposals, true, AssistantArtifacts.EMPTY, AssistantTrace.EMPTY,
            Set.of(), editServiceIds);
        conversations.finish(actor.getId(), started, chatReply);
    }

    private Turn turn(User actor, String conversationId, String turnId) {
        as(actor);
        return conversations.read(actor.getId(), conversationId).turns().stream()
            .filter(item -> item.id().equals(turnId)).findFirst().orElseThrow();
    }

    private static List<String> historyContents(StartedTurn started) {
        return started.history().stream().map(message -> message.getOrDefault("content", "")).toList();
    }

    private static void as(User user) {
        RequestContext.setUser(user);
    }

    private static User user(String id, String name) {
        var user = new User();
        user.setId(id);
        user.setName(name);
        if ("admin".equals(name)) {
            user.setRole(UserRole.ADMIN);
        }
        return user;
    }
}
