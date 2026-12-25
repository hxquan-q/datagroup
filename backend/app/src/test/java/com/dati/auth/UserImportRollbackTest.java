package com.dati.auth;

import com.dati.TestActors;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.domain.service.UserAccountService;
import com.dati.auth.domain.service.UserGroupAdminService;
import com.dati.auth.domain.service.UserImportService;
import com.dati.auth.repository.dao.UserGroupDAO;
import com.dati.auth.repository.dao.UserGroupMemberDAO;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.po.UserGroupMemberPO;
import com.dati.auth.repository.po.UserGroupPO;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.CreateUserRequest;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.permission.domain.service.PermissionService;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:user-import-rollback;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@ActiveProfiles("test")
@DisplayName("User import transaction rollback integration test")
class UserImportRollbackTest {

    @Autowired
    private UserRepository users;

    @Autowired
    private UserGroupDAO groups;

    @Autowired
    private UserGroupAdminService groupAdmin;

    @Autowired
    private UserGroupMemberDAO members;

    @Autowired
    private AdminAuditService audit;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("A failure on the second row rolls back the first user, membership and audit, and hashing ran outside the transaction")
    void secondRowFailureRollsBackTheBatch() throws Exception {
        RequestContext.setUser(TestActors.admin("admin-rollback"));
        UserGroupPO group = new UserGroupPO();
        group.setName("回滚测试组");
        group = groups.saveAndFlush(group);
        long usersBefore = users.count();
        long membersBefore = members.count();
        long auditsBefore = jdbc.queryForObject("select count(*) from admin_audit_log", Long.class);

        PermissionService permissions = mock(PermissionService.class);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        List<Boolean> transactionDuringCreate = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger calls = new AtomicInteger();
        String groupId = group.getId();
        UserAccountService accounts = mock(UserAccountService.class);
        when(accounts.createUser(any(CreateUserRequest.class), anyString())).thenAnswer(invocation -> {
            CreateUserRequest request = invocation.getArgument(0);
            transactionDuringCreate.add(TransactionSynchronizationManager.isActualTransactionActive());
            UserPO po = new UserPO();
            po.setName(request.getName());
            po.setDisplayName(request.getDisplayName());
            po.setPassword(invocation.getArgument(1));
            po.setRole(request.getRole());
            po.setStatus(UserStatus.ACTIVE);
            po.setMustChangePassword(true);
            UserPO saved = users.saveAndFlush(po);
            UserGroupMemberPO member = new UserGroupMemberPO();
            member.setGroupId(groupId);
            member.setUserId(saved.getId());
            members.saveAndFlush(member);
            audit.record(AuditTargetType.USER, saved.getId(), saved.getName(), AuditAction.CREATE, null,
                Map.of("name", saved.getName()));
            if (calls.incrementAndGet() == 2) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "simulated create failure");
            }
            return saved.getId();
        });
        UserImportService service = new UserImportService(permissions, accounts, groupAdmin, users, encoder,
            transactions);
        byte[] file = workbook(
            new String[]{"姓名", "登录名", "初始密码", "部门", "组织", "角色", "用户组"},
            new String[]{"回滚一", "rollback-1", "RollPass-001", "", "", "USER", "回滚测试组"},
            new String[]{"回滚二", "rollback-2", "RollPass-002", "", "", "USER", "回滚测试组"});

        assertThatThrownBy(() -> service.importUsers(file))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getMessage()).contains("simulated create failure"));

        assertThat(users.count()).isEqualTo(usersBefore);
        assertThat(members.count()).isEqualTo(membersBefore);
        assertThat(jdbc.queryForObject("select count(*) from admin_audit_log", Long.class)).isEqualTo(auditsBefore);
        assertThat(groups.count()).isOne();
        assertThat(transactionDuringCreate).containsExactly(true, true);
    }

    private static byte[] workbook(String[] header, String[]... rows) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("人员导入");
            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < header.length; i++) {
                headerRow.createCell(i).setCellValue(header[i]);
            }
            for (int r = 0; r < rows.length; r++) {
                Row row = sheet.createRow(r + 1);
                for (int c = 0; c < rows[r].length; c++) {
                    if (!rows[r][c].isEmpty()) {
                        row.createCell(c).setCellValue(rows[r][c]);
                    }
                }
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }
}
