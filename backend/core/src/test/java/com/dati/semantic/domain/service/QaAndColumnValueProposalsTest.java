package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.ColumnValueService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.mcp.domain.model.McpQaTriageStatus;
import com.dati.mcp.domain.service.McpQaLogTriageService;
import com.dati.mcp.repository.dao.McpQaLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpQaLogPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ColumnValueAssistantProposals and QaLogAssistantProposals tests")
class QaAndColumnValueProposalsTest {

    @Mock private ColumnInfoDAO columnInfoDAO;
    @Mock private TableInfoDAO tableInfoDAO;
    @Mock private ColumnValueDAO columnValueDAO;
    @Mock private ColumnValueService columnValueService;
    @Mock private McpQaLogDAO qaLogDAO;
    @Mock private McpServiceDAO serviceDAO;
    @Mock private McpQaLogTriageService triageService;
    @Mock private PermissionService permissionService;

    private AssistantProposalRegistry registry;

    @BeforeEach
    void setUp() {
        var colHandler = new ColumnValueAssistantProposals(
                columnInfoDAO, tableInfoDAO, columnValueDAO, columnValueService, permissionService);
        var qaHandler = new QaLogAssistantProposals(qaLogDAO, serviceDAO, triageService, permissionService);
        registry = new AssistantProposalRegistry(List.of(colHandler, qaHandler));
    }

    @Test
    @DisplayName("column_value_upsert drafts under DATA_SOURCE EDIT, detects concurrent change, and writes via ColumnValueService")
    void columnValueUpsertDraftsAndAppliesViaDomainService() {
        TableInfoPO table = new TableInfoPO();
        table.setId("tbl-1");
        table.setDataSourceId("ds-1");
        table.setName("t_order");
        ColumnInfoPO col = new ColumnInfoPO();
        col.setId("col-1");
        col.setTableId("tbl-1");
        col.setName("status");

        when(columnInfoDAO.findById("col-1")).thenReturn(Optional.of(col));
        when(columnInfoDAO.lockById("col-1")).thenReturn(Optional.of(col));
        when(tableInfoDAO.findById("tbl-1")).thenReturn(Optional.of(table));
        when(columnValueDAO.findByColumnId("col-1")).thenReturn(List.of());

        Proposal draft = registry.propose("column_value_upsert", "col-1",
                JsonUtils.parseJson("""
                    {"value":"3","synonyms":["已返工待复检","返工中"]}
                    """), "add missing enum meaning");

        assertThat(draft.kind()).isEqualTo("column_value_upsert");
        assertThat(draft.targetName()).isEqualTo("t_order.status");

        String appliedId = registry.apply(draft, null);
        assertThat(appliedId).isEqualTo("col-1");
        verify(permissionService, org.mockito.Mockito.atLeastOnce()).requireDataSource("ds-1", Permission.EDIT);
        ArgumentCaptor<List<ColumnValueService.ValueItem>> captor = ArgumentCaptor.forClass(List.class);
        verify(columnValueService).saveValues(eq("ds-1"), eq("tbl-1"), eq("col-1"), captor.capture(), isNull());
        assertThat(captor.getValue()).singleElement().satisfies(item -> {
            assertThat(item.getValue()).isEqualTo("3");
            assertThat(item.getSynonyms()).containsExactly("已返工待复检", "返工中");
        });
    }

    @Test
    @DisplayName("column_value_upsert rejects ambiguous duplicate raw values at both propose and apply")
    void columnValueUpsertRejectsAmbiguousDuplicateRawValues() {
        TableInfoPO table = new TableInfoPO();
        table.setId("tbl-1");
        table.setDataSourceId("ds-1");
        table.setName("t_order");
        ColumnInfoPO col = new ColumnInfoPO();
        col.setId("col-1");
        col.setTableId("tbl-1");
        col.setName("status");

        ColumnValuePO dup1 = new ColumnValuePO();
        dup1.setId("cv-1");
        dup1.setColumnId("col-1");
        dup1.setValue("3");
        dup1.setSynonyms(List.of("旧含义1"));
        ColumnValuePO dup2 = new ColumnValuePO();
        dup2.setId("cv-2");
        dup2.setColumnId("col-1");
        dup2.setValue("3");
        dup2.setSynonyms(List.of("旧含义2"));

        when(columnInfoDAO.findById("col-1")).thenReturn(Optional.of(col));
        when(columnInfoDAO.lockById("col-1")).thenReturn(Optional.of(col));
        when(tableInfoDAO.findById("tbl-1")).thenReturn(Optional.of(table));
        when(columnValueDAO.findByColumnId("col-1")).thenReturn(List.of(dup1, dup2));

        assertThatThrownBy(() -> registry.propose("column_value_upsert", "col-1",
                JsonUtils.parseJson("""
                    {"value":"3","synonyms":["返工中"]}
                    """), "ambiguous value"))
                .isInstanceOfSatisfying(DatiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
                    assertThat(e.getMessage()).contains("ambiguous");
                });

        // Also guard confirmation time when duplicates appear after a draft was created
        when(columnValueDAO.findByColumnId("col-1")).thenReturn(List.of());
        Proposal draft = registry.propose("column_value_upsert", "col-1",
                JsonUtils.parseJson("""
                    {"value":"3","synonyms":["返工中"]}
                    """), "clean draft");
        when(columnValueDAO.findByColumnId("col-1")).thenReturn(List.of(dup1, dup2));

        assertThatThrownBy(() -> registry.apply(draft, null))
                .isInstanceOfSatisfying(DatiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT);
                    assertThat(e.getMessage()).contains("ambiguous");
                });
        org.mockito.Mockito.verifyNoInteractions(columnValueService);
    }

    @Test
    @DisplayName("qa_log_triage requires changes for RESOLVED and reason for IGNORED, and delegates apply to McpQaLogTriageService")
    void qaLogTriageProposalValidationAndDelegation() {
        McpServicePO svc = new McpServicePO();
        svc.setId("svc-1");
        svc.setName("MES QA");
        McpQaLogPO log = new McpQaLogPO();
        log.setId("log-12345678");
        log.setServiceId("svc-1");
        log.setTriageStatus(McpQaTriageStatus.OPEN);
        log.setUpdatedAt(Instant.parse("2026-12-10T01:00:00Z"));

        when(qaLogDAO.findById("log-12345678")).thenReturn(Optional.of(log));
        when(qaLogDAO.lockById("log-12345678")).thenReturn(Optional.of(log));
        when(serviceDAO.findById("svc-1")).thenReturn(Optional.of(svc));

        assertThatThrownBy(() -> registry.propose("qa_log_triage", "log-12345678",
                JsonUtils.parseJson("""
                    {"target_status":"RESOLVED","changes":[]}
                    """), "no change"))
                .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));

        assertThatThrownBy(() -> registry.propose("qa_log_triage", "log-12345678",
                JsonUtils.parseJson("""
                    {"target_status":"IGNORED","reason":"  "}
                    """), "empty reason"))
                .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));

        assertThatThrownBy(() -> registry.propose("qa_log_triage", "log-12345678",
                JsonUtils.parseJson("""
                    {"target_status":"RESOLVED","changes":[{"object_type":"METRIC","object_id":"m-1","after_ref":"2"}],
                     "verified_snapshot_id":"snap-14","check_entry":"  "}
                    """), "blank check_entry"))
                .isInstanceOfSatisfying(DatiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.SM_ASSISTANT_INVALID_DRAFT));

        Proposal draft = registry.propose("qa_log_triage", "log-12345678",
                JsonUtils.parseJson("""
                    {"target_status":"RESOLVED","changes":[{"object_type":"METRIC","object_id":"m-1","after_ref":"2"}],
                     "verified_snapshot_id":"snap-14","check_entry":"query_metric"}
                    """), "verified on v14");

        when(triageService.triageOneInCurrentTx(eq("svc-1"), any(McpQaLogTriageService.TriageItem.class)))
                .thenReturn(log);
        assertThat(registry.apply(draft, null)).isEqualTo("log-12345678");
        ArgumentCaptor<McpQaLogTriageService.TriageItem> itemCaptor = ArgumentCaptor.forClass(McpQaLogTriageService.TriageItem.class);
        verify(triageService).triageOneInCurrentTx(eq("svc-1"), itemCaptor.capture());
        assertThat(itemCaptor.getValue().expectedStatus()).isEqualTo(McpQaTriageStatus.OPEN);
        assertThat(itemCaptor.getValue().expectedUpdatedAt()).isEqualTo(Instant.parse("2026-12-10T01:00:00Z"));
        assertThat(itemCaptor.getValue().checkEntry()).isEqualTo("query_metric");
        assertThat(itemCaptor.getValue().changes()).singleElement().satisfies(ref -> {
            assertThat(ref.objectId()).isEqualTo("m-1");
            assertThat(ref.afterRef()).isEqualTo("2");
        });
    }
}
