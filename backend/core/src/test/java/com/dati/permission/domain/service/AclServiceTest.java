package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.UserGroupService;
import com.dati.auth.domain.service.UserService;
import com.dati.auth.repository.dao.UserGroupDAO;
import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.po.UserGroupPO;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.model.ResourceAcl;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.repository.dao.ResourceAclDAO;
import com.dati.permission.repository.po.ResourceAclPO;
import com.dati.permission.server.pojo.BatchGrantResponse;
import com.dati.permission.server.pojo.UserSubjectSourceVO;
import com.dati.permission.server.pojo.UserSubjectVO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AclService unit tests")
class AclServiceTest {

    private static final Instant GRANTED_AT = Instant.parse("2026-12-20T08:00:00Z");

    @Mock private ResourceAclDAO aclDAO;
    @Mock private UserService userService;
    @Mock private SubjectDAO subjectDAO;
    @Mock private UserGroupDAO userGroupDAO;
    @Mock private UserGroupMemberDAO memberDAO;
    @Mock private UserGroupService userGroupService;
    @Mock private PermissionService permissionService;
    @Mock private AdminAuditService adminAuditService;

    private AclService service;

    @BeforeEach
    void setUp() {
        service = new AclService(aclDAO, userService, subjectDAO, userGroupDAO, memberDAO,
                userGroupService, permissionService, adminAuditService);
        User admin = new User();
        admin.setId("admin-1");
        admin.setName("admin");
        admin.setRole(UserRole.ADMIN);
        RequestContext.setUser(admin);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("Grant requires an administrator")
    void grantRequiresAdmin() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();

        DatiException ex = assertThrows(DatiException.class,
                () -> service.grant(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3"));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);

        verify(aclDAO, never()).save(any());
        verify(adminAuditService, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Only subject grants are accepted in phase one")
    void grantRejectsNonSubjectResourceTypes() {
        for (ResourceType type : List.of(ResourceType.DATA_SOURCE, ResourceType.MCP_SERVICE)) {
            DatiException ex = assertThrows(DatiException.class,
                    () -> service.grant(type, "res-1", PrincipalType.USER, "u3"));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        }
        verify(aclDAO, never()).save(any());
    }

    @Test
    @DisplayName("Grant rejects an unknown subject")
    void grantRejectsUnknownSubject() {
        when(subjectDAO.findById("sub-x")).thenReturn(Optional.empty());

        DatiException ex = assertThrows(DatiException.class,
                () -> service.grant(ResourceType.SUBJECT, "sub-x", PrincipalType.USER, "u3"));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.SM_SUBJECT_NOT_FOUND);
    }

    @Test
    @DisplayName("Grant rejects unknown users and unknown groups")
    void grantRejectsUnknownPrincipals() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subjectPo()));
        when(userService.getUserMap(List.of("u-x"))).thenReturn(Map.of());

        DatiException unknownUser = assertThrows(DatiException.class,
                () -> service.grant(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u-x"));
        assertThat(unknownUser.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        when(userGroupDAO.existsById("g-x")).thenReturn(false);
        DatiException unknownGroup = assertThrows(DatiException.class,
                () -> service.grant(ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, "g-x"));
        assertThat(unknownGroup.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
    }

    @Test
    @DisplayName("Grant inserts a new subject grant with the fixed askable permission and audits it")
    void grantInsertsNewRowAsView() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subjectPo()));
        when(userService.getUserMap(List.of("u3"))).thenReturn(Map.of("u3", principalUser()));
        when(aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3")).thenReturn(Optional.empty());
        when(aclDAO.save(any(ResourceAclPO.class))).thenAnswer(invocation -> {
            ResourceAclPO po = invocation.getArgument(0);
            po.setId("acl-1");
            return po;
        });

        String id = service.grant(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3");

        assertThat(id).isEqualTo("acl-1");
        ArgumentCaptor<ResourceAclPO> saved = ArgumentCaptor.forClass(ResourceAclPO.class);
        verify(aclDAO).save(saved.capture());
        assertThat(saved.getValue().getResourceType()).isEqualTo(ResourceType.SUBJECT);
        assertThat(saved.getValue().getResourceId()).isEqualTo("sub-1");
        assertThat(saved.getValue().getPrincipalType()).isEqualTo(PrincipalType.USER);
        assertThat(saved.getValue().getPrincipalId()).isEqualTo("u3");
        assertThat(saved.getValue().getPermission()).isEqualTo(Permission.VIEW);
        assertThat(saved.getValue().getCreatedBy()).isEqualTo("admin-1");
        assertThat(saved.getValue().getUpdatedBy()).isEqualTo("admin-1");
        assertThat(saved.getValue().getCreatedAt()).isNotNull();
        assertThat(saved.getValue().getUpdatedAt()).isNotNull();
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.SUBJECT_GRANT), eq("sub-1"), eq("质量管理"),
                eq(AuditAction.CREATE), isNull(), newValue.capture());
        assertThat(newValue.getValue()).asInstanceOf(MAP)
                .containsEntry("principal_type", "USER")
                .containsEntry("principal_id", "u3")
                .containsEntry("permission", "VIEW");
    }

    @Test
    @DisplayName("Grant accepts the built-in all-users group")
    void grantAllowsBuiltInAllUsersGroup() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subjectPo()));
        when(aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, PrincipalType.ALL_USERS)).thenReturn(Optional.empty());
        when(aclDAO.save(any(ResourceAclPO.class))).thenAnswer(invocation -> {
            ResourceAclPO po = invocation.getArgument(0);
            po.setId("acl-pub");
            return po;
        });

        String id = service.grant(ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, PrincipalType.ALL_USERS);

        assertThat(id).isEqualTo("acl-pub");
        verify(userGroupDAO, never()).existsById(any());
    }

    @Test
    @DisplayName("Grant accepts an existing user group")
    void grantAllowsExistingUserGroup() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subjectPo()));
        when(userGroupDAO.existsById("g-1")).thenReturn(true);
        when(aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, "g-1")).thenReturn(Optional.empty());
        when(aclDAO.save(any(ResourceAclPO.class))).thenAnswer(invocation -> {
            ResourceAclPO po = invocation.getArgument(0);
            po.setId("acl-g1");
            return po;
        });

        String id = service.grant(ResourceType.SUBJECT, "sub-1", PrincipalType.GROUP, "g-1");

        assertThat(id).isEqualTo("acl-g1");
    }

    @Test
    @DisplayName("Grant overwrites an existing row, refreshes grantor, grant time, modifier and update time, "
            + "and records the previous permission")
    void grantOverwritesExistingRowToView() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subjectPo()));
        when(userService.getUserMap(List.of("u3"))).thenReturn(Map.of("u3", principalUser()));
        ResourceAclPO existing = aclPo("acl-1", PrincipalType.USER, "u3", Permission.EDIT, "old-admin");
        existing.setUpdatedBy("old-admin");
        existing.setUpdatedAt(GRANTED_AT);
        when(aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3")).thenReturn(Optional.of(existing));
        when(aclDAO.save(any(ResourceAclPO.class))).thenAnswer(invocation -> invocation.getArgument(0));

        String id = service.grant(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3");

        assertThat(id).isEqualTo("acl-1");
        assertThat(existing.getPermission()).isEqualTo(Permission.VIEW);
        assertThat(existing.getCreatedBy()).isEqualTo("admin-1");
        assertThat(existing.getUpdatedBy()).isEqualTo("admin-1");
        assertThat(existing.getUpdatedAt()).isAfter(GRANTED_AT);
        verify(aclDAO).refreshCreatedAt(eq("acl-1"), any(Instant.class));
        ArgumentCaptor<Object> oldValue = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.SUBJECT_GRANT), eq("sub-1"), eq("质量管理"),
                eq(AuditAction.CREATE), oldValue.capture(), newValue.capture());
        assertThat(oldValue.getValue()).asInstanceOf(MAP).containsEntry("permission", "EDIT");
        assertThat(newValue.getValue()).asInstanceOf(MAP).containsEntry("permission", "VIEW");
    }

    @Test
    @DisplayName("Revoke deletes the grant and audits the removed principal")
    void revokeDeletesRowAndAudits() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subjectPo()));
        ResourceAclPO existing = aclPo("acl-1", PrincipalType.USER, "u3", Permission.VIEW, "admin-1");
        when(aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3")).thenReturn(Optional.of(existing));

        service.revoke(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3");

        verify(aclDAO).deleteByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3");
        ArgumentCaptor<Object> oldValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.SUBJECT_GRANT), eq("sub-1"), eq("质量管理"),
                eq(AuditAction.DELETE), oldValue.capture(), isNull());
        assertThat(oldValue.getValue()).asInstanceOf(MAP)
                .containsEntry("principal_type", "USER")
                .containsEntry("principal_id", "u3");
    }

    @Test
    @DisplayName("Revoke of a missing grant changes nothing and writes no audit entry")
    void revokeWithoutExistingRowIsNoOp() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subjectPo()));
        when(aclDAO.findByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3")).thenReturn(Optional.empty());

        service.revoke(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3");

        verify(aclDAO, never()).deleteByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(any(), any(), any(), any());
        verify(adminAuditService, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Revoke rejects non-subject resource types")
    void revokeRejectsNonSubjectResourceTypes() {
        DatiException ex = assertThrows(DatiException.class,
                () -> service.revoke(ResourceType.DATA_SOURCE, "ds-1", PrincipalType.USER, "u3"));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
    }

    @Test
    @DisplayName("List returns principal name, login or member count, grantor name and time")
    void listReturnsPrincipalDetailsAndGrantorName() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subjectPo()));
        ResourceAclPO userAcl = aclPo("acl-1", PrincipalType.USER, "u3", Permission.VIEW, "admin-1");
        ResourceAclPO groupAcl = aclPo("acl-2", PrincipalType.GROUP, "g-1", Permission.VIEW, "admin-1");
        ResourceAclPO publicAcl = aclPo("acl-3", PrincipalType.GROUP, PrincipalType.ALL_USERS,
                Permission.VIEW, "admin-1");
        when(aclDAO.findByResourceTypeAndResourceId(ResourceType.SUBJECT, "sub-1"))
                .thenReturn(List.of(userAcl, groupAcl, publicAcl));
        User admin = new User();
        admin.setId("admin-1");
        admin.setName("admin");
        admin.setDisplayName("管理员");
        when(userService.getUserMap(any())).thenReturn(Map.of("u3", principalUser(), "admin-1", admin));
        when(userGroupDAO.findAllById(any())).thenReturn(List.of(groupPo("g-1", "质量部")));
        when(memberDAO.countByGroupIdIn(any())).thenReturn(List.<Object[]>of(new Object[]{"g-1", 3L}));
        when(userService.countUsers()).thenReturn(10L);

        List<ResourceAcl> acls = service.list(ResourceType.SUBJECT, "sub-1");

        assertThat(acls).hasSize(3);
        ResourceAcl user = acls.get(0);
        assertThat(user.getPrincipalName()).isEqualTo("Bob");
        assertThat(user.getLoginName()).isEqualTo("bob");
        assertThat(user.getMemberCount()).isNull();
        assertThat(user.getCreatedByName()).isEqualTo("管理员");
        assertThat(user.getCreatedAt()).isEqualTo(GRANTED_AT);
        ResourceAcl group = acls.get(1);
        assertThat(group.getPrincipalName()).isEqualTo("质量部");
        assertThat(group.getLoginName()).isNull();
        assertThat(group.getMemberCount()).isEqualTo(3);
        ResourceAcl publicGrant = acls.get(2);
        assertThat(publicGrant.getPrincipalName()).isEqualTo(PrincipalType.ALL_USERS);
        assertThat(publicGrant.getMemberCount()).isEqualTo(10);
    }

    @Test
    @DisplayName("List rejects non-subject types and unknown subjects")
    void listRejectsNonSubjectTypeAndUnknownSubject() {
        DatiException wrongType = assertThrows(DatiException.class,
                () -> service.list(ResourceType.MCP_SERVICE, "svc-1"));
        assertThat(wrongType.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        when(subjectDAO.findById("sub-x")).thenReturn(Optional.empty());
        DatiException missing = assertThrows(DatiException.class,
                () -> service.list(ResourceType.SUBJECT, "sub-x"));
        assertThat(missing.getCode()).isEqualTo(ErrorCode.SM_SUBJECT_NOT_FOUND);
    }

    @Test
    @DisplayName("List by principal returns subject identifiers, names and grantor details")
    void listByPrincipalReturnsSubjectGrants() {
        ResourceAclPO acl1 = aclPo("acl-1", PrincipalType.GROUP, PrincipalType.ALL_USERS, Permission.VIEW, "admin-1");
        acl1.setResourceId("sub-1");
        ResourceAclPO acl2 = aclPo("acl-2", PrincipalType.GROUP, PrincipalType.ALL_USERS, Permission.VIEW, "admin-1");
        acl2.setResourceId("sub-2");
        when(aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
                ResourceType.SUBJECT, PrincipalType.GROUP, PrincipalType.ALL_USERS)).thenReturn(List.of(acl1, acl2));
        when(subjectDAO.findAllById(any())).thenReturn(List.of(subjectPo("sub-1", "质量管理"), subjectPo("sub-2", "生产执行")));
        User admin = new User();
        admin.setId("admin-1");
        admin.setName("admin");
        admin.setDisplayName("管理员");
        when(userService.getUserMap(any())).thenReturn(Map.of("admin-1", admin));

        List<ResourceAcl> grants = service.listByPrincipal(PrincipalType.GROUP, PrincipalType.ALL_USERS);

        assertThat(grants).hasSize(2);
        assertThat(grants.get(0).getResourceId()).isEqualTo("sub-1");
        assertThat(grants.get(0).getResourceName()).isEqualTo("质量管理");
        assertThat(grants.get(0).getCreatedByName()).isEqualTo("管理员");
        assertThat(grants.get(1).getResourceName()).isEqualTo("生产执行");
    }

    @Test
    @DisplayName("List by principal rejects unknown principals")
    void listByPrincipalRejectsUnknownPrincipal() {
        when(userGroupDAO.existsById("g-x")).thenReturn(false);
        DatiException group = assertThrows(DatiException.class,
                () -> service.listByPrincipal(PrincipalType.GROUP, "g-x"));
        assertThat(group.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        when(userService.getUserMap(List.of("u-x"))).thenReturn(Map.of());
        DatiException user = assertThrows(DatiException.class,
                () -> service.listByPrincipal(PrincipalType.USER, "u-x"));
        assertThat(user.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
    }

    @Test
    @DisplayName("User subjects merge personal, group and all-users sources per subject")
    void listUserSubjectsMergesSources() {
        when(userService.getUserMap(List.of("u1"))).thenReturn(Map.of("u1", principalUser("u1", "bob", "Bob")));
        when(userGroupService.groupIdsOf("u1")).thenReturn(Set.of(PrincipalType.ALL_USERS, "g-1", "g-2"));
        ResourceAclPO personal1 = aclPo("acl-1", PrincipalType.USER, "u1", Permission.VIEW, "admin-1");
        personal1.setResourceId("sub-1");
        ResourceAclPO personal2 = aclPo("acl-2", PrincipalType.USER, "u1", Permission.EDIT, "admin-1");
        personal2.setResourceId("sub-2");
        when(aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
                ResourceType.SUBJECT, PrincipalType.USER, "u1")).thenReturn(List.of(personal1, personal2));
        ResourceAclPO group1 = aclPo("acl-3", PrincipalType.GROUP, "g-1", Permission.VIEW, "admin-1");
        group1.setResourceId("sub-1");
        ResourceAclPO public2 = aclPo("acl-4", PrincipalType.GROUP, PrincipalType.ALL_USERS, Permission.VIEW, "admin-1");
        public2.setResourceId("sub-2");
        when(aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdIn(ResourceType.SUBJECT, PrincipalType.GROUP, Set.of(
                PrincipalType.ALL_USERS, "g-1", "g-2"))).thenReturn(List.of(group1, public2));
        when(userGroupDAO.findAllById(any())).thenReturn(List.of(groupPo("g-1", "质量部")));
        when(subjectDAO.findAllById(any())).thenReturn(List.of(subjectPo("sub-1", "质量管理"), subjectPo("sub-2", "生产执行")));

        List<UserSubjectVO> subjects = service.listUserSubjects("u1");

        assertThat(subjects).extracting(UserSubjectVO::getSubjectId)
                .containsExactlyInAnyOrder("sub-1", "sub-2");
        UserSubjectVO first = subjects.stream()
                .filter(subject -> "sub-1".equals(subject.getSubjectId()))
                .findFirst().orElseThrow();
        assertThat(first.getSubjectName()).isEqualTo("质量管理");
        assertThat(first.getSources()).extracting(UserSubjectSourceVO::getPrincipalType)
                .containsExactly("USER", "GROUP");
        assertThat(first.getSources()).extracting(UserSubjectSourceVO::getPrincipalName)
                .containsExactly("Bob", "质量部");
        UserSubjectVO second = subjects.stream()
                .filter(subject -> "sub-2".equals(subject.getSubjectId()))
                .findFirst().orElseThrow();
        assertThat(second.getSubjectName()).isEqualTo("生产执行");
        assertThat(second.getSources()).extracting(UserSubjectSourceVO::getPrincipalId)
                .containsExactly("u1", PrincipalType.ALL_USERS);
        assertThat(second.getSources().get(1).getPrincipalName()).isEqualTo(PrincipalType.ALL_USERS);
    }

    @Test
    @DisplayName("User subjects reject unknown users")
    void listUserSubjectsRejectsUnknownUser() {
        when(userService.getUserMap(List.of("u-x"))).thenReturn(Map.of());

        DatiException ex = assertThrows(DatiException.class, () -> service.listUserSubjects("u-x"));
        assertThat(ex.getCode()).isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("Revoke, list and user subject queries require an administrator")
    void otherOperationsRequireAdmin() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();

        assertThat(assertThrows(DatiException.class,
                () -> service.revoke(ResourceType.SUBJECT, "sub-1", PrincipalType.USER, "u3")).getCode())
                .isEqualTo(ErrorCode.PERMISSION_DENIED);
        assertThat(assertThrows(DatiException.class,
                () -> service.list(ResourceType.SUBJECT, "sub-1")).getCode())
                .isEqualTo(ErrorCode.PERMISSION_DENIED);
        assertThat(assertThrows(DatiException.class,
                () -> service.listByPrincipal(PrincipalType.GROUP, PrincipalType.ALL_USERS)).getCode())
                .isEqualTo(ErrorCode.PERMISSION_DENIED);
        assertThat(assertThrows(DatiException.class,
                () -> service.listUserSubjects("u1")).getCode())
                .isEqualTo(ErrorCode.PERMISSION_DENIED);
    }

    @Test
    @DisplayName("Batch grants require an administrator")
    void batchGrantsRequireAdmin() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();
        DatiException denied = assertThrows(DatiException.class, () -> service.batchGrants(
                ResourceType.SUBJECT, PrincipalType.USER, "u3", List.of("sub-1"), List.of()));
        assertThat(denied.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
        verifyNoInteractions(aclDAO, adminAuditService, subjectDAO);
    }

    @Test
    @DisplayName("Batch grants reject non-subject resource types")
    void batchGrantsRejectNonSubjectTypes() {
        DatiException wrongType = assertThrows(DatiException.class, () -> service.batchGrants(
                ResourceType.DATA_SOURCE, PrincipalType.USER, "u3", List.of("sub-1"), List.of()));
        assertThat(wrongType.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        verifyNoInteractions(aclDAO, adminAuditService, subjectDAO);
    }

    @Test
    @DisplayName("Batch grants reject overlap and blank subject ids before any lookup or write")
    void batchGrantsRejectOverlapAndBlankIds() {
        DatiException overlap = assertThrows(DatiException.class, () -> service.batchGrants(
                ResourceType.SUBJECT, PrincipalType.USER, "u3", List.of("sub-1", "sub-2"), List.of("sub-2")));
        assertThat(overlap.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        DatiException blankGrant = assertThrows(DatiException.class, () -> service.batchGrants(
                ResourceType.SUBJECT, PrincipalType.USER, "u3", List.of("sub-1", "  "), List.of()));
        assertThat(blankGrant.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        DatiException blankRevoke = assertThrows(DatiException.class, () -> service.batchGrants(
                ResourceType.SUBJECT, PrincipalType.USER, "u3", List.of(), List.of(" ")));
        assertThat(blankRevoke.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        DatiException nullEntry = assertThrows(DatiException.class, () -> service.batchGrants(
                ResourceType.SUBJECT, PrincipalType.USER, "u3", Arrays.asList("sub-1", null), null));
        assertThat(nullEntry.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        verifyNoInteractions(aclDAO, adminAuditService, subjectDAO);
        verify(userService, never()).getUserMap(any());
    }

    @Test
    @DisplayName("Batch grants reject unknown principals and missing subjects without partial writes or audits")
    void batchGrantsValidateEverythingBeforeWriting() {
        when(userService.getUserMap(List.of("u-x"))).thenReturn(Map.of());
        DatiException badPrincipal = assertThrows(DatiException.class, () -> service.batchGrants(
                ResourceType.SUBJECT, PrincipalType.USER, "u-x", List.of("sub-1"), List.of("sub-2")));
        assertThat(badPrincipal.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        verifyNoInteractions(aclDAO, adminAuditService);

        when(userService.getUserMap(List.of("u3"))).thenReturn(Map.of("u3", principalUser()));
        when(subjectDAO.findAllById(any())).thenReturn(List.of(
                subjectPo("sub-1", "质量管理"), subjectPo("sub-2", "生产执行")));
        DatiException missingSubject = assertThrows(DatiException.class, () -> service.batchGrants(
                ResourceType.SUBJECT, PrincipalType.USER, "u3", List.of("sub-1", "sub-missing"), List.of("sub-2")));
        assertThat(missingSubject.getCode()).isEqualTo(ErrorCode.SM_SUBJECT_NOT_FOUND);
        verifyNoInteractions(aclDAO, adminAuditService);
    }

    @Test
    @DisplayName("Batch grants skip existing grants and absent revocations, deduplicate ids and audit only changes")
    void batchGrantsAreIdempotentAndAuditOnlyChanges() {
        when(userService.getUserMap(List.of("u3"))).thenReturn(Map.of("u3", principalUser()));
        SubjectPO s1 = subjectPo("sub-1", "质量管理");
        SubjectPO s2 = subjectPo("sub-2", "生产执行");
        SubjectPO s3 = subjectPo("sub-3", "设备管理");
        SubjectPO s4 = subjectPo("sub-4", "仓储管理");
        when(subjectDAO.findAllById(any())).thenReturn(List.of(s1, s2, s3, s4));
        ResourceAclPO existingGrant = aclPo("acl-existing", PrincipalType.USER, "u3", Permission.VIEW, "other-admin");
        existingGrant.setResourceId("sub-1");
        ResourceAclPO revokeTarget = aclPo("acl-revoke", PrincipalType.USER, "u3", Permission.VIEW, "other-admin");
        revokeTarget.setResourceId("sub-3");
        when(aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
                ResourceType.SUBJECT, PrincipalType.USER, "u3")).thenReturn(List.of(existingGrant, revokeTarget));
        when(aclDAO.save(any(ResourceAclPO.class))).thenAnswer(invocation -> invocation.getArgument(0));

        BatchGrantResponse result = service.batchGrants(ResourceType.SUBJECT, PrincipalType.USER, "u3",
                List.of("sub-1", " sub-2 ", "sub-2"), List.of("sub-3", "sub-4", "sub-3"));

        assertThat(result.granted()).isEqualTo(1);
        assertThat(result.revoked()).isEqualTo(1);
        assertThat(existingGrant.getCreatedBy()).isEqualTo("other-admin");
        assertThat(existingGrant.getCreatedAt()).isEqualTo(GRANTED_AT);

        ArgumentCaptor<ResourceAclPO> saved = ArgumentCaptor.forClass(ResourceAclPO.class);
        verify(aclDAO, times(1)).save(saved.capture());
        assertThat(saved.getValue().getResourceId()).isEqualTo("sub-2");
        assertThat(saved.getValue().getPermission()).isEqualTo(Permission.VIEW);
        assertThat(saved.getValue().getPrincipalType()).isEqualTo(PrincipalType.USER);
        assertThat(saved.getValue().getPrincipalId()).isEqualTo("u3");
        assertThat(saved.getValue().getCreatedBy()).isEqualTo("admin-1");
        assertThat(saved.getValue().getUpdatedBy()).isEqualTo("admin-1");
        assertThat(saved.getValue().getCreatedAt()).isNotNull();
        verify(aclDAO, never()).refreshCreatedAt(any(), any());

        verify(aclDAO, times(1)).deleteByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, "sub-3", PrincipalType.USER, "u3");
        verify(aclDAO, never()).deleteByResourceTypeAndResourceIdAndPrincipalTypeAndPrincipalId(
                ResourceType.SUBJECT, "sub-4", PrincipalType.USER, "u3");

        verify(adminAuditService, times(1)).record(eq(AuditTargetType.SUBJECT_GRANT), eq("sub-2"), eq("生产执行"),
                eq(AuditAction.CREATE), isNull(), any());
        verify(adminAuditService, times(1)).record(eq(AuditTargetType.SUBJECT_GRANT), eq("sub-3"), eq("设备管理"),
                eq(AuditAction.DELETE), any(), isNull());
    }

    @Test
    @DisplayName("Batch grants treat null lists as empty and allow the built-in all-users group")
    void batchGrantsHandleNullListsAndAllUsersGroup() {
        BatchGrantResponse empty = service.batchGrants(ResourceType.SUBJECT, PrincipalType.GROUP,
                PrincipalType.ALL_USERS, null, null);
        assertThat(empty.granted()).isZero();
        assertThat(empty.revoked()).isZero();
        verifyNoInteractions(aclDAO, adminAuditService);

        when(subjectDAO.findAllById(any())).thenReturn(List.of(subjectPo("sub-1", "质量管理")));
        when(aclDAO.findByResourceTypeAndPrincipalTypeAndPrincipalIdOrderByCreatedAtDesc(
                ResourceType.SUBJECT, PrincipalType.GROUP, PrincipalType.ALL_USERS)).thenReturn(List.of());
        when(aclDAO.save(any(ResourceAclPO.class))).thenAnswer(invocation -> invocation.getArgument(0));

        BatchGrantResponse granted = service.batchGrants(ResourceType.SUBJECT, PrincipalType.GROUP,
                PrincipalType.ALL_USERS, List.of("sub-1"), List.of());

        assertThat(granted.granted()).isEqualTo(1);
        assertThat(granted.revoked()).isZero();
        verify(userGroupDAO, never()).existsById(any());
        ArgumentCaptor<ResourceAclPO> saved = ArgumentCaptor.forClass(ResourceAclPO.class);
        verify(aclDAO).save(saved.capture());
        assertThat(saved.getValue().getPrincipalType()).isEqualTo(PrincipalType.GROUP);
        assertThat(saved.getValue().getPrincipalId()).isEqualTo(PrincipalType.ALL_USERS);
    }

    private static SubjectPO subjectPo() {
        return subjectPo("sub-1", "质量管理");
    }

    private static SubjectPO subjectPo(String id, String name) {
        SubjectPO po = new SubjectPO();
        po.setId(id);
        po.setName(name);
        po.setCreatedBy("owner-1");
        return po;
    }

    private static UserGroupPO groupPo(String id, String name) {
        UserGroupPO po = new UserGroupPO();
        po.setId(id);
        po.setName(name);
        return po;
    }

    private static User principalUser() {
        return principalUser("u3", "bob", "Bob");
    }

    private static User principalUser(String id, String name, String displayName) {
        User user = new User();
        user.setId(id);
        user.setName(name);
        user.setDisplayName(displayName);
        return user;
    }

    private static ResourceAclPO aclPo(String id, PrincipalType principalType, String principalId,
                                       Permission permission, String createdBy) {
        ResourceAclPO po = new ResourceAclPO();
        po.setId(id);
        po.setResourceType(ResourceType.SUBJECT);
        po.setResourceId("sub-1");
        po.setPrincipalType(principalType);
        po.setPrincipalId(principalId);
        po.setPermission(permission);
        po.setCreatedBy(createdBy);
        po.setCreatedAt(GRANTED_AT);
        return po;
    }
}
