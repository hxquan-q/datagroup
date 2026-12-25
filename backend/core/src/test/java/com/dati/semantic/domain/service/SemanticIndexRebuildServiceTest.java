package com.dati.semantic.domain.service;

import com.dati.semantic.search.SemanticSearchEngine;
import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.GlobalExceptionHandler;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.SemanticEntityType;
import com.dati.semantic.domain.model.MetadataIndexRefreshedEvent;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.IndexSyncStatus;
import com.dati.semantic.domain.service.SemanticRevisionRegistry.ObjectType;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.search.SemanticSearchDocument;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.semantic.server.controller.SemanticIndexController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class SemanticIndexRebuildServiceTest {

    @Mock
    private SubjectDAO subjectDAO;
    @Mock
    private TableInfoDAO tableInfoDAO;
    @Mock
    private ColumnInfoDAO columnInfoDAO;
    @Mock
    private TermDAO termDAO;
    @Mock
    private MetricDAO metricDAO;
    @Mock
    private ColumnValueDAO columnValueDAO;
    @Mock
    private SemanticSearchEngine semanticIndexService;
    @Mock
    private PermissionService permissionService;

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    void rebuildsEveryIndexDocumentFromRelationalSources() throws Exception {
        authenticateAdmin();

        SubjectPO subject = new SubjectPO();
        subject.setId("subject-1");
        subject.setDatasourceId("source-1");
        subject.setName("Assembly");
        subject.setDescription("Assembly cell");
        subject.setAliases(List.of("Line group"));
        subject.setCreatedAt(Instant.parse("2026-01-01T10:00:00Z"));
        when(subjectDAO.findAll(any(PageRequest.class))).thenReturn(page(subject));

        TableInfoPO table = new TableInfoPO();
        table.setId("table-1");
        table.setDataSourceId("source-1");
        table.setSchema("mes");
        table.setName("inspection");
        table.setDescription("Inspection facts");
        table.setAliases(List.of("checks"));
        when(tableInfoDAO.findAll(any(PageRequest.class))).thenReturn(page(table));

        ColumnInfoPO column = new ColumnInfoPO();
        column.setId("column-1");
        column.setTableId("table-1");
        column.setName("line_name");
        column.setDescription("Manufacturing line");
        column.setAliases(List.of("production line"));
        column.setExtractValueEnabled(true);
        when(columnInfoDAO.findAll(any(PageRequest.class))).thenReturn(page(column));
        when(tableInfoDAO.findAllById(List.of("table-1"))).thenReturn(List.of(table));

        TermPO term = new TermPO();
        term.setId("term-1");
        term.setSubjectId("subject-1");
        term.setName("First-pass yield");
        term.setDescription("Quality rate");
        term.setAliases(List.of("FPY", "FPY"));
        when(termDAO.findAll(any(PageRequest.class))).thenReturn(page(term));
        when(metricDAO.findAll(any(PageRequest.class))).thenReturn(Page.empty());

        ColumnValuePO curatedValue = new ColumnValuePO();
        curatedValue.setId("value-1");
        curatedValue.setDataSourceId("source-1");
        curatedValue.setTableId("table-1");
        curatedValue.setColumnId("column-1");
        curatedValue.setValue("Line A");
        curatedValue.setSynonyms(List.of("A line", "Line A"));
        ColumnInfoPO disabledColumn = new ColumnInfoPO();
        disabledColumn.setId("disabled-column");
        disabledColumn.setTableId("table-1");
        ColumnValuePO disabledValue = new ColumnValuePO();
        disabledValue.setColumnId("disabled-column");
        disabledValue.setTableId("table-1");
        ColumnValuePO orphanedValue = new ColumnValuePO();
        orphanedValue.setColumnId("deleted-column");
        orphanedValue.setTableId("table-1");
        when(columnValueDAO.findAll(any(PageRequest.class)))
            .thenReturn(new PageImpl<>(List.of(curatedValue, disabledValue, orphanedValue)));
        when(columnInfoDAO.findAllById(List.of("column-1", "disabled-column", "deleted-column")))
            .thenReturn(List.of(column, disabledColumn));

        mvc().perform(post("/v1/semantic-index/rebuild"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.subjects").value(1))
            .andExpect(jsonPath("$.tables").value(1))
            .andExpect(jsonPath("$.fields").value(1))
            .andExpect(jsonPath("$.terms").value(1))
            .andExpect(jsonPath("$.field_values").value(1));

        verify(semanticIndexService).reset();
        ArgumentCaptor<List<SemanticSearchDocument>> captured = ArgumentCaptor.captor();
        verify(semanticIndexService, times(5)).rebuildBatch(captured.capture());
        List<SemanticSearchDocument> documents = captured.getAllValues().stream().flatMap(List::stream).toList();
        assertThat(documents)
            .extracting(SemanticSearchDocument::getId)
            .containsExactlyInAnyOrder("subject:subject-1", "table:table-1", "field:column-1", "term:term-1", "value-1");
        assertThat(document(documents, "subject:subject-1"))
            .satisfies(doc -> {
                assertThat(doc.getType()).isEqualTo(SemanticEntityType.SUBJECT);
                assertThat(doc.getKeywords()).containsExactly("Assembly", "Line group");
                assertThat(doc.getDescription()).isEqualTo("Assembly cell");
                assertThat(doc.getEntity().getSubjectId()).isEqualTo("subject-1");
                assertThat(doc.getCreatedTime()).isEqualTo(LocalDateTime.parse("2026-01-01T10:00:00"));
            });
        assertThat(document(documents, "table:table-1"))
            .satisfies(doc -> {
                assertThat(doc.getType()).isEqualTo(SemanticEntityType.TABLE);
                assertThat(doc.getKeywords()).containsExactly("inspection", "checks");
                assertThat(doc.getEntity().getDatasourceId()).isEqualTo("source-1");
                assertThat(doc.getEntity().getTableName()).isEqualTo("inspection");
            });
        assertThat(document(documents, "field:column-1"))
            .satisfies(doc -> {
                assertThat(doc.getType()).isEqualTo(SemanticEntityType.FIELD);
                assertThat(doc.getKeywords()).containsExactly("line_name", "production line");
                assertThat(doc.getDescription()).isEqualTo("Manufacturing line");
                assertThat(doc.getEntity().getTableName()).isEqualTo("inspection");
                assertThat(doc.getEntity().getField()).isEqualTo("line_name");
            });
        assertThat(document(documents, "term:term-1"))
            .satisfies(doc -> {
                assertThat(doc.getType()).isEqualTo(SemanticEntityType.TERM);
                assertThat(doc.getKeywords()).containsExactly("First-pass yield", "FPY");
                assertThat(doc.getDescription()).isEqualTo("Quality rate");
                assertThat(doc.getEntity().getSubjectId()).isEqualTo("subject-1");
            });
        assertThat(document(documents, "value-1"))
            .satisfies(doc -> {
                assertThat(doc.getType()).isEqualTo(SemanticEntityType.FIELD_VALUE);
                assertThat(doc.getKeywords()).containsExactly("Line A", "A line");
                assertThat(doc.getEntity().getDatasourceId()).isEqualTo("source-1");
                assertThat(doc.getEntity().getTableId()).isEqualTo("table-1");
                assertThat(doc.getEntity().getField()).isEqualTo("line_name");
            });
    }

    @Test
    void rejectsNonAdminsBeforeReadingSources() throws Exception {
        User user = new User();
        user.setId("editor-id");
        user.setName("editor");
        RequestContext.setUser(user);
        when(permissionService.isAdmin(any(User.class))).thenReturn(false);

        mvc().perform(post("/v1/semantic-index/rebuild")).andExpect(status().isForbidden());
        verifyNoInteractions(subjectDAO, tableInfoDAO, columnInfoDAO, termDAO, columnValueDAO,
            semanticIndexService);
    }

    @Test
    void restartsFromFirstPageAfterAWriteFailure() {
        authenticateAdmin();
        SubjectPO first = new SubjectPO();
        first.setId("first");
        first.setName("First");
        SubjectPO second = new SubjectPO();
        second.setId("second");
        second.setName("Second");
        PageRequest firstPage = PageRequest.of(0, 500, Sort.by("id"));
        PageRequest secondPage = firstPage.next();
        when(subjectDAO.findAll(firstPage)).thenReturn(new PageImpl<>(List.of(first), firstPage, 501));
        when(subjectDAO.findAll(secondPage)).thenReturn(new PageImpl<>(List.of(second), secondPage, 501));
        when(tableInfoDAO.findAll(firstPage)).thenReturn(Page.empty());
        when(columnInfoDAO.findAll(firstPage)).thenReturn(Page.empty());
        when(termDAO.findAll(firstPage)).thenReturn(Page.empty());
        when(metricDAO.findAll(firstPage)).thenReturn(Page.empty());
        when(columnValueDAO.findAll(firstPage)).thenReturn(Page.empty());
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("Index is unavailable");
        doThrow(failure).doNothing().doNothing().when(semanticIndexService).rebuildBatch(any());

        SemanticIndexRebuildService rebuild = service();
        assertThatThrownBy(rebuild::rebuild).isSameAs(failure);
        assertThat(rebuild.rebuild()).isEqualTo(new SemanticIndexRebuildService.RebuildResult(2, 0, 0, 0, 0));

        ArgumentCaptor<List<SemanticSearchDocument>> captured = ArgumentCaptor.captor();
        verify(semanticIndexService, times(3)).rebuildBatch(captured.capture());
        assertThat(captured.getAllValues()).flatExtracting(batch -> batch.stream().map(SemanticSearchDocument::getId).toList())
            .containsExactly("subject:first", "subject:first", "subject:second");
    }

    @Test
    void rebuildMarksOnlyActuallyIndexedObjectsSynced() {
        SubjectPO subject = new SubjectPO();
        subject.setId("subject-1");
        subject.setDatasourceId("source-1");
        subject.setName("Assembly");
        when(subjectDAO.findAll(any(PageRequest.class))).thenReturn(page(subject));

        TableInfoPO table = new TableInfoPO();
        table.setId("table-1");
        table.setDataSourceId("source-1");
        table.setSchema("mes");
        table.setName("inspection");
        when(tableInfoDAO.findAll(any(PageRequest.class))).thenReturn(page(table));
        when(tableInfoDAO.findAllById(List.of("table-1"))).thenReturn(List.of(table));

        ColumnInfoPO enabledColumn = new ColumnInfoPO();
        enabledColumn.setId("column-1");
        enabledColumn.setTableId("table-1");
        enabledColumn.setName("line_name");
        enabledColumn.setExtractValueEnabled(true);
        ColumnInfoPO disabledColumn = new ColumnInfoPO();
        disabledColumn.setId("disabled-column");
        disabledColumn.setTableId("table-1");
        disabledColumn.setName("remark");
        when(columnInfoDAO.findAll(any(PageRequest.class)))
            .thenReturn(new PageImpl<>(List.of(enabledColumn, disabledColumn), PageRequest.of(0, 500), 2));
        when(columnInfoDAO.findAllById(List.of("column-1", "disabled-column")))
            .thenReturn(List.of(enabledColumn, disabledColumn));

        TermPO term = new TermPO();
        term.setId("term-1");
        term.setSubjectId("subject-1");
        term.setName("First-pass yield");
        when(termDAO.findAll(any(PageRequest.class))).thenReturn(page(term));
        when(metricDAO.findAll(any(PageRequest.class))).thenReturn(Page.empty());

        ColumnValuePO enabledValue = new ColumnValuePO();
        enabledValue.setId("value-1");
        enabledValue.setDataSourceId("source-1");
        enabledValue.setTableId("table-1");
        enabledValue.setColumnId("column-1");
        enabledValue.setValue("Line A");
        ColumnValuePO disabledValue = new ColumnValuePO();
        disabledValue.setId("value-2");
        disabledValue.setDataSourceId("source-1");
        disabledValue.setTableId("table-1");
        disabledValue.setColumnId("disabled-column");
        disabledValue.setValue("ignored");
        when(columnValueDAO.findAll(any(PageRequest.class)))
            .thenReturn(new PageImpl<>(List.of(enabledValue, disabledValue), PageRequest.of(0, 500), 2));

        SemanticIndexRebuildService rebuild = service();
        List<MetadataIndexRefreshedEvent> evicted = new ArrayList<>();
        SemanticRevisionRegistry registry = attachRegistry(rebuild, evicted);
        registry.record(ObjectType.TABLE, "table-1", "source-1", null, "old", "new-t", IndexSyncStatus.FAILED);
        registry.record(ObjectType.COLUMN, "column-1", "source-1", null, "old", "new-c", IndexSyncStatus.PENDING);
        registry.record(ObjectType.COLUMN, "disabled-column", "source-1", null, "old", "new-dc", IndexSyncStatus.PENDING);
        registry.record(ObjectType.TERM, "term-1", null, "subject-1", "old", "new-term", IndexSyncStatus.FAILED);
        registry.record(ObjectType.COLUMN_VALUE, "column-1", "source-1", null, "old", "new-v", IndexSyncStatus.FAILED);
        registry.record(ObjectType.COLUMN_VALUE, "disabled-column", "source-1", null, "old", "new-dv", IndexSyncStatus.FAILED);
        registry.record(ObjectType.COLUMN_VALUE, "deleted-column", "source-1", null, "old", "new-x", IndexSyncStatus.FAILED);

        rebuild.rebuildIndex();

        assertThat(registry.factsFor(ObjectType.TABLE, "table-1").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.SYNCED);
        assertThat(registry.factsFor(ObjectType.COLUMN, "column-1").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.SYNCED);
        assertThat(registry.factsFor(ObjectType.COLUMN, "disabled-column").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.SYNCED);
        assertThat(registry.factsFor(ObjectType.TERM, "term-1").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.SYNCED);
        assertThat(registry.factsFor(ObjectType.COLUMN_VALUE, "column-1").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.SYNCED);
        assertThat(registry.factsFor(ObjectType.COLUMN_VALUE, "disabled-column").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.FAILED);
        assertThat(registry.factsFor(ObjectType.COLUMN_VALUE, "deleted-column").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.FAILED);
        assertThat(evicted).containsExactly(MetadataIndexRefreshedEvent.fullRebuild());
    }

    @Test
    void failedRebuildDoesNotMarkAnyFactSynced() {
        SubjectPO subject = new SubjectPO();
        subject.setId("subject-1");
        subject.setName("Assembly");
        when(subjectDAO.findAll(any(PageRequest.class))).thenReturn(page(subject));
        doThrow(new DataAccessResourceFailureException("Index is unavailable"))
            .when(semanticIndexService).rebuildBatch(any());

        SemanticIndexRebuildService rebuild = service();
        List<MetadataIndexRefreshedEvent> evicted = new ArrayList<>();
        SemanticRevisionRegistry registry = attachRegistry(rebuild, evicted);
        registry.record(ObjectType.TABLE, "table-1", "source-1", null, "old", "new-t", IndexSyncStatus.PENDING);
        registry.record(ObjectType.COLUMN_VALUE, "column-1", "source-1", null, "old", "new-v", IndexSyncStatus.FAILED);

        assertThatThrownBy(rebuild::rebuildIndex).isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(registry.factsFor(ObjectType.TABLE, "table-1").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.PENDING);
        assertThat(registry.factsFor(ObjectType.COLUMN_VALUE, "column-1").getLast().indexSyncStatus())
            .isEqualTo(IndexSyncStatus.FAILED);
        assertThat(evicted).isEmpty();
    }

    private void authenticateAdmin() {
        User user = new User();
        user.setId("admin-id");
        user.setName("admin");
        RequestContext.setUser(user);
        when(permissionService.isAdmin(any(User.class))).thenReturn(true);
    }

    private MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(new SemanticIndexController(service()))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private SemanticIndexRebuildService service() {
        return new SemanticIndexRebuildService(subjectDAO, tableInfoDAO, columnInfoDAO, termDAO, metricDAO,
            columnValueDAO, semanticIndexService, permissionService);
    }

    private SemanticRevisionRegistry attachRegistry(SemanticIndexRebuildService rebuild,
                                                    List<MetadataIndexRefreshedEvent> evicted) {
        SemanticRevisionRegistry registry = new SemanticRevisionRegistry(event -> {
            if (event instanceof MetadataIndexRefreshedEvent refreshed) {
                evicted.add(refreshed);
            }
        });
        rebuild.setRevisionRegistry(registry);
        return registry;
    }

    private static <T> PageImpl<T> page(T value) {
        return new PageImpl<>(List.of(value), PageRequest.of(0, 500), 1);
    }

    private static SemanticSearchDocument document(List<SemanticSearchDocument> documents, String id) {
        return documents.stream().filter(doc -> id.equals(doc.getId())).findFirst().orElseThrow();
    }
}
