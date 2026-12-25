package com.dati;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    private User admin;
    private User editor;
    private User viewer;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        admin = user(OWNER_ID, "admin");
        RequestContext.setUser(admin);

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
    @DisplayName("platform conversations and QA log reads are administrators only")
    void platformAssistantRequiresAdministrator() {
        var feedback = feedbackLog("SECRET_QUESTION_ONE");
        grant(editor.getId(), Permission.EDIT);

        as(editor);
        assertDenied(() -> conversations.create(editor.getId(), AssistantMode.platform));
        assertDenied(() -> platformTools.listQaLogs(serviceId, List.of(feedback.getId()), null, null, null, 10,
            ignored -> { }));
        assertThat(conversations.create(editor.getId(), AssistantMode.chat).mode()).isEqualTo(AssistantMode.chat);
    }

    @Test
    @DisplayName("feedback edit scope persists on administrator turns and carries into the next turn")
    void editScopeCarriesAcrossTurnsAndStaysStored() {
        var feedback = feedbackLog("SECRET_QUESTION_TWO");
        as(admin);
        var conversation = conversations.create(admin.getId(), AssistantMode.platform);

        var first = start(admin, conversation.id(), "Read the feedback", null);
        var editServices = new LinkedHashSet<String>();
        String listed = platformTools.listQaLogs(serviceId, List.of(feedback.getId()), null, null, null, 10,
            editServices::add);
        assertThat(listed).contains(feedback.getId());
        assertThat(editServices).containsExactly(serviceId);
        finish(admin, first, "FEEDBACK_ANSWER_SECRET_TWO", List.of(), editServices);

        var second = start(admin, conversation.id(), "Follow up", null);
        assertThat(historyContents(second)).contains("FEEDBACK_ANSWER_SECRET_TWO", "Follow up");
        assertThat(second.historyScope().editServiceIds()).containsExactly(serviceId);
        finish(admin, second, "DOWNSTREAM_ANSWER_SECRET_TWO", List.of(), Set.of());

        var assistantMessages = messageDAO.findBySessionIdOrderByCreatedAtAsc(conversation.id()).stream()
            .filter(message -> "assistant".equals(message.getRole())).toList();
        assertThat(assistantMessages).hasSize(2);
        assertThat(assistantMessages).allSatisfy(message ->
            assertThat(message.getArtifacts().readScope().editServiceIds()).contains(serviceId));
        assertThat(turn(admin, conversation.id(), second.turnId()).reply()).isEqualTo("DOWNSTREAM_ANSWER_SECRET_TWO");
        assertThat(turn(admin, conversation.id(), first.turnId()).reply()).isEqualTo("FEEDBACK_ANSWER_SECRET_TWO");

        var third = start(admin, conversation.id(), "Continue", null);
        assertThat(historyContents(third)).contains("FEEDBACK_ANSWER_SECRET_TWO", "Follow up",
            "DOWNSTREAM_ANSWER_SECRET_TWO", "Continue");
        assertThat(third.historyScope().editServiceIds()).containsExactly(serviceId);
    }

    @Test
    @DisplayName("service VIEW grants do not open platform log reads, while ordinary users keep chat conversations")
    void serviceViewGrantDoesNotOpenPlatformLogs() {
        grant(viewer.getId(), Permission.VIEW);
        as(admin);
        var external = qaLogService.record(serviceId, 1, "10.0.0.1", "10.0.0.1", "Cursor", null, "Cursor/1.0",
            new ReportQuerySessionArgs("External question", "External answer", "Cursor", "answered",
                "missing metric definition"));
        var feedback = feedbackLog("SECRET_QUESTION_THREE");

        as(viewer);
        var conversation = conversations.create(viewer.getId(), AssistantMode.chat);
        assertDenied(() -> platformTools.listQaLogs(serviceId, List.of(external.getId(), feedback.getId()),
            null, null, null, 10, ignored -> { }));
        var first = start(viewer, conversation.id(), "Read external log", null);
        finish(viewer, first, "EXTERNAL_ANSWER_VISIBLE_THREE", List.of(), Set.of());
        assertThat(turn(viewer, conversation.id(), first.turnId()).reply())
            .isEqualTo("EXTERNAL_ANSWER_VISIBLE_THREE");
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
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
