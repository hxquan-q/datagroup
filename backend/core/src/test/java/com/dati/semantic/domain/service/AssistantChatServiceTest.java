package com.dati.semantic.domain.service;

import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.AssistantChatService.ChatReply;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.SubjectPO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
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
    private AssistantChatService service;

    @BeforeEach
    void setUp() {
        llmClient = mock(AssistantChatLlmClient.class);
        subjectDAO = mock(SubjectDAO.class);
        metricDAO = mock(MetricDAO.class);
        termDAO = mock(TermDAO.class);
        metricService = mock(MetricService.class);
        termService = mock(TermService.class);
        permissionService = mock(PermissionService.class);
        service = new AssistantChatService(llmClient, subjectDAO, metricDAO, termDAO,
            metricService, termService, permissionService);
        when(llmClient.configured()).thenReturn(true);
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
        when(metricDAO.findBySubjectId("s1")).thenReturn(List.of(metric));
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
    @DisplayName("chat loops tool calls and returns the final reply")
    void chatToolLoop() {
        seedCatalog();
        when(llmClient.chat(anyList(), anyList()))
            .thenReturn(toolCallResult("search_metrics", "{\"keyword\": \"yield\"}"))
            .thenReturn(finalReply("Found the FPY metric"));

        ChatReply reply = service.chat(List.of(Map.of("role", "user", "content", "find yield metric")));

        assertThat(reply.reply()).isEqualTo("Found the FPY metric");
        assertThat(reply.llmConfigured()).isTrue();
    }

    @Test
    @DisplayName("propose_change creates a proposal without writing")
    void proposeChange() {
        seedCatalog();
        when(permissionService.canSubject("s1", Permission.EDIT)).thenReturn(true);
        when(llmClient.chat(anyList(), anyList()))
            .thenReturn(toolCallResult("propose_change",
                "{\"kind\": \"metric\", \"target_id\": \"m1\", \"field\": \"description\","
                    + " \"proposed_value\": \"ratio of first-pass units\", \"reason\": \"user asked\"}"))
            .thenReturn(finalReply("Drafted the change, please confirm"));

        ChatReply reply = service.chat(List.of(Map.of("role", "user", "content", "update fpy description")));

        assertThat(reply.proposals()).hasSize(1);
        Proposal p = reply.proposals().get(0);
        assertThat(p.kind()).isEqualTo("metric");
        assertThat(p.targetId()).isEqualTo("m1");
        assertThat(p.proposedValue()).isEqualTo("ratio of first-pass units");
        verify(metricService, never()).updateMetric(any(), any());
    }

    @Test
    @DisplayName("propose_change is rejected without edit permission")
    void proposeChangeNoPermission() {
        seedCatalog();
        when(permissionService.canSubject("s1", Permission.EDIT)).thenReturn(false);
        when(llmClient.chat(anyList(), anyList()))
            .thenReturn(toolCallResult("propose_change",
                "{\"kind\": \"metric\", \"target_id\": \"m1\", \"field\": \"description\","
                    + " \"proposed_value\": \"x\", \"reason\": \"r\"}"))
            .thenReturn(finalReply("No permission"));

        ChatReply reply = service.chat(List.of(Map.of("role", "user", "content", "change it")));

        assertThat(reply.proposals()).isEmpty();
    }

    @Test
    @DisplayName("applyProposal writes through the domain service and is idempotent")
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
        ChatReply reply = service.chat(List.of(Map.of("role", "user", "content", "hi")));
        assertThat(reply.llmConfigured()).isFalse();
        verify(llmClient, never()).chat(anyList(), anyList());
    }
}
