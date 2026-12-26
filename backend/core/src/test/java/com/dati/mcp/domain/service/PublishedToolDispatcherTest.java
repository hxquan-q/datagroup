package com.dati.mcp.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.McpServiceSnapshot.DataScopeDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.PrebuiltToolDraft;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.domain.model.McpToolType;
import com.dati.mcp.domain.model.ToolConfig;
import com.dati.mcp.server.resolver.SnapshotToolResolver;
import com.dati.mcp.server.resolver.SnapshotToolResolver.ResolvedTool;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.OntologyGraph;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("PublishedToolDispatcher caller scope tests")
class PublishedToolDispatcherTest {

    private final PermissionService permissions = mock(PermissionService.class);
    private final ToolExecutor executor = mock(ToolExecutor.class);
    private PublishedToolDispatcher dispatcher;

    private SnapshotContent content;
    private ResolvedTool tool;

    @BeforeEach
    void setUp() {
        when(executor.getToolType()).thenReturn(McpToolType.SEARCH_METADATA);
        dispatcher = new PublishedToolDispatcher(
            new SnapshotToolResolver(), new ToolParameterBinder(), List.of(executor), permissions);
        content = new SnapshotContent();
        var info = new com.dati.mcp.domain.model.McpServiceSnapshot.ServiceInfo();
        info.setId("svc-1");
        info.setName("Sales");
        info.setCode("sales");
        content.setServiceInfo(info);
        content.setDataScopes(List.of(
            new DataScopeDraft("svc-1", McpDataScopeType.DATA_SOURCE, "ds-whole"),
            new DataScopeDraft("svc-1", McpDataScopeType.SUBJECT, "subject-allowed"),
            new DataScopeDraft("svc-1", McpDataScopeType.SUBJECT, "subject-denied")));
        content.setPrebuiltTools(List.of(new PrebuiltToolDraft("svc-1", McpToolType.SEARCH_METADATA, true,
            new ToolConfig.SearchMetadataConfig())));
        content.setMetrics(List.of(metric("m-allowed", "subject-allowed"), metric("m-denied", "subject-denied")));
        content.setRelations(List.of(relation("subject-allowed"), relation("subject-denied")));
        content.setOntology(new OntologyGraph(
            List.of(node("subject-allowed", "c1"), node("subject-denied", "c2")), List.of(), List.of()));
        tool = new ResolvedTool(McpToolType.SEARCH_METADATA, new ToolConfig.SearchMetadataConfig(),
            McpToolType.SEARCH_METADATA.getToolName());
    }

    @AfterEach
    void clearContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("a service-key call receives every scope, metric and ontology node without per-user checks")
    void serviceKeyCallUsesTheFullServiceScope() {
        RequestContext.markServiceKeyCall();

        dispatcher.execute("svc-1", content, tool, Map.of("keywords", List.of("orders")), null);

        var context = capturedContext();
        assertThat(context.scopeItems()).extracting(McpServiceDataScope::getReferenceId)
            .containsExactly("ds-whole", "subject-allowed", "subject-denied");
        assertThat(context.metrics()).extracting(MetricDraft::metricId)
            .containsExactly("m-allowed", "m-denied");
        assertThat(context.relations()).extracting(TableRelationDraft::subjectId)
            .containsExactly("subject-allowed", "subject-denied");
        assertThat(context.ontology().concepts()).extracting(OntologyGraph.Node::subjectId)
            .containsExactly("subject-allowed", "subject-denied");
        verifyNoInteractions(permissions);
    }

    @Test
    @DisplayName("an administrator receives every scope, metric and ontology node without per-user checks")
    void administratorUsesTheFullServiceScope() {
        User admin = user("admin-1", UserRole.ADMIN);
        RequestContext.setUser(admin);
        when(permissions.isAdmin(admin)).thenReturn(true);

        dispatcher.execute("svc-1", content, tool, Map.of("keywords", List.of("orders")), null);

        var context = capturedContext();
        assertThat(context.scopeItems()).extracting(McpServiceDataScope::getReferenceId)
            .containsExactly("ds-whole", "subject-allowed", "subject-denied");
        assertThat(context.metrics()).extracting(MetricDraft::metricId)
            .containsExactly("m-allowed", "m-denied");
        assertThat(context.relations()).extracting(TableRelationDraft::subjectId)
            .containsExactly("subject-allowed", "subject-denied");
        assertThat(context.ontology().concepts()).extracting(OntologyGraph.Node::subjectId)
            .containsExactly("subject-allowed", "subject-denied");
        verify(permissions, never()).canSubject(any(), any());
    }

    @Test
    @DisplayName("a regular user keeps only queryable subjects and loses every data-source scope")
    void regularUserKeepsOnlyQueryableSubjectScopes() {
        User reader = user("reader-1", UserRole.USER);
        RequestContext.setUser(reader);
        when(permissions.canSubject("subject-allowed", Permission.VIEW)).thenReturn(true);
        when(permissions.canSubject("subject-denied", Permission.VIEW)).thenReturn(false);

        dispatcher.execute("svc-1", content, tool, Map.of("keywords", List.of("orders")), null);

        var context = capturedContext();
        assertThat(context.scopeItems()).extracting(McpServiceDataScope::getReferenceId)
            .containsExactly("subject-allowed");
        assertThat(context.metrics()).extracting(MetricDraft::metricId).containsExactly("m-allowed");
        assertThat(context.relations()).extracting(TableRelationDraft::subjectId).containsExactly("subject-allowed");
        assertThat(context.ontology().concepts()).extracting(OntologyGraph.Node::subjectId)
            .containsExactly("subject-allowed");
        verify(permissions).canSubject("subject-allowed", Permission.VIEW);
        verify(permissions).canSubject("subject-denied", Permission.VIEW);
    }

    @Test
    @DisplayName("a regular user with no queryable subject receives no scope even when a data-source scope exists")
    void regularUserWithoutQueryableSubjectReceivesNoScope() {
        User reader = user("reader-1", UserRole.USER);
        RequestContext.setUser(reader);
        when(permissions.canSubject(any(), any())).thenReturn(false);

        dispatcher.execute("svc-1", content, tool, Map.of("keywords", List.of("orders")), null);

        var context = capturedContext();
        assertThat(context.scopeItems()).isEmpty();
        assertThat(context.metrics()).isEmpty();
        assertThat(context.relations()).isEmpty();
        assertThat(context.ontology().concepts()).isEmpty();
    }

    @Test
    @DisplayName("a call that is neither a service-key call nor carries a user is rejected")
    void callWithoutServiceKeyOrUserIsRejected() {
        assertThatThrownBy(() ->
            dispatcher.execute("svc-1", content, tool, Map.of("keywords", List.of("orders")), null))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verify(executor, never()).execute(any());
        verifyNoInteractions(permissions);
    }

    private ToolExecutionContext capturedContext() {
        var captor = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(executor).execute(captor.capture());
        return captor.getValue();
    }

    private static User user(String id, UserRole role) {
        User user = new User();
        user.setId(id);
        user.setName(id);
        user.setRole(role);
        return user;
    }

    private static MetricDraft metric(String id, String subjectId) {
        return new MetricDraft(id, subjectId, "ds-whole", "code_" + id, "Metric " + id, null, List.of(), null,
            null, null, "UTC", List.of(), List.of(), "SUM(x)", null, null, "SELECT 1", List.of(), 10, 10, 1);
    }

    private static TableRelationDraft relation(String subjectId) {
        return new TableRelationDraft(subjectId, "fact-table", "ds-whole", "dw", "fact", "id",
            "dim-table", "ds-whole", "dw", "dim", "id", "MANY_TO_ONE", null, 1);
    }

    private static OntologyGraph.Node node(String subjectId, String id) {
        return new OntologyGraph.Node(subjectId, id, id, "Concept " + id, null, List.of(), null, null, null);
    }
}
