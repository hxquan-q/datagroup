package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.common.template.CompiledTemplate;
import com.dati.common.template.HandlebarsStyleParser;
import com.dati.common.template.TemplateParseException;
import com.dati.common.template.TemplateParser;
import com.dati.mcp.domain.model.McpPrompt;
import com.dati.mcp.repository.dao.McpPromptDAO;
import com.dati.mcp.repository.po.McpPromptPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("McpPromptService unit tests")
class McpPromptServiceTest {

    @Mock
    private McpPromptDAO promptDAO;

    @Mock
    private TemplateParser templateParser;

    @Mock
    private com.dati.permission.domain.service.PermissionService permissionService;

    @Captor
    ArgumentCaptor<List<McpPromptPO>> captor;

    @InjectMocks
    private McpPromptService promptService;

    private McpPrompt testPrompt;
    private McpPromptPO testPromptPO;

    @BeforeEach
    void setUp() {
        testPrompt = TestFixtures.createTestMcpPrompt();
        testPromptPO = new McpPromptPO();
        testPromptPO.setId(TestFixtures.TEST_MCP_PROMPT_ID);
        testPromptPO.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        testPromptPO.setName("analyze_table");
        testPromptPO.setDescription("分析指定表的数据");
        testPromptPO.setContent("请分析 {{table}} 表的数据。");
        testPromptPO.setParameters("[{\"name\":\"table\",\"description\":\"表名\",\"required\":true}]");
        testPromptPO.setEnabled(true);
    }

    @Test
    @DisplayName("Create Prompt - success")
    void createPrompt_success() {
        when(promptDAO.existsByServiceIdAndName(TestFixtures.TEST_MCP_SERVICE_ID, "analyze_table")).thenReturn(false);
        CompiledTemplate compiled = mock(CompiledTemplate.class);
        when(compiled.getVariables()).thenReturn(Set.of("table"));
        when(templateParser.parse(testPrompt.getContent())).thenReturn(compiled);
        when(promptDAO.save(any(McpPromptPO.class))).thenReturn(testPromptPO);

        String result = promptService.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt);

        assertThat(result).isEqualTo(TestFixtures.TEST_MCP_PROMPT_ID);
    }

    @Test
    @DisplayName("Create Prompt - throws on duplicate name")
    void createPrompt_nameExists_throws() {
        when(promptDAO.existsByServiceIdAndName(TestFixtures.TEST_MCP_SERVICE_ID, "analyze_table")).thenReturn(true);

        DatiException ex = assertThrows(DatiException.class, () ->
            promptService.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt)
        );
        assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_PROMPT_NAME_EXISTS);
    }

    @Test
    @DisplayName("content references {{xxx}} not defined in parameters → rejected")
    void createPrompt_undefined_throws() {
        testPrompt.setContent("请分析 {{table}} 和 {{status}} 的数据。");
        CompiledTemplate compiled = mock(CompiledTemplate.class);
        when(compiled.getVariables()).thenReturn(Set.of("table", "status"));
        when(templateParser.parse(testPrompt.getContent())).thenReturn(compiled);

        DatiException ex = assertThrows(DatiException.class, () ->
            promptService.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt)
        );
        assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_PROMPT_ARG_MISMATCH);
        assertThat(ex.getArgs()[0].toString()).contains("status");
    }

    @Test
    @DisplayName("parameter defined but not referenced in content → rejected (two-way validation)")
    void createPrompt_unusedParameter_throws() {
        testPrompt.setContent("请分析 {{table}} 表的数据。");
        testPrompt.setParameters(java.util.List.of(
            TestFixtures.createTestPromptParameter("table", "表名", true),
            TestFixtures.createTestPromptParameter("limit", "限制条数", false)
        ));
        CompiledTemplate compiled = mock(CompiledTemplate.class);
        when(compiled.getVariables()).thenReturn(Set.of("table"));
        when(templateParser.parse(testPrompt.getContent())).thenReturn(compiled);

        DatiException ex = assertThrows(DatiException.class, () ->
            promptService.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt)
        );
        assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_PROMPT_ARG_MISMATCH);
        assertThat(ex.getArgs()[0].toString()).contains("limit");
    }

    @Test
    @DisplayName("content template syntax error (unclosed {{) → rejected")
    void createPrompt_unclosedBraces_throws() {
        testPrompt.setContent("请分析 {{table 表的数据。");
        when(templateParser.parse(testPrompt.getContent()))
            .thenThrow(new TemplateParseException("Unclosed '{{'"));

        DatiException ex = assertThrows(DatiException.class, () ->
            promptService.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt)
        );
        assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_TEMPLATE_SYNTAX_ERROR);
    }

    @Test
    @DisplayName("content template syntax error (missing {{/if}}) → rejected")
    void createPrompt_unclosedIf_throws() {
        testPrompt.setContent("{{#if table}}请分析 {{table}}");
        when(templateParser.parse(testPrompt.getContent()))
            .thenThrow(new TemplateParseException("Unclosed '{{#if table}}'"));

        DatiException ex = assertThrows(DatiException.class, () ->
            promptService.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt)
        );
        assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_TEMPLATE_SYNTAX_ERROR);
    }

    @Test
    @DisplayName("escaped \\{{ in content is not treated as a variable")
    void createPrompt_escapedPlaceholder_notAVariable() {
        when(promptDAO.existsByServiceIdAndName(TestFixtures.TEST_MCP_SERVICE_ID, "analyze_table")).thenReturn(false);
        testPrompt.setContent("请使用 \\{{table}} 的写法。");
        testPrompt.setParameters(List.of());
        CompiledTemplate compiled = mock(CompiledTemplate.class);
        when(compiled.getVariables()).thenReturn(Set.of());
        when(templateParser.parse(testPrompt.getContent())).thenReturn(compiled);
        when(promptDAO.save(any(McpPromptPO.class))).thenReturn(testPromptPO);

        String result = promptService.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt);
        assertThat(result).isEqualTo(TestFixtures.TEST_MCP_PROMPT_ID);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullAndEmptySource
    @org.junit.jupiter.params.provider.ValueSource(strings = {"  "})
    void creatingAPromptRequiresContent(String content) {
        testPrompt.setContent(content);
        assertThat(assertThrows(DatiException.class, () ->
            promptService.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt)).getCode())
            .isEqualTo(ErrorCode.INVALID_PARAMETER);
    }

    @Test
    void scannedPromptParametersExcludeServerSuppliedValues() {
        var service = new McpPromptService(promptDAO, new HandlebarsStyleParser(), permissionService);
        testPrompt.setContent("Report {{table}} on {{_date}}");
        when(promptDAO.save(any(McpPromptPO.class))).thenReturn(testPromptPO);
        assertThat(service.createPrompt(testPrompt.getServiceId(), testPrompt)).isEqualTo(testPromptPO.getId());
    }

    @Test
    void editingOnlyParametersValidatesThemAgainstTheStoredTemplate() {
        when(promptDAO.findByServiceIdAndId(testPrompt.getServiceId(), testPrompt.getId()))
            .thenReturn(Optional.of(testPromptPO));
        var service = new McpPromptService(promptDAO, new HandlebarsStyleParser(), permissionService);
        testPrompt.setContent(null);
        testPrompt.setParameters(List.of());
        assertThat(assertThrows(DatiException.class, () -> service.updatePrompt(testPrompt, null)).getCode())
            .isEqualTo(ErrorCode.MS_PROMPT_ARG_MISMATCH);
        assertThat(testPromptPO.getParameters()).contains("table");
    }

    @Test
    void rejectsInvalidParameterDefinitions() {
        var service = new McpPromptService(promptDAO, new HandlebarsStyleParser(), permissionService);
        var table = TestFixtures.createTestPromptParameter("table", "Table", true);
        var duplicate = TestFixtures.createTestPromptParameter("table", "Optional table", false);
        var unnamed = TestFixtures.createTestPromptParameter(" ", "Empty", false);
        var reserved = TestFixtures.createTestPromptParameter("_date", "Date", true);
        for (var invalid : java.util.Arrays.asList(duplicate, unnamed, reserved, null)) {
            testPrompt.setParameters(java.util.Arrays.asList(table, invalid));
            assertThat(assertThrows(DatiException.class, () ->
                service.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt)).getCode())
                .isEqualTo(ErrorCode.MS_PROMPT_ARG_MISMATCH);
        }
    }

    @Test
    @DisplayName("Update Prompt - success (with enabled flag)")
    void updatePrompt_success() {
        when(promptDAO.findByServiceIdAndId(TestFixtures.TEST_MCP_SERVICE_ID, TestFixtures.TEST_MCP_PROMPT_ID))
            .thenReturn(Optional.of(testPromptPO));
        CompiledTemplate compiled = mock(CompiledTemplate.class);
        when(compiled.getVariables()).thenReturn(Set.of("table"));
        when(templateParser.parse(testPrompt.getContent())).thenReturn(compiled);

        testPrompt.setEnabled(false);
        promptService.updatePrompt(testPrompt, false);

        verify(promptDAO).save(testPromptPO);
        assertThat(testPromptPO.getEnabled()).isFalse();
    }

    @Test
    @DisplayName("Update Prompt - partial update: content only merges persisted parameters (BUG-20260809-002)")
    void updatePrompt_contentOnly_mergesPersistedParameters() {
        when(promptDAO.findByServiceIdAndId(TestFixtures.TEST_MCP_SERVICE_ID, TestFixtures.TEST_MCP_PROMPT_ID))
            .thenReturn(Optional.of(testPromptPO));
        CompiledTemplate compiled = mock(CompiledTemplate.class);
        when(compiled.getVariables()).thenReturn(Set.of("table"));
        when(templateParser.parse("请分析 {{table}} 表的数据。")).thenReturn(compiled);

        McpPrompt partial = new McpPrompt();
        partial.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        partial.setId(TestFixtures.TEST_MCP_PROMPT_ID);
        partial.setContent("请分析 {{table}} 表的数据。");
        // parameters not provided (null) - must merge from persisted PO instead of treating as empty
        // Note: McpPrompt.parameters defaults to an empty list; explicitly null here to simulate
        // the controller→assembler pass-through (request without parameters field).
        partial.setParameters(null);
        promptService.updatePrompt(partial, null);

        verify(promptDAO).save(testPromptPO);
        assertThat(testPromptPO.getContent()).isEqualTo("请分析 {{table}} 表的数据。");
        assertThat(testPromptPO.getEnabled()).isTrue(); // enabled not provided → unchanged
    }

    @Test
    @DisplayName("Update Prompt - enabled not provided keeps persisted value (BUG-20260809-002)")
    void updatePrompt_enabledNotProvided_keepsPersistedValue() {
        testPromptPO.setEnabled(false);
        when(promptDAO.findByServiceIdAndId(TestFixtures.TEST_MCP_SERVICE_ID, TestFixtures.TEST_MCP_PROMPT_ID))
            .thenReturn(Optional.of(testPromptPO));
        CompiledTemplate compiled = mock(CompiledTemplate.class);
        when(compiled.getVariables()).thenReturn(Set.of("table"));
        when(templateParser.parse(testPrompt.getContent())).thenReturn(compiled);

        testPrompt.setEnabled(false);
        promptService.updatePrompt(testPrompt, null);

        verify(promptDAO).save(testPromptPO);
        assertThat(testPromptPO.getEnabled()).isFalse();
    }

    @Test
    @DisplayName("Update Prompt - explicit empty parameters clears persisted params (empty list != not provided)")
    void updatePrompt_explicitEmptyParameters_clearsPersisted() {
        when(promptDAO.findByServiceIdAndId(TestFixtures.TEST_MCP_SERVICE_ID, TestFixtures.TEST_MCP_PROMPT_ID))
            .thenReturn(Optional.of(testPromptPO));
        CompiledTemplate compiled = mock(CompiledTemplate.class);
        when(compiled.getVariables()).thenReturn(Set.of());
        when(templateParser.parse("plain text")).thenReturn(compiled);

        McpPrompt partial = new McpPrompt();
        partial.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        partial.setId(TestFixtures.TEST_MCP_PROMPT_ID);
        partial.setContent("plain text");
        partial.setParameters(List.of()); // explicit empty → clear, not merge
        promptService.updatePrompt(partial, null);

        verify(promptDAO).save(testPromptPO);
        assertThat(testPromptPO.getContent()).isEqualTo("plain text");
        assertThat(testPromptPO.getParameters()).isEqualTo("[]");
    }

    @Test
    @DisplayName("Update Prompt - activation alone preserves the latest definition")
    void updatePrompt_activationOnly_preservesLatestDefinition() {
        String latestName = "reviewed_handoff";
        String latestContent = "Summarize the latest {{shift}} handoff.";
        String latestDescription = "Revised by another editor.";
        String latestParameters = "[{\"name\":\"shift\",\"description\":\"Shift identifier\",\"required\":true}]";
        testPromptPO.setName(latestName);
        testPromptPO.setContent(latestContent);
        testPromptPO.setDescription(latestDescription);
        testPromptPO.setParameters(latestParameters);
        when(promptDAO.findByServiceIdAndId(TestFixtures.TEST_MCP_SERVICE_ID, TestFixtures.TEST_MCP_PROMPT_ID))
            .thenReturn(Optional.of(testPromptPO));

        McpPrompt activation = new McpPrompt();
        activation.setServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        activation.setId(TestFixtures.TEST_MCP_PROMPT_ID);
        // Assembler sets omitted parameters to null; [] would clear the saved definition.
        activation.setParameters(null);
        promptService.updatePrompt(activation, false);

        verify(promptDAO).save(testPromptPO);
        assertThat(testPromptPO.getEnabled()).isFalse();
        assertThat(testPromptPO.getName()).isEqualTo(latestName);
        assertThat(testPromptPO.getContent()).isEqualTo(latestContent);
        assertThat(testPromptPO.getDescription()).isEqualTo(latestDescription);
        assertThat(JsonUtils.parseJson(testPromptPO.getParameters())).isEqualTo(JsonUtils.parseJson(latestParameters));
    }

    @Test
    @DisplayName("Update Prompt - throws when not found")
    void updatePrompt_notFound_throws() {
        when(promptDAO.findByServiceIdAndId(TestFixtures.TEST_MCP_SERVICE_ID, TestFixtures.TEST_MCP_PROMPT_ID))
            .thenReturn(Optional.empty());

        DatiException ex = assertThrows(DatiException.class, () ->
            promptService.updatePrompt(testPrompt, null)
        );
        assertThat(ex.getCode()).isEqualTo(ErrorCode.MS_PROMPT_NOT_FOUND);
    }

    @Test
    @DisplayName("Delete Prompt - success")
    void deletePrompt_success() {
        when(promptDAO.findByServiceIdAndId(TestFixtures.TEST_MCP_SERVICE_ID, TestFixtures.TEST_MCP_PROMPT_ID))
            .thenReturn(Optional.of(testPromptPO));

        promptService.deletePrompt(TestFixtures.TEST_MCP_SERVICE_ID, TestFixtures.TEST_MCP_PROMPT_ID);

        verify(promptDAO).delete(testPromptPO);
    }

    @Test
    @DisplayName("Query Prompt list - success")
    void listPrompts_returnsList() {
        when(promptDAO.findAllByServiceIdOrderByCreatedAtDesc(TestFixtures.TEST_MCP_SERVICE_ID))
            .thenReturn(List.of(testPromptPO));

        List<McpPrompt> result = promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID);

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().getName()).isEqualTo("analyze_table");
    }

    @Test
    @DisplayName("Query Prompt list - throws MS_SERVICE_NOT_FOUND when service does not exist")
    void listPrompts_serviceNotFound_shouldThrow() {
        org.mockito.Mockito.doThrow(new DatiException(ErrorCode.MS_SERVICE_NOT_FOUND))
            .when(permissionService).requireMcpService(TestFixtures.TEST_MCP_SERVICE_ID, com.dati.permission.domain.model.Permission.VIEW);

        DatiException e = assertThrows(DatiException.class,
            () -> promptService.listPrompts(TestFixtures.TEST_MCP_SERVICE_ID));
        assertThat(e.getCode()).isEqualTo(ErrorCode.MS_SERVICE_NOT_FOUND);
    }

    @Test
    @DisplayName("replacePrompts - deletes existing and inserts restored content")
    void replacePrompts_replacesAll() {
        McpPrompt restoredPrompt = TestFixtures.createTestMcpPrompt();
        restoredPrompt.setName("restored_prompt");

        promptService.replacePrompts(TestFixtures.TEST_MCP_SERVICE_ID, List.of(restoredPrompt));

        verify(promptDAO).deleteAllByServiceId(TestFixtures.TEST_MCP_SERVICE_ID);
        verify(promptDAO).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().getFirst().getName()).isEqualTo("restored_prompt");
    }

    @Test
    @DisplayName("Prompt writes record the operator and keep the original creator")
    void promptWritesRecordOperator() {
        User user = new User();
        user.setId("operator-1");
        user.setName("operator-1");
        RequestContext.setUser(user);
        try {
            CompiledTemplate compiled = mock(CompiledTemplate.class);
            when(compiled.getVariables()).thenReturn(Set.of("table"));
            when(templateParser.parse(testPrompt.getContent())).thenReturn(compiled);
            when(promptDAO.existsByServiceIdAndName(TestFixtures.TEST_MCP_SERVICE_ID, "analyze_table")).thenReturn(false);
            when(promptDAO.save(any(McpPromptPO.class))).thenAnswer(invocation -> invocation.getArgument(0));

            promptService.createPrompt(TestFixtures.TEST_MCP_SERVICE_ID, testPrompt);

            ArgumentCaptor<McpPromptPO> created = ArgumentCaptor.forClass(McpPromptPO.class);
            verify(promptDAO).save(created.capture());
            assertThat(created.getValue().getCreatedBy()).isEqualTo("operator-1");
            assertThat(created.getValue().getUpdatedBy()).isEqualTo("operator-1");

            testPromptPO.setCreatedBy("creator");
            when(promptDAO.findByServiceIdAndId(TestFixtures.TEST_MCP_SERVICE_ID, TestFixtures.TEST_MCP_PROMPT_ID))
                .thenReturn(Optional.of(testPromptPO));
            promptService.updatePrompt(testPrompt, false);
            assertThat(testPromptPO.getCreatedBy()).isEqualTo("creator");
            assertThat(testPromptPO.getUpdatedBy()).isEqualTo("operator-1");

            promptService.replacePrompts(TestFixtures.TEST_MCP_SERVICE_ID, List.of(testPrompt));
            verify(promptDAO).saveAll(captor.capture());
            assertThat(captor.getValue().getFirst().getCreatedBy()).isEqualTo("operator-1");
            assertThat(captor.getValue().getFirst().getUpdatedBy()).isEqualTo("operator-1");
        } finally {
            RequestContext.getContext().clear();
        }
    }

    @AfterEach
    void tearDown() {
        RequestContext.getContext().clear();
    }

}
