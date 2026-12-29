package com.dati.auth.domain.service;

import com.dati.auth.authentication.LoginContext;
import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.LoginResult;
import com.dati.auth.domain.model.UserCredentialsRevokedEvent;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.dao.UserGroupDAO;
import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.CreateUserRequest;
import com.dati.auth.server.pojo.UpdateUserRequest;
import com.dati.auth.server.pojo.UserDepartmentCountVO;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.UserAttributeService;
import com.dati.permission.repository.dao.UserAttributeDefDAO;
import com.dati.permission.repository.po.UserAttributeDefPO;
import com.dati.auth.server.pojo.UserAccountVO;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserAccountService unit tests")
class UserAccountServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private BCryptPasswordEncoder passwordEncoder;
    @Mock private PermissionService permissionService;
    @Mock private AdminAuditService adminAuditService;
    @Mock private UserAttributeService userAttributeService;
    @Mock private UserAttributeDefDAO attributeDefDAO;
    @Mock private UserGroupDAO userGroupDAO;
    @Mock private UserGroupMemberDAO memberDAO;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private JwtTokenHelper jwtTokenHelper;
    @Mock private LoginAttemptService loginAttempts;
    @Mock private EntityManager entityManager;

    private UserAccountService service;

    @BeforeEach
    void setUp() {
        service = new UserAccountService(userRepository, passwordEncoder, permissionService, adminAuditService,
                userAttributeService, attributeDefDAO, userGroupDAO, memberDAO, eventPublisher, jwtTokenHelper,
                loginAttempts, entityManager);
        User admin = new User();
        admin.setId("admin-2");
        admin.setName("admin2");
        admin.setRole(UserRole.ADMIN);
        RequestContext.setUser(admin);
    }

    @AfterEach
    void tearDown() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("Disabling yourself is rejected")
    void changeStatusDisablingSelfIsRejected() {
        UserPO self = user("admin-2", "admin2", UserRole.ADMIN, UserStatus.ACTIVE);
        when(userRepository.findById("admin-2")).thenReturn(Optional.of(self));

        DatiException ex = assertThrows(DatiException.class,
                () -> service.changeStatus("admin-2", UserStatus.DISABLED));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.AUTH_ADMIN_ACCOUNT_PROTECTED);
        verify(userRepository, never()).save(any());
        verifyNoInteractions(adminAuditService);
    }

    @Test
    @DisplayName("Disabling the last active administrator is rejected")
    void changeStatusDisablingLastActiveAdminIsRejected() {
        UserPO onlyAdmin = user("admin-1", "admin1", UserRole.ADMIN, UserStatus.ACTIVE);
        when(userRepository.findById("admin-1")).thenReturn(Optional.of(onlyAdmin));
        when(userRepository.findByRoleAndStatusForUpdate(UserRole.ADMIN, UserStatus.ACTIVE))
                .thenReturn(List.of(onlyAdmin));

        DatiException ex = assertThrows(DatiException.class,
                () -> service.changeStatus("admin-1", UserStatus.DISABLED));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.AUTH_ADMIN_ACCOUNT_PROTECTED);
        verify(userRepository, never()).save(any());
        verifyNoInteractions(adminAuditService);
    }

    @Test
    @DisplayName("Changing your own role is rejected")
    void updateChangingOwnRoleIsRejected() {
        UserPO self = user("admin-2", "admin2", UserRole.ADMIN, UserStatus.ACTIVE);
        when(userRepository.findById("admin-2")).thenReturn(Optional.of(self));
        UpdateUserRequest request = new UpdateUserRequest();
        request.setRole(UserRole.USER);

        DatiException ex = assertThrows(DatiException.class, () -> service.updateUser("admin-2", request));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.AUTH_ADMIN_ACCOUNT_PROTECTED);
        verify(userRepository, never()).save(any());
        verifyNoInteractions(adminAuditService);
    }

    @Test
    @DisplayName("Demoting the last active administrator is rejected")
    void updateDemotingLastActiveAdminIsRejected() {
        UserPO onlyAdmin = user("admin-1", "admin1", UserRole.ADMIN, UserStatus.ACTIVE);
        when(userRepository.findById("admin-1")).thenReturn(Optional.of(onlyAdmin));
        when(userRepository.findByRoleAndStatusForUpdate(UserRole.ADMIN, UserStatus.ACTIVE))
                .thenReturn(List.of(onlyAdmin));
        UpdateUserRequest request = new UpdateUserRequest();
        request.setRole(UserRole.USER);

        DatiException ex = assertThrows(DatiException.class, () -> service.updateUser("admin-1", request));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.AUTH_ADMIN_ACCOUNT_PROTECTED);
        verify(userRepository, never()).save(any());
        verifyNoInteractions(adminAuditService);
    }

    @Test
    @DisplayName("Create hashes the password, marks first-login password change and audits without secrets")
    void createMarksPasswordChangeAndAuditsWithoutSecrets() {
        CreateUserRequest request = new CreateUserRequest();
        request.setName(" Operator ");
        request.setDisplayName("Operator");
        request.setPassword("InitPass123");
        request.setOrg("acme");
        when(userRepository.existsByName("operator")).thenReturn(false);
        when(passwordEncoder.encode("InitPass123")).thenReturn("bcrypt-hash");
        when(userRepository.save(any(UserPO.class))).thenAnswer(invocation -> {
            UserPO po = invocation.getArgument(0);
            po.setId("u-new");
            return po;
        });
        when(userAttributeService.attributeValuesByUser(List.of("u-new"), Set.of("org", "dept")))
                .thenReturn(Map.of("u-new", Map.of("org", "acme")));

        String id = service.createUser(request);

        assertThat(id).isEqualTo("u-new");
        ArgumentCaptor<UserPO> saved = ArgumentCaptor.forClass(UserPO.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo("operator");
        assertThat(saved.getValue().getPassword()).isEqualTo("bcrypt-hash");
        assertThat(saved.getValue().getRole()).isEqualTo(UserRole.USER);
        assertThat(saved.getValue().getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(saved.getValue().getMustChangePassword()).isTrue();
        assertThat(saved.getValue().getCreatedBy()).isEqualTo("admin-2");
        verify(userAttributeService).setUserAttributes("u-new", Map.of("org", "acme"));

        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER), eq("u-new"), eq("operator"),
                eq(AuditAction.CREATE), isNull(), newValue.capture());
        String audited = String.valueOf(newValue.getValue());
        assertThat(audited).contains("display_name", "operator", "role", "USER", "org", "acme");
        assertThat(audited).doesNotContain("InitPass123", "bcrypt-hash");
    }

    @Test
    @DisplayName("Reset bumps the credential version, clears the lock, requires a password change and revokes keys")
    void resetPasswordUpdatesAccountAndPublishesRevocation() {
        UserPO target = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        when(userRepository.findById("u-1")).thenReturn(Optional.of(target));
        when(passwordEncoder.encode("ResetPass123")).thenReturn("reset-hash");
        when(userRepository.resetCredentials(eq("u-1"), eq("reset-hash"), eq("admin-2"), any(Instant.class)))
                .thenReturn(1);

        String id = service.resetPassword("u-1", "ResetPass123");

        assertThat(id).isEqualTo("u-1");
        verify(userRepository).resetCredentials(eq("u-1"), eq("reset-hash"), eq("admin-2"), any(Instant.class));
        verify(userRepository, never()).save(any());

        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue()).isEqualTo(new UserCredentialsRevokedEvent("u-1"));

        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER), eq("u-1"), eq("alice"),
                eq(AuditAction.RESET_PASSWORD), isNull(), newValue.capture());
        assertThat(String.valueOf(newValue.getValue())).doesNotContain("ResetPass123", "reset-hash");
    }

    @Test
    @DisplayName("Reset rejects a password that violates the policy before changing anything")
    void resetPasswordRejectsInvalidPassword() {
        UserPO target = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        when(userRepository.findById("u-1")).thenReturn(Optional.of(target));

        DatiException ex = assertThrows(DatiException.class,
                () -> service.resetPassword("u-1", "a".repeat(73)));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
        verify(userRepository, never()).resetCredentials(any(), any(), any(), any());
        verify(userRepository, never()).save(any());
        verifyNoInteractions(eventPublisher, passwordEncoder);
        assertThat(target.getCredentialVersion()).isZero();
    }

    @Test
    @DisplayName("Changing your own password with a wrong current password returns AUTH011")
    void changeOwnPasswordRejectsWrongCurrentPassword() {
        RequestContext.setUser(userModel("u-1", "alice", UserRole.USER));
        UserPO stored = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        stored.setPassword("old-hash");
        when(userRepository.findById("u-1")).thenReturn(Optional.of(stored));
        when(passwordEncoder.matches("wrong", "old-hash")).thenReturn(false);

        DatiException ex = assertThrows(DatiException.class,
                () -> service.changeOwnPassword("wrong", "NewPass123"));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.AUTH_CURRENT_PASSWORD_INCORRECT);
        verify(loginAttempts).record(eq(LoginResult.BAD_PASSWORD), eq("alice"), eq("u-1"),
                any(LoginContext.class));
        verify(userRepository, never()).save(any());
        verify(userRepository, never()).changePassword(any(), any(), anyInt(), any());
        verifyNoInteractions(adminAuditService);
    }

    @Test
    @DisplayName("A locked account is rejected before the current password is compared")
    void changeOwnPasswordRejectsLockedAccountEvenWithCorrectPassword() {
        RequestContext.setUser(userModel("u-1", "alice", UserRole.USER));
        UserPO stored = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        stored.setPassword("old-hash");
        when(userRepository.findById("u-1")).thenReturn(Optional.of(stored));
        when(loginAttempts.isLocked(stored)).thenReturn(true);

        DatiException ex = assertThrows(DatiException.class,
                () -> service.changeOwnPassword("OldPass123", "NewPass123"));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.AUTH_CURRENT_PASSWORD_INCORRECT);
        verify(loginAttempts).record(eq(LoginResult.LOCKED), eq("alice"), eq("u-1"), any(LoginContext.class));
        verify(passwordEncoder, never()).matches(any(), any());
        verify(userRepository, never()).changePassword(any(), any(), anyInt(), any());
        verifyNoInteractions(adminAuditService);
    }

    @Test
    @DisplayName("Changing your own password returns a new token, clears the flag and keeps API keys")
    void changeOwnPasswordBumpsVersionAndReturnsNewToken() {
        RequestContext.setUser(userModel("u-1", "alice", UserRole.USER));
        UserPO stored = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        stored.setPassword("old-hash");
        stored.setCredentialVersion(2);
        stored.setMustChangePassword(true);
        when(userRepository.findById("u-1")).thenReturn(Optional.of(stored));
        when(passwordEncoder.matches("OldPass123", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("NewPass123")).thenReturn("new-hash");
        when(userRepository.changePassword(eq("u-1"), eq("new-hash"), eq(2), any(Instant.class))).thenReturn(1);
        when(jwtTokenHelper.generateToken("u-1", 3)).thenReturn("new-token");

        String token = service.changeOwnPassword("OldPass123", "NewPass123");

        assertThat(token).isEqualTo("new-token");
        verify(userRepository).changePassword(eq("u-1"), eq("new-hash"), eq(2), any(Instant.class));
        verify(userRepository, never()).save(any());
        verify(loginAttempts, never()).record(any(), any(), any(), any());
        verifyNoInteractions(eventPublisher);

        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER), eq("u-1"), eq("alice"),
                eq(AuditAction.CHANGE_PASSWORD), isNull(), newValue.capture());
        String audited = String.valueOf(newValue.getValue());
        assertThat(audited).contains("must_change_password", "false");
        assertThat(audited).doesNotContain("OldPass123", "NewPass123", "new-hash", "new-token");
    }

    @Test
    @DisplayName("A concurrent credential change rejects the self-service change instead of reusing a version")
    void changeOwnPasswordRejectsWhenStoredVersionMoved() {
        RequestContext.setUser(userModel("u-1", "alice", UserRole.USER));
        UserPO stored = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        stored.setPassword("old-hash");
        stored.setCredentialVersion(2);
        when(userRepository.findById("u-1")).thenReturn(Optional.of(stored));
        when(userRepository.findByIdForUpdate("u-1")).thenReturn(Optional.of(stored));
        when(passwordEncoder.matches("OldPass123", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("NewPass123")).thenReturn("new-hash");
        when(userRepository.changePassword(eq("u-1"), eq("new-hash"), eq(2), any(Instant.class))).thenReturn(0);

        DatiException ex = assertThrows(DatiException.class,
                () -> service.changeOwnPassword("OldPass123", "NewPass123"));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.AUTH_TOKEN_INVALID);
        verify(userRepository).findByIdForUpdate("u-1");
        verify(loginAttempts, never()).record(any(), any(), any(), any());
        verifyNoInteractions(jwtTokenHelper, adminAuditService);
    }

    @Test
    @DisplayName("A lock set while the update runs returns AUTH011 and records a LOCKED login log")
    void changeOwnPasswordReportsConcurrentlyLockedAccount() {
        RequestContext.setUser(userModel("u-1", "alice", UserRole.USER));
        Instant lockedUntil = Instant.parse("2026-12-26T10:15:00Z");
        UserPO active = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        active.setPassword("old-hash");
        active.setCredentialVersion(2);
        UserPO locked = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        locked.setPassword("old-hash");
        locked.setCredentialVersion(2);
        locked.setLockedUntil(lockedUntil);
        when(userRepository.findById("u-1")).thenReturn(Optional.of(active));
        when(userRepository.findByIdForUpdate("u-1")).thenReturn(Optional.of(locked));
        when(passwordEncoder.matches("OldPass123", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("NewPass123")).thenReturn("new-hash");
        when(userRepository.changePassword(eq("u-1"), eq("new-hash"), eq(2), any(Instant.class))).thenReturn(0);
        when(loginAttempts.isLocked(any())).thenAnswer(invocation -> invocation.getArgument(0) == locked);

        DatiException ex = assertThrows(DatiException.class,
                () -> service.changeOwnPassword("OldPass123", "NewPass123"));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.AUTH_CURRENT_PASSWORD_INCORRECT);
        verify(userRepository).findByIdForUpdate("u-1");
        verify(loginAttempts).record(eq(LoginResult.LOCKED), eq("alice"), eq("u-1"), any(LoginContext.class));
        verifyNoInteractions(adminAuditService, jwtTokenHelper);
        verify(userRepository, never()).save(any());
        assertThat(locked.getLockedUntil()).isEqualTo(lockedUntil);
        assertThat(locked.getCredentialVersion()).isEqualTo(2);
        assertThat(locked.getPassword()).isEqualTo("old-hash");
    }

    @Test
    @DisplayName("An account missing after the update returns AUTH002 without an audit or login log")
    void changeOwnPasswordRejectsAccountMissingAfterUpdate() {
        RequestContext.setUser(userModel("u-1", "alice", UserRole.USER));
        UserPO stored = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        stored.setPassword("old-hash");
        stored.setCredentialVersion(2);
        when(userRepository.findById("u-1")).thenReturn(Optional.of(stored));
        when(userRepository.findByIdForUpdate("u-1")).thenReturn(Optional.empty());
        when(passwordEncoder.matches("OldPass123", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("NewPass123")).thenReturn("new-hash");
        when(userRepository.changePassword(eq("u-1"), eq("new-hash"), eq(2), any(Instant.class))).thenReturn(0);

        DatiException ex = assertThrows(DatiException.class,
                () -> service.changeOwnPassword("OldPass123", "NewPass123"));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.AUTH_TOKEN_INVALID);
        verify(userRepository).findByIdForUpdate("u-1");
        verify(loginAttempts, never()).record(any(), any(), any(), any());
        verifyNoInteractions(adminAuditService, jwtTokenHelper);
        verify(userRepository, never()).save(any());
        assertThat(stored.getLockedUntil()).isNull();
        assertThat(stored.getCredentialVersion()).isEqualTo(2);
    }

    @Test
    @DisplayName("A self-service password change succeeds when the update changes one row")
    void changeOwnPasswordSucceedsWhenOneRowUpdated() {
        RequestContext.setUser(userModel("u-1", "alice", UserRole.USER));
        UserPO stored = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        stored.setPassword("old-hash");
        stored.setCredentialVersion(2);
        stored.setMustChangePassword(true);
        when(userRepository.findById("u-1")).thenReturn(Optional.of(stored));
        when(passwordEncoder.matches("OldPass123", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("NewPass123")).thenReturn("new-hash");
        when(userRepository.changePassword(eq("u-1"), eq("new-hash"), eq(2), any(Instant.class))).thenReturn(1);
        when(jwtTokenHelper.generateToken("u-1", 3)).thenReturn("new-token");

        String token = service.changeOwnPassword("OldPass123", "NewPass123");

        assertThat(token).isEqualTo("new-token");
        verify(userRepository).findById("u-1");
        verify(userRepository, never()).findByIdForUpdate(any());
        verify(userRepository).changePassword(eq("u-1"), eq("new-hash"), eq(2), any(Instant.class));
        verify(userRepository, never()).save(any());
        verify(loginAttempts, never()).record(any(), any(), any(), any());
        assertThat(stored.getLockedUntil()).isNull();
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(adminAuditService).record(eq(AuditTargetType.USER), eq("u-1"), eq("alice"),
                eq(AuditAction.CHANGE_PASSWORD), isNull(), newValue.capture());
        assertThat(String.valueOf(newValue.getValue())).contains("must_change_password", "false");
    }

    @Test
    @DisplayName("Changing your own password rejects an over-long new password and keeps the session intact")
    void changeOwnPasswordRejectsInvalidNewPassword() {
        RequestContext.setUser(userModel("u-1", "alice", UserRole.USER));
        UserPO stored = user("u-1", "alice", UserRole.USER, UserStatus.ACTIVE);
        stored.setPassword("old-hash");
        when(userRepository.findById("u-1")).thenReturn(Optional.of(stored));
        when(passwordEncoder.matches("OldPass123", "old-hash")).thenReturn(true);

        assertThatThrownBy(() -> service.changeOwnPassword("OldPass123", "a".repeat(73)))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_PARAMETER);

        verify(loginAttempts, never()).record(any(), any(), any(), any());
        verify(userRepository, never()).changePassword(any(), any(), anyInt(), any());
        verify(userRepository, never()).save(any());
        assertThat(stored.getCredentialVersion()).isZero();
    }

    @Test
    @DisplayName("Department tree requires an administrator")
    void departmentTreeRequiresAdmin() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();

        DatiException ex = assertThrows(DatiException.class, () -> service.departmentTree());

        assertThat(ex.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED);
        verify(userRepository, never()).findAll();
    }

    @Test
    @DisplayName("Department tree buckets each account once by exact org and dept and sorts nulls last")
    @SuppressWarnings("unchecked")
    void departmentTreeBucketsAndSortsAccounts() {
        when(attributeDefDAO.findByAttributeKey("org"))
                .thenReturn(Optional.of(attributeDef("def-org", "org")));
        when(attributeDefDAO.findByAttributeKey("dept"))
                .thenReturn(Optional.of(attributeDef("def-dept", "dept")));
        TypedQuery<Object[]> query = mock(TypedQuery.class);
        when(entityManager.createQuery(anyString(), eq(Object[].class))).thenReturn(query);
        when(query.setParameter(eq("attributeIds"), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of(
                new Object[]{"u1", "def-org", "beta"},
                new Object[]{"u1", "def-dept", "zeta"},
                new Object[]{"u2", "def-org", "Alpha"},
                new Object[]{"u2", "def-dept", "QA"},
                new Object[]{"u3", "def-org", "Alpha"},
                new Object[]{"u3", "def-dept", "QA"},
                new Object[]{"u4", "def-org", "Alpha"},
                new Object[]{"u4", "def-dept", ""},
                new Object[]{"u6", "def-org", "  "},
                new Object[]{"u6", "def-dept", "Support"},
                new Object[]{"u7", "def-org", "alpha"}));
        when(userRepository.findAll()).thenReturn(List.of(
                user("u1", "u1", UserRole.USER, UserStatus.ACTIVE),
                user("u2", "u2", UserRole.USER, UserStatus.ACTIVE),
                user("u3", "u3", UserRole.USER, UserStatus.DISABLED),
                user("u4", "u4", UserRole.USER, UserStatus.ACTIVE),
                user("u5", "u5", UserRole.USER, UserStatus.ACTIVE),
                user("u6", "u6", UserRole.USER, UserStatus.ACTIVE),
                user("u7", "u7", UserRole.ADMIN, UserStatus.ACTIVE)));

        List<UserDepartmentCountVO> tree = service.departmentTree();

        assertThat(tree).containsExactly(
                new UserDepartmentCountVO("Alpha", "QA", 2L),
                new UserDepartmentCountVO("Alpha", null, 1L),
                new UserDepartmentCountVO("alpha", null, 1L),
                new UserDepartmentCountVO("beta", "zeta", 1L),
                new UserDepartmentCountVO(null, "Support", 1L),
                new UserDepartmentCountVO(null, null, 1L));
        verify(query).setParameter(eq("attributeIds"), argThat(value ->
                value instanceof Collection<?> ids && ids.size() == 2
                        && ids.contains("def-org") && ids.contains("def-dept")));
    }

    @Test
    @DisplayName("Department tree puts every user in the unassigned bucket when org and dept defs are missing")
    void departmentTreeWithoutDefsCountsEveryoneUnassigned() {
        when(attributeDefDAO.findByAttributeKey("org")).thenReturn(Optional.empty());
        when(attributeDefDAO.findByAttributeKey("dept")).thenReturn(Optional.empty());
        when(userRepository.findAll()).thenReturn(List.of(
                user("u1", "u1", UserRole.USER, UserStatus.ACTIVE),
                user("u2", "u2", UserRole.ADMIN, UserStatus.DISABLED)));

        List<UserDepartmentCountVO> tree = service.departmentTree();

        assertThat(tree).containsExactly(new UserDepartmentCountVO(null, null, 2L));
        verify(entityManager, never()).createQuery(anyString(), eq(Object[].class));
    }

    @Test
    @DisplayName("List with unassigned_org still returns users when the org attribute definition is absent")
    @SuppressWarnings("unchecked")
    void listUsersUnassignedOrgWithoutDefReturnsAllUsers() {
        when(attributeDefDAO.findByAttributeKey("org")).thenReturn(Optional.empty());
        PageReq pageReq = new PageReq();
        pageReq.setPage(1);
        pageReq.setSize(10);
        when(userRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(user("u1", "alice", UserRole.USER, UserStatus.ACTIVE)),
                        PageRequest.of(0, 10), 1));
        when(userAttributeService.attributeValuesByUser(any(), any())).thenReturn(Map.of());

        PageResponse<UserAccountVO> page = service.listUsers(pageReq, null, null, null, null,
                null, null, true, false);

        assertThat(page.getTotal()).isEqualTo(1);
        assertThat(page.getData()).extracting(UserAccountVO::getId).containsExactly("u1");
        verify(userRepository).findAll(any(Specification.class), any(Pageable.class));
    }

    private static UserAttributeDefPO attributeDef(String id, String key) {
        UserAttributeDefPO po = new UserAttributeDefPO();
        po.setId(id);
        po.setAttributeKey(key);
        return po;
    }

    private static UserPO user(String id, String name, UserRole role, UserStatus status) {
        UserPO po = new UserPO();
        po.setId(id);
        po.setName(name);
        po.setDisplayName(name);
        po.setRole(role);
        po.setStatus(status);
        return po;
    }

    private static User userModel(String id, String name, UserRole role) {
        User user = new User();
        user.setId(id);
        user.setName(name);
        user.setDisplayName(name);
        user.setRole(role);
        return user;
    }
}
