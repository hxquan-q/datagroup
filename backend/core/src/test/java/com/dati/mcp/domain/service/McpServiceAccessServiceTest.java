package com.dati.mcp.domain.service;

import com.dati.TestFixtures;
import com.dati.base.EncryptionUtils;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.repository.dao.McpInvocationLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.po.McpInvocationLogPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("McpServiceAccessService tests")
class McpServiceAccessServiceTest {

    @Mock
    private McpServiceDAO serviceDAO;
    @Mock
    private McpInvocationLogDAO invocationLogDAO;
    @Mock
    private PermissionService permissionService;
    @Mock
    private AdminAuditService adminAuditService;
    @InjectMocks
    private McpServiceAccessService accessService;

    private McpServicePO service;

    @BeforeEach
    void setUp() {
        service = TestFixtures.createTestMcpServicePO();
        lenient().when(serviceDAO.findById(service.getId())).thenReturn(Optional.of(service));
        lenient().when(serviceDAO.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(invocationLogDAO.findFirstByServiceIdOrderByCreatedAtDesc(service.getId()))
            .thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("access shows the plaintext key, the policy and the newest external call")
    void getAccess() {
        service.setIpAllowlist("10.0.0.0/8\n192.168.1.7");
        service.setCallTimeoutSeconds(45);
        var log = new McpInvocationLogPO();
        log.setCreatedAt(Instant.parse("2026-12-01T08:00:00Z"));
        log.setClientIp("10.1.2.3");
        when(invocationLogDAO.findFirstByServiceIdOrderByCreatedAtDesc(service.getId())).thenReturn(Optional.of(log));

        var access = accessService.getAccess(service.getId());

        assertThat(access.accessKey()).isEqualTo(TestFixtures.TEST_MCP_SERVICE_KEY);
        assertThat(access.accessKeyRotatedBy()).isEqualTo(TestFixtures.TEST_USER_ID);
        assertThat(access.ipAllowlist()).containsExactly("10.0.0.0/8", "192.168.1.7");
        assertThat(access.callTimeoutSeconds()).isEqualTo(45);
        assertThat(access.lastInvokedAt()).isEqualTo(log.getCreatedAt());
        assertThat(access.lastInvokedIp()).isEqualTo("10.1.2.3");
        verify(permissionService).requireCurrentUser(ResourceType.MCP_SERVICE, service.getId(), Permission.EDIT,
            service.getCreatedBy());
    }

    @Test
    @DisplayName("every operation stops when the caller cannot edit the service")
    void requiresEdit() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService)
            .requireCurrentUser(ResourceType.MCP_SERVICE, service.getId(), Permission.EDIT, service.getCreatedBy());
        String key = service.getAccessKey();

        assertDenied(() -> accessService.getAccess(service.getId()));
        assertDenied(() -> accessService.rotateKey(service.getId(), "editor"));
        assertDenied(() -> accessService.updatePolicy(service.getId(), List.of(), 30));
        assertThat(service.getAccessKey()).isEqualTo(key);
        verify(serviceDAO, never()).save(any());
    }

    @Test
    @DisplayName("rotation replaces the key and records the rotating user")
    void rotateKey() {
        var access = accessService.rotateKey(service.getId(), "editor-7");

        assertThat(access.accessKey()).matches("mcp_[A-Za-z0-9_-]{43}").isNotEqualTo(TestFixtures.TEST_MCP_SERVICE_KEY);
        assertThat(EncryptionUtils.decrypt(service.getAccessKey())).isEqualTo(access.accessKey());
        assertThat(McpAccessKey.matches(service, TestFixtures.TEST_MCP_SERVICE_KEY)).isFalse();
        assertThat(service.getAccessKeyRotatedBy()).isEqualTo("editor-7");
        verify(serviceDAO).save(service);
        verify(adminAuditService).record(AuditTargetType.MCP_SERVICE, service.getId(), service.getName(),
            AuditAction.ROTATE_ACCESS_KEY, null, null);
    }

    @Test
    @DisplayName("policy update stores trimmed entries and the timeout; an empty list clears the allowlist")
    void updatePolicy() {
        var access = accessService.updatePolicy(service.getId(), List.of(" 10.0.0.0/8 ", "", "2001:db8::/32"), 600);

        assertThat(service.getIpAllowlist()).isEqualTo("10.0.0.0/8\n2001:db8::/32");
        assertThat(access.ipAllowlist()).containsExactly("10.0.0.0/8", "2001:db8::/32");
        assertThat(access.callTimeoutSeconds()).isEqualTo(600);

        accessService.updatePolicy(service.getId(), List.of(" "), null);
        assertThat(service.getIpAllowlist()).isNull();
        assertThat(service.getCallTimeoutSeconds()).isNull();
    }

    @Test
    @DisplayName("policy update rejects an invalid entry or a timeout outside 1..600 without saving")
    void updatePolicyValidation() {
        assertCode(() -> accessService.updatePolicy(service.getId(), List.of("10.0.0.0/8", "intranet"), null),
            ErrorCode.MS_IP_ALLOWLIST_INVALID);
        assertCode(() -> accessService.updatePolicy(service.getId(), List.of(), 0), ErrorCode.MS_CALL_TIMEOUT_INVALID);
        assertCode(() -> accessService.updatePolicy(service.getId(), List.of(), 601), ErrorCode.MS_CALL_TIMEOUT_INVALID);
        verify(serviceDAO, never()).save(any());
    }

    @Test
    @DisplayName("an unknown service is reported as not found")
    void unknownService() {
        when(serviceDAO.findById("ghost")).thenReturn(Optional.empty());
        assertCode(() -> accessService.getAccess("ghost"), ErrorCode.MS_SERVICE_NOT_FOUND);
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertCode(action, ErrorCode.PERMISSION_DENIED);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, ErrorCode code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(DatiException.class,
            error -> assertThat(error.getCode()).isEqualTo(code));
    }
}
