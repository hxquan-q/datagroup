package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.semantic.domain.service.AssistantChatService.ChatOutcome;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.AssistantMessageDAO;
import com.dati.semantic.repository.dao.AssistantSessionDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.AssistantMessagePO;
import com.dati.semantic.repository.po.AssistantSessionPO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("AssistantChatService tests")
class AssistantChatServiceTest {

    private AssistantChatLlmClient llmClient;
    private SubjectDAO subjectDAO;
    private MetricDAO metricDAO;
    private TermDAO termDAO;
    private MetricService metricService;
    private TermService termService;
    private PermissionService permissionService;
    private AssistantConfigService configService;
    private AssistantSessionDAO sessionDAO;
    private AssistantMessageDAO messageDAO;
    private AssistantChatService service;
    private MockedStatic<RequestContext> context;

    @BeforeEach
    void setUp() {
        llmClient = mock(AssistantChatLlmClient.class);
        subjectDAO = mock(SubjectDAO.class);
        metricDAO = mock(MetricDAO.class);
        termDAO = mock(TermDAO.class);
        metricService = mock(MetricService.class);
        termService = mock(TermService.class);
        permissionService = mock(PermissionService.class);
        configService = mock(AssistantConfigService.class);
        sessionDAO = mock(AssistantSessionDAO.class);
        messageDAO = mock(AssistantMessageDAO.class);
        lenient().when(messageDAO.save(any())).thenAnswer(inv -> inv.getArgument(0));
        service = new AssistantChatService(llmClient, subjectDAO, metricDAO, termDAO,
            metricService, termService, permissionService, configService, sessionDAO, messageDAO);
        when(llmClient.configured()).thenReturn(true);
        when(configService.behavior()).thenReturn(new AssistantConfigService.BehaviorSettings(null, 6, 120));

        context = Mockito.mockStatic(RequestContext.class);
        User user = new User();
        user.setName("admin");
        context.when(RequestContext::getUser).thenReturn(user);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private AssistantSessionPO stubNewSession() {
        AssistantSessionPO session = new AssistantSessionPO();
        session.setId("sess1");
        session.setCreatedBy("admin");
        when(sessionDAO.save(any())).thenReturn(session);
        when(sessionDAO.findById("sess1")).thenReturn(Optional.of(session));
        return session;
    }

    private void seedCatalog() {
        SubjectPO subject = new SubjectPO();
        subject.setId("s1");
        subject.setName("MES");
        when(subjectDAO.findAll()).thenReturn(List.of(subject));
        when(permissionService.canSubject("s1", Permission.VIEW)).thenReturn(true);
        MetricPO metric = new MetricPO();
        metric.setId("m1");
        metric.setSubjectId("s1");
        metric.setName("First Pass Yield");
        metric.setNumeratorExpression("count_first_pass");
        when(metricDAO.searchAssistantCatalog(List.of("s1"), "yield", PageRequest.of(0, 100)))
            .thenReturn(List.of(metric));
        when(metricDAO.findById("m1")).thenReturn(Optional.of(metric));
    }

    private AssistantChatLlmClient.ChatResult toolCallResult(String name, String args) {
        AssistantChatLlmClient.ToolCall call = new AssistantChatLlmClient.ToolCall("c1", name, args);
        return new AssistantChatLlmClient.ChatResult(null, List.of(call),
            Map.of("role", "assistant", "content", ""));
    }

    private AssistantChatLlmClient.ChatResult finalReply(String text) {
        return new AssistantChatLlmClient.ChatResult(text, List.of(),
            Map.of("role", "assistant", "content", text));
    }

    @Test
    @DisplayName("chat creates a session, loops tools, and persists both turns")
    void chatCreatesSession() {
        stubNewSession();
        seedCatalog();
        when(llmClient.chat(anyList(), anyList()))
            .thenReturn(toolCallResult("search_metrics", "{\"keyword\": \"yield\"}"))
            .thenReturn(finalReply("Found the FPY metric"));

        ChatOutcome outcome = service.chat(null, "find yield metric");

        assertThat(outcome.sessionId()).isEqualTo("sess1");
        assertThat(outcome.reply()).isEqualTo("Found the FPY metric");
        verify(messageDAO, org.mockito.Mockito.times(2)).save(any(AssistantMessagePO.class));
        verify(metricDAO).searchAssistantCatalog(List.of("s1"), "yield", PageRequest.of(0, 100));
        verify(metricDAO, never()).findBySubjectId(any());
    }

    @Test
    @DisplayName("propose_change creates a proposal without writing")
    void proposeChange() {
        stubNewSession();
        seedCatalog();
        when(permissionService.canSubject("s1", Permission.EDIT)).thenReturn(true);
        when(llmClient.chat(anyList(), anyList()))
            .thenReturn(toolCallResult("propose_change",
                "{\"kind\": \"metric\", \"target_id\": \"m1\", \"field\": \"description\","
                    + " \"proposed_value\": \"ratio of first-pass units\", \"reason\": \"user asked\"}"))
            .thenReturn(finalReply("Drafted the change, please confirm"));

        ChatOutcome outcome = service.chat(null, "update fpy description");

        assertThat(outcome.proposals()).hasSize(1);
        assertThat(outcome.proposals().get(0).targetId()).isEqualTo("m1");
        verify(metricService, never()).updateMetric(any(), any());
    }

    @Test
    @DisplayName("sessions are owned by their creator")
    void sessionOwnership() {
        AssistantSessionPO foreign = new AssistantSessionPO();
        foreign.setId("sess2");
        foreign.setCreatedBy("someone_else");
        when(sessionDAO.findById("sess2")).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> service.chat("sess2", "hi"))
            .isInstanceOf(DatiException.class);
        assertThatThrownBy(() -> service.sessionMessages("sess2"))
            .isInstanceOf(DatiException.class);
    }

    @Test
    @DisplayName("existing session history is loaded into the prompt")
    void historyLoaded() {
        AssistantSessionPO session = new AssistantSessionPO();
        session.setId("sess1");
        session.setCreatedBy("admin");
        when(sessionDAO.findById("sess1")).thenReturn(Optional.of(session));
        AssistantMessagePO prior = new AssistantMessagePO();
        prior.setRole("user");
        prior.setContent("earlier question");
        when(messageDAO.findBySessionIdOrderByCreatedAtAsc("sess1")).thenReturn(List.of(prior));
        when(llmClient.chat(anyList(), anyList())).thenReturn(finalReply("answer"));

        ChatOutcome outcome = service.chat("sess1", "follow up");

        assertThat(outcome.reply()).isEqualTo("answer");
    }

    @Test
    @DisplayName("applyProposal writes through the domain service with null collections")
    void applyProposal() {
        seedCatalog();
        Proposal p = new Proposal("metric", "m1", "FPY", "description", "", "new desc", "r");

        assertThat(service.applyProposal(p)).isEqualTo("applied");
        org.mockito.ArgumentCaptor<com.dati.semantic.domain.model.Metric> captor =
            org.mockito.ArgumentCaptor.forClass(com.dati.semantic.domain.model.Metric.class);
        verify(metricService).updateMetric(eq("m1"), captor.capture());
        assertThat(captor.getValue().getDimensionMappings()).isNull();
        assertThat(captor.getValue().getAliases()).isNull();
        assertThat(captor.getValue().getParameters()).isNull();

        MetricPO after = metricDAO.findById("m1").orElseThrow();
        after.setDescription("new desc");
        assertThat(service.applyProposal(p)).isEqualTo("already_applied");
    }

    @Test
    @DisplayName("chat reports not-configured without calling the model")
    void notConfigured() {
        when(llmClient.configured()).thenReturn(false);
        ChatOutcome outcome = service.chat(null, "hi");
        assertThat(outcome.llmConfigured()).isFalse();
        verify(llmClient, never()).chat(anyList(), anyList());
    }
}
