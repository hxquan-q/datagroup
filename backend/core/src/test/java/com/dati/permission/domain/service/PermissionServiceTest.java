package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceSnapshot.SnapshotContent;
import com.dati.mcp.domain.service.McpActiveSnapshotCache;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("PermissionService unit tests")
class PermissionServiceTest {

    @Mock
    private PermissionChecker checker;
    @Mock
    private DataSourceDAO dataSourceDAO;
    @Mock
    private SubjectDAO subjectDAO;
    @Mock
    private SubjectTableDAO subjectTableDAO;
    @Mock
    private McpServiceDAO mcpServiceDAO;
    @Mock
    private McpActiveSnapshotCache snapshotCache;
    @Mock
    private ResourceAclDAO aclDAO;

    private PermissionService service;
    private User user;

    @BeforeEach
    void setUp() {
        service = new PermissionService(checker, dataSourceDAO, subjectDAO, subjectTableDAO,
            mcpServiceDAO, snapshotCache, aclDAO);
        user = new User();
        user.setId("u-1");
        user.setName("u1");
        user.setDisplayName("User 1");
        RequestContext.setUser(user);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("onResourceDeleted - deletes all ACL grants for the resource")
    void onResourceDeleted_deletesAcls() {
        service.onResourceDeleted(ResourceType.SUBJECT, "subject-1");

        verify(aclDAO).deleteByResourceTypeAndResourceId(ResourceType.SUBJECT, "subject-1");
    }

    @Test
    @DisplayName("isAdmin - grants admin only to the ADMIN role")
    void isAdmin_usesUserRole() {
        assertThat(service.isAdmin(user)).isFalse();
        user.setRole(UserRole.ADMIN);
        assertThat(service.isAdmin(user)).isTrue();
        assertThat(service.isAdmin(null)).isFalse();
    }

    @Test
    @DisplayName("requireAdmin - rejects regular users and admits administrators")
    void requireAdmin_usesCurrentUserRole() {
        DatiException ex = assertThrows(DatiException.class, () -> service.requireAdmin());
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);

        user.setRole(UserRole.ADMIN);
        assertDoesNotThrow(() -> service.requireAdmin());
    }

    @Test
    void adminCanDoAnything() {
        User admin = new User();
        admin.setId("u-admin");
        admin.setName("admin");
        admin.setRole(UserRole.ADMIN);
        assertThat(service.can(admin, ResourceType.DATA_SOURCE, "ds-1", Permission.EDIT)).isTrue();
        assertThat(service.can(admin, ResourceType.SUBJECT, "sub-1", Permission.EDIT)).isTrue();
        assertThat(service.can(admin, ResourceType.MCP_SERVICE, "ms-1", Permission.VIEW)).isTrue();
        verifyNoInteractions(checker, mcpServiceDAO, snapshotCache);
    }

    @Test
    @DisplayName("a creator without an ACL grant is denied")
    void creatorWithoutGrantIsDenied() {
        assertThat(service.can(user, ResourceType.SUBJECT, "sub-1", Permission.VIEW)).isFalse();
        assertThat(service.can(user, ResourceType.DATA_SOURCE, "ds-1", Permission.VIEW)).isFalse();
        assertThat(service.can(user, ResourceType.MCP_SERVICE, "ms-1", Permission.VIEW)).isFalse();
        verify(checker).can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-1"), eq(Permission.VIEW));
        verify(checker, never()).can(eq("u-1"), eq(ResourceType.DATA_SOURCE), anyString(), any());
    }

    @Test
    void subjectViewUsesAclAndEditIsAdminOnly() {
        when(checker.can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-1"), eq(Permission.VIEW)))
            .thenReturn(true);

        assertThat(service.can(user, ResourceType.SUBJECT, "sub-1", Permission.VIEW)).isTrue();
        assertThat(service.can(user, ResourceType.SUBJECT, "sub-1", Permission.EDIT)).isFalse();
    }

    @Test
    @DisplayName("require - throws PERMISSION_DENIED when the check fails and admits administrators")
    void requireThrowsPermissionDeniedWhenDenied() {
        DatiException ex = assertThrows(DatiException.class, () ->
                service.require(user, ResourceType.SUBJECT, "sub-1", Permission.VIEW));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);

        user.setRole(UserRole.ADMIN);
        assertDoesNotThrow(() -> service.require(user, ResourceType.SUBJECT, "sub-1", Permission.EDIT));
    }

    @Test
    void dataSourceViewIsDeniedForRegularUsers() {
        assertThat(service.can(user, ResourceType.DATA_SOURCE, "ds-1", Permission.VIEW)).isFalse();
        verifyNoInteractions(checker);
    }

    @Test
    void serviceViewIsDerivedFromQueryableSubjectsInActiveSnapshot() {
        McpServicePO po = servicePo("ms-1", "v1");
        when(mcpServiceDAO.findById("ms-1")).thenReturn(Optional.of(po));
        when(snapshotCache.get("ms-1", "v1")).thenReturn(contentWithSubject("sub-1"));
        when(checker.can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-1"), eq(Permission.VIEW)))
            .thenReturn(true);

        assertThat(service.can(user, ResourceType.MCP_SERVICE, "ms-1", Permission.VIEW)).isTrue();
        assertThat(service.can(user, ResourceType.MCP_SERVICE, "ms-1", Permission.EDIT)).isFalse();
    }

    @Test
    void serviceViewIgnoresStatusAndRequiresActiveSnapshotContent() {
        McpServicePO disabled = servicePo("ms-1", "v1");
        disabled.setStatus(com.dati.mcp.domain.model.McpServiceStatus.DISABLED);
        when(mcpServiceDAO.findById("ms-1")).thenReturn(Optional.of(disabled));
        when(snapshotCache.get("ms-1", "v1")).thenReturn(contentWithSubject("sub-1"));
        when(checker.can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-1"), eq(Permission.VIEW)))
            .thenReturn(true);
        assertThat(service.can(user, ResourceType.MCP_SERVICE, "ms-1", Permission.VIEW)).isTrue();

        McpServicePO draftOnly = servicePo("ms-draft", null);
        when(mcpServiceDAO.findById("ms-draft")).thenReturn(Optional.of(draftOnly));
        assertThat(service.can(user, ResourceType.MCP_SERVICE, "ms-draft", Permission.VIEW)).isFalse();

        McpServicePO dataSourceOnly = servicePo("ms-ds", "v2");
        when(mcpServiceDAO.findById("ms-ds")).thenReturn(Optional.of(dataSourceOnly));
        SnapshotContent dsContent = new SnapshotContent();
        dsContent.setDataScopes(List.of(new McpServiceSnapshot.DataScopeDraft(
            "ms-ds", McpDataScopeType.DATA_SOURCE, "ds-1")));
        when(snapshotCache.get("ms-ds", "v2")).thenReturn(dsContent);
        assertThat(service.can(user, ResourceType.MCP_SERVICE, "ms-ds", Permission.VIEW)).isFalse();
    }

    @Test
    void canMcpServiceUsesSnapshotAndAdminRole() {
        McpServicePO po = servicePo("ms-1", "v1");
        when(mcpServiceDAO.findById("ms-1")).thenReturn(Optional.of(po));
        when(snapshotCache.get("ms-1", "v1")).thenReturn(contentWithSubject("sub-1"));
        when(checker.can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-1"), eq(Permission.VIEW)))
            .thenReturn(true);

        assertThat(service.canMcpService("ms-1", Permission.VIEW)).isTrue();
        assertThat(service.canMcpService("ms-1", Permission.EDIT)).isFalse();

        user.setRole(UserRole.ADMIN);
        assertThat(service.canMcpService("ms-1", Permission.EDIT)).isTrue();
    }

    @Test
    void canSubjectChecksSubjectExistenceAndAcl() {
        SubjectPO po = new SubjectPO();
        po.setId("sub-1");
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(po));
        when(checker.can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-1"), eq(Permission.VIEW)))
            .thenReturn(true);

        assertThat(service.canSubject("sub-1", Permission.VIEW)).isTrue();
        assertThat(service.canSubject("missing", Permission.VIEW)).isFalse();

        user.setRole(UserRole.ADMIN);
        assertThat(service.canSubject("sub-1", Permission.EDIT)).isTrue();
    }

    @Test
    void requireDataSource_throwsNotFoundWhenMissing() {
        when(dataSourceDAO.findById("ds-missing")).thenReturn(Optional.empty());

        DatiException ex = assertThrows(DatiException.class, () ->
                service.requireDataSource("ds-missing", Permission.VIEW));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.DS_NOT_FOUND);
    }

    @Test
    void requireDataSource_rejectsRegularUserEvenWhenCreator() {
        DataSourcePO po = new DataSourcePO();
        po.setId("ds-1");
        po.setCreatedBy("u-1");

        DatiException ex = assertThrows(DatiException.class, () ->
                service.requireDataSource(po, Permission.VIEW));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    void requireSubject_allowsViewAndDeniesEditForRegularUser() {
        SubjectPO po = new SubjectPO();
        po.setId("sub-1");
        po.setCreatedBy("u-1");
        when(checker.can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-1"), eq(Permission.VIEW)))
            .thenReturn(true);

        assertDoesNotThrow(() -> service.requireSubject(po, Permission.VIEW));
        DatiException ex = assertThrows(DatiException.class, () ->
                service.requireSubject(po, Permission.EDIT));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    void requireMcpService_usesSnapshotForRegularUser() {
        McpServicePO po = servicePo("ms-1", "v1");
        when(snapshotCache.get("ms-1", "v1")).thenReturn(contentWithSubject("sub-1"));
        when(checker.can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-1"), eq(Permission.VIEW)))
            .thenReturn(true);

        assertDoesNotThrow(() -> service.requireMcpService(po, Permission.VIEW));
        DatiException ex = assertThrows(DatiException.class, () ->
                service.requireMcpService(po, Permission.EDIT));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    void requireTable_allowsTableInAnyQueryableSubject() {
        when(subjectTableDAO.findByTableId("table-1")).thenReturn(List.of(
            link("sub-hidden"), link("sub-visible")));
        when(checker.can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-hidden"), eq(Permission.VIEW)))
            .thenReturn(false);
        when(checker.can(eq("u-1"), eq(ResourceType.SUBJECT), eq("sub-visible"), eq(Permission.VIEW)))
            .thenReturn(true);

        assertDoesNotThrow(() -> service.requireTable("table-1"));
    }

    @Test
    void requireTable_rejectsTableOutsideQueryableSubjects() {
        when(subjectTableDAO.findByTableId("table-1")).thenReturn(List.of(link("sub-hidden")));
        when(checker.can(anyString(), eq(ResourceType.SUBJECT), anyString(), eq(Permission.VIEW)))
            .thenReturn(false);

        DatiException ex = assertThrows(DatiException.class, () -> service.requireTable("table-1"));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    void requireTable_admitsAdministratorsWithoutLookup() {
        user.setRole(UserRole.ADMIN);

        assertDoesNotThrow(() -> service.requireTable("table-1"));
        verifyNoInteractions(subjectTableDAO, checker);
    }

    private static McpServicePO servicePo(String id, String activeVersionId) {
        McpServicePO po = new McpServicePO();
        po.setId(id);
        po.setActiveVersionId(activeVersionId);
        po.setCreatedBy("u-1");
        return po;
    }

    private static SnapshotContent contentWithSubject(String subjectId) {
        SnapshotContent content = new SnapshotContent();
        content.setDataScopes(List.of(new McpServiceSnapshot.DataScopeDraft(
            "ms-1", McpDataScopeType.SUBJECT, subjectId)));
        return content;
    }

    private static SubjectTablePO link(String subjectId) {
        SubjectTablePO po = new SubjectTablePO();
        po.setSubjectId(subjectId);
        po.setTableId("table-1");
        return po;
    }
}
