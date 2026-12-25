package com.dati.permission.domain.service;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.repository.dao.AdminAuditLogDAO;
import com.dati.permission.repository.po.AdminAuditLogPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("AdminAuditService tests")
class AdminAuditServiceTest {

    @Mock
    private AdminAuditLogDAO auditLogDAO;

    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private AdminAuditService service;

    @AfterEach
    void clearContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("Fits target and operator fields to column widths without splitting code points")
    void fitsAuditTextToColumnWidths() {
        User operator = new User();
        operator.setId("u".repeat(80));
        operator.setName("n".repeat(63) + "😀tail");
        RequestContext.setUser(operator);
        ArgumentCaptor<AdminAuditLogPO> captor = ArgumentCaptor.forClass(AdminAuditLogPO.class);

        service.record(AuditTargetType.DATA_SOURCE, "i".repeat(80), "k".repeat(255) + "😀tail",
            AuditAction.CREATE, null, null);

        verify(auditLogDAO).save(captor.capture());
        AdminAuditLogPO po = captor.getValue();
        assertThat(po.getTargetId()).isEqualTo("i".repeat(64));
        assertThat(po.getTargetKey()).isEqualTo("k".repeat(255));
        assertThat(po.getOperatorId()).isEqualTo("u".repeat(64));
        assertThat(po.getOperatorName()).isEqualTo("n".repeat(63));
    }

    @Test
    @DisplayName("Drops NUL characters and unpaired surrogates when fitting audit text")
    void removesStoredCharacterViolations() {
        User operator = new User();
        operator.setId("op\0id");
        operator.setName("name");
        RequestContext.setUser(operator);
        ArgumentCaptor<AdminAuditLogPO> captor = ArgumentCaptor.forClass(AdminAuditLogPO.class);

        service.record(AuditTargetType.DATA_SOURCE, "id\0", "key" + (char) 0xD83D + "value",
            AuditAction.CREATE, null, null);

        verify(auditLogDAO).save(captor.capture());
        AdminAuditLogPO po = captor.getValue();
        assertThat(po.getTargetId()).isEqualTo("id");
        assertThat(po.getTargetKey()).isEqualTo("keyvalue");
        assertThat(po.getOperatorId()).isEqualTo("opid");
    }
}
