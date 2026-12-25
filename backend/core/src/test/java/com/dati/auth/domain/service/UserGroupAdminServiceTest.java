package com.dati.auth.domain.service;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.repository.dao.UserGroupDAO;
import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserGroupMemberPO;
import com.dati.auth.repository.po.UserGroupPO;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.UserBriefVO;
import com.dati.auth.server.pojo.UserGroupVO;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.PrincipalType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.ResourceAclDAO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserGroupAdminService unit tests")
class UserGroupAdminServiceTest {

    @Mock private PermissionService permissionService;
    @Mock private AdminAuditService adminAuditService;
    @Mock private UserGroupDAO userGroupDAO;
    @Mock private UserGroupMemberDAO memberDAO;
    @Mock private UserRepository userRepository;
    @Mock private ResourceAclDAO aclDAO;

    private UserGroupAdminService service;

    @BeforeEach
    void setUp() {
        service = new UserGroupAdminService(permissionService, adminAuditService, userGroupDAO,
                memberDAO, userRepository, aclDAO);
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
    @DisplayName("List puts the built-in all-users group first and fills member counts")
    void listGroupsPutsBuiltInGroupFirstWithCounts() {
        when(userGroupDAO.findAllByOrderByNameAsc()).thenReturn(List.of(group("g-1", "质量部"), group("g-2", "生产部")));
        when(memberDAO.countByGroupIdIn(List.of("g-1", "g-2")))
                .thenReturn(List.<Object[]>of(new Object[]{"g-1", 3L}, new Object[]{"g-2", 1L}));
        when(userRepository.count()).thenReturn(10L);

        List<UserGroupVO> groups = service.listGroups(null);

        assertThat(groups).hasSize(3);
        assertThat(groups.get(0).getId()).isEqualTo(UserGroupService.ALL_USERS);
        assertThat(groups.get(0).isBuiltIn()).isTrue();
        assertThat(groups.get(0).getMemberCount()).isEqualTo(10);
        assertThat(groups.get(1).getId()).isEqualTo("g-1");
        assertThat(groups.get(1).getName()).isEqualTo("质量部");
        assertThat(groups.get(1).getMemberCount()).isEqualTo(3);
        assertThat(groups.get(1).isBuiltIn()).isFalse();
        assertThat(groups.get(2).getMemberCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("List filters stored groups by keyword and still keeps the built-in group first")
    void listGroupsFiltersByKeyword() {
        when(userGroupDAO.findByNameContainingIgnoreCaseOrderByNameAsc("质")).thenReturn(List.of(group("g-1", "质量部")));
        when(memberDAO.countByGroupIdIn(List.of("g-1"))).thenReturn(List.<Object[]>of());
        when(userRepository.count()).thenReturn(2L);

        List<UserGroupVO> groups = service.listGroups(" 质 ");

        assertThat(groups).extracting(UserGroupVO::getId).containsExactly(UserGroupService.ALL_USERS, "g-1");
    }

    @Test
    @DisplayName("Create trims the name and records an audit entry")
    void createGroupSavesAndAudits() {
        when(userGroupDAO.existsByNameIgnoreCase("质量部")).thenReturn(false);
        when(userGroupDAO.save(any(UserGroupPO.class))).thenAnswer(invocation -> {
            UserGroupPO po = invocation.getArgument(0);
            po.setId("g-new");
            return po;
        });

        String id = service.createGroup(" 质量部 ", "负责质量");

        assertThat(id).isEqualTo("g-new");
        ArgumentCaptor<UserGroupPO> saved = ArgumentCaptor.forClass(UserGroupPO.class);
        verify(userGroupDAO).save(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("质量部");
        assertThat(saved.getValue().getDescription()).isEqualTo("负责质量");
        assertThat(saved.getValue().getCreatedBy()).isEqualTo("admin-1");
        assertThat(saved.getValue().getUpdatedBy()).isEqualTo("admin-1");
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER_GROUP), eq("g-new"), eq("质量部"),
                eq(AuditAction.CREATE), isNull(), newValue.capture());
        assertThat(newValue.getValue()).asInstanceOf(MAP).containsEntry("name", "质量部")
                .containsEntry("description", "负责质量");
    }

    @Test
    @DisplayName("Create rejects duplicate and blank names")
    void createGroupValidatesName() {
        when(userGroupDAO.existsByNameIgnoreCase("质量部")).thenReturn(true);

        DatiException duplicate = assertThrows(DatiException.class,
                () -> service.createGroup("质量部", null));
        assertThat(duplicate.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        DatiException blank = assertThrows(DatiException.class,
                () -> service.createGroup("   ", null));
        assertThat(blank.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        DatiException tooLong = assertThrows(DatiException.class,
                () -> service.createGroup("a".repeat(65), null));
        assertThat(tooLong.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        verify(userGroupDAO, never()).save(any());
        verify(adminAuditService, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Update renames the group and audits old and new names")
    void updateGroupRenamesAndAudits() {
        UserGroupPO existing = group("g-1", "质量部");
        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(existing));
        when(userGroupDAO.existsByNameIgnoreCaseAndIdNot("质量二部", "g-1")).thenReturn(false);

        service.updateGroup("g-1", " 质量二部 ", "新说明");

        verify(userGroupDAO).save(existing);
        assertThat(existing.getName()).isEqualTo("质量二部");
        assertThat(existing.getDescription()).isEqualTo("新说明");
        assertThat(existing.getUpdatedBy()).isEqualTo("admin-1");
        ArgumentCaptor<Object> oldValue = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER_GROUP), eq("g-1"), eq("质量二部"),
                eq(AuditAction.UPDATE), oldValue.capture(), newValue.capture());
        assertThat(oldValue.getValue()).asInstanceOf(MAP).containsEntry("name", "质量部");
        assertThat(newValue.getValue()).asInstanceOf(MAP).containsEntry("name", "质量二部");
    }

    @Test
    @DisplayName("Update rejects the built-in group and duplicate names")
    void updateGroupValidatesTargetAndName() {
        DatiException builtIn = assertThrows(DatiException.class,
                () -> service.updateGroup(UserGroupService.ALL_USERS, "改名", null));
        assertThat(builtIn.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        UserGroupPO existing = group("g-1", "质量部");
        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(existing));
        when(userGroupDAO.existsByNameIgnoreCaseAndIdNot("生产部", "g-1")).thenReturn(true);
        DatiException duplicate = assertThrows(DatiException.class,
                () -> service.updateGroup("g-1", "生产部", null));
        assertThat(duplicate.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        verify(userGroupDAO, never()).save(any());
        verify(adminAuditService, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Create rejects the built-in group name regardless of case")
    void createGroupRejectsBuiltInName() {
        for (String name : List.of("ALL_USERS", "all_users", "All_Users")) {
            DatiException ex = assertThrows(DatiException.class, () -> service.createGroup(name, null));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        }

        verify(userGroupDAO, never()).save(any());
        verify(adminAuditService, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Update rejects the built-in group name regardless of case")
    void updateGroupRejectsBuiltInName() {
        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(group("g-1", "质量部")));

        for (String name : List.of("ALL_USERS", "all_users")) {
            DatiException ex = assertThrows(DatiException.class,
                    () -> service.updateGroup("g-1", name, null));
            assertThat(ex.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        }

        verify(userGroupDAO, never()).save(any());
        verify(adminAuditService, never()).record(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Update allows a case-only rename because the group's own row is excluded from duplicates")
    void updateGroupAllowsCaseOnlyRename() {
        UserGroupPO existing = group("g-1", "Quality");
        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(existing));
        when(userGroupDAO.existsByNameIgnoreCaseAndIdNot("QUALITY", "g-1")).thenReturn(false);

        service.updateGroup("g-1", "QUALITY", null);

        verify(userGroupDAO).save(existing);
        assertThat(existing.getName()).isEqualTo("QUALITY");
        ArgumentCaptor<Object> oldValue = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER_GROUP), eq("g-1"), eq("QUALITY"),
                eq(AuditAction.UPDATE), oldValue.capture(), newValue.capture());
        assertThat(oldValue.getValue()).asInstanceOf(MAP).containsEntry("name", "Quality");
        assertThat(newValue.getValue()).asInstanceOf(MAP).containsEntry("name", "QUALITY");
    }

    @Test
    @DisplayName("Delete removes members and grants of the group in the same operation")
    void deleteGroupRemovesMembershipsGrantsAndGroup() {
        UserGroupPO existing = group("g-1", "质量部");
        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(existing));

        service.deleteGroup("g-1");

        verify(memberDAO).deleteByGroupId("g-1");
        verify(aclDAO).deleteByPrincipalTypeAndPrincipalId(PrincipalType.GROUP, "g-1");
        verify(userGroupDAO).delete(existing);
        ArgumentCaptor<Object> oldValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER_GROUP), eq("g-1"), eq("质量部"),
                eq(AuditAction.DELETE), oldValue.capture(), isNull());
        assertThat(oldValue.getValue()).asInstanceOf(MAP).containsEntry("name", "质量部");
    }

    @Test
    @DisplayName("Delete rejects the built-in group and unknown groups")
    void deleteGroupRejectsBuiltInAndUnknownGroup() {
        DatiException builtIn = assertThrows(DatiException.class,
                () -> service.deleteGroup(UserGroupService.ALL_USERS));
        assertThat(builtIn.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        when(userGroupDAO.findById("missing")).thenReturn(java.util.Optional.empty());
        DatiException missing = assertThrows(DatiException.class, () -> service.deleteGroup("missing"));
        assertThat(missing.getCode()).isEqualTo(ErrorCode.NOT_FOUND);

        verify(memberDAO, never()).deleteByGroupId(any());
        verify(aclDAO, never()).deleteByPrincipalTypeAndPrincipalId(any(), any());
    }

    @Test
    @DisplayName("List members returns stored members sorted by login name")
    void listMembersReturnsGroupMembers() {
        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(group("g-1", "质量部")));
        when(memberDAO.findByGroupId("g-1")).thenReturn(List.of(member("g-1", "u-2"), member("g-1", "u-1")));
        when(userRepository.findAllById(any()))
                .thenReturn(List.of(user("u-2", "bob", "Bob"), user("u-1", "alice", "Alice")));

        List<UserBriefVO> members = service.listMembers("g-1");

        assertThat(members).extracting(UserBriefVO::getName).containsExactly("alice", "bob");
        assertThat(members.getFirst().getDisplayName()).isEqualTo("Alice");
    }

    @Test
    @DisplayName("List members of the built-in group returns every account")
    void listMembersOfBuiltInGroupReturnsAllUsers() {
        when(userRepository.findAll(Sort.by(Sort.Direction.ASC, "name")))
                .thenReturn(List.of(user("u-1", "alice", "Alice"), user("u-2", "bob", "Bob")));

        List<UserBriefVO> members = service.listMembers(UserGroupService.ALL_USERS);

        assertThat(members).extracting(UserBriefVO::getId).containsExactly("u-1", "u-2");
    }

    @Test
    @DisplayName("Add members skips existing members and audits each new member")
    void addMembersSkipsExistingAndAuditsAdded() {
        UserGroupPO existing = group("g-1", "质量部");
        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(existing));
        when(userRepository.findAllById(any()))
                .thenReturn(List.of(user("u-1", "alice", "Alice"), user("u-2", "bob", "Bob")));
        when(memberDAO.findByGroupId("g-1")).thenReturn(List.of(member("g-1", "u-1")));

        service.addMembers("g-1", List.of("u-1", "u-2", "u-2"));

        ArgumentCaptor<UserGroupMemberPO> saved = ArgumentCaptor.forClass(UserGroupMemberPO.class);
        verify(memberDAO).save(saved.capture());
        assertThat(saved.getValue().getGroupId()).isEqualTo("g-1");
        assertThat(saved.getValue().getUserId()).isEqualTo("u-2");
        assertThat(saved.getValue().getCreatedBy()).isEqualTo("admin-1");
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER_GROUP_MEMBER), eq("g-1"), eq("质量部"),
                eq(AuditAction.CREATE), isNull(), newValue.capture());
        assertThat(newValue.getValue()).asInstanceOf(MAP)
                .containsEntry("user_id", "u-2")
                .containsEntry("user_name", "bob");
    }

    @Test
    @DisplayName("Add members rejects unknown users and the built-in group")
    void addMembersRejectsUnknownUserAndBuiltInGroup() {
        DatiException builtIn = assertThrows(DatiException.class,
                () -> service.addMembers(UserGroupService.ALL_USERS, List.of("u-1")));
        assertThat(builtIn.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(group("g-1", "质量部")));
        when(userRepository.findAllById(any())).thenReturn(List.of());
        DatiException unknown = assertThrows(DatiException.class,
                () -> service.addMembers("g-1", List.of("u-x")));
        assertThat(unknown.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        verify(memberDAO, never()).save(any());
    }

    @Test
    @DisplayName("Remove member deletes the row and audits the removed user")
    void removeMemberDeletesAndAudits() {
        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(group("g-1", "质量部")));
        UserGroupMemberPO existing = member("g-1", "u-2");
        when(memberDAO.findByGroupIdAndUserId("g-1", "u-2")).thenReturn(java.util.Optional.of(existing));
        when(userRepository.findById("u-2")).thenReturn(java.util.Optional.of(user("u-2", "bob", "Bob")));

        service.removeMember("g-1", "u-2");

        verify(memberDAO).delete(existing);
        ArgumentCaptor<Object> oldValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER_GROUP_MEMBER), eq("g-1"), eq("质量部"),
                eq(AuditAction.DELETE), oldValue.capture(), isNull());
        assertThat(oldValue.getValue()).asInstanceOf(MAP)
                .containsEntry("user_id", "u-2")
                .containsEntry("user_name", "bob");
    }

    @Test
    @DisplayName("Remove member rejects non-members and the built-in group")
    void removeMemberRejectsNonMemberAndBuiltInGroup() {
        DatiException builtIn = assertThrows(DatiException.class,
                () -> service.removeMember(UserGroupService.ALL_USERS, "u-1"));
        assertThat(builtIn.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);

        when(userGroupDAO.findById("g-1")).thenReturn(java.util.Optional.of(group("g-1", "质量部")));
        when(memberDAO.findByGroupIdAndUserId("g-1", "u-x")).thenReturn(java.util.Optional.empty());
        DatiException missing = assertThrows(DatiException.class,
                () -> service.removeMember("g-1", "u-x"));
        assertThat(missing.getCode()).isEqualTo(ErrorCode.NOT_FOUND);

        verify(memberDAO, never()).delete(any());
    }

    @Test
    @DisplayName("Every group administration operation requires an administrator")
    void regularUserIsRejectedFromGroupAdministration() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();

        List<Runnable> operations = List.of(
                () -> service.listGroups(null),
                () -> service.createGroup("质量部", null),
                () -> service.updateGroup("g-1", "质量二部", null),
                () -> service.deleteGroup("g-1"),
                () -> service.listMembers("g-1"),
                () -> service.addMembers("g-1", List.of("u-1")),
                () -> service.removeMember("g-1", "u-1"));

        for (Runnable operation : operations) {
            DatiException ex = assertThrows(DatiException.class, operation::run);
            assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
        }
        verify(userGroupDAO, never()).save(any());
    }

    private static UserGroupPO group(String id, String name) {
        UserGroupPO po = new UserGroupPO();
        po.setId(id);
        po.setName(name);
        return po;
    }

    private static UserGroupMemberPO member(String groupId, String userId) {
        UserGroupMemberPO po = new UserGroupMemberPO();
        po.setGroupId(groupId);
        po.setUserId(userId);
        return po;
    }

    private static UserPO user(String id, String name, String displayName) {
        UserPO po = new UserPO();
        po.setId(id);
        po.setName(name);
        po.setDisplayName(displayName);
        return po;
    }
}
