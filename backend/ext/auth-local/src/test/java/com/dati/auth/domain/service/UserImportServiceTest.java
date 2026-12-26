package com.dati.auth.domain.service;

import com.dati.auth.domain.model.UserImportErrorType;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.server.pojo.CreateUserRequest;
import com.dati.auth.server.pojo.UserGroupVO;
import com.dati.auth.server.pojo.UserImportPreview;
import com.dati.auth.server.pojo.UserImportResult;
import com.dati.auth.server.pojo.UserImportRow;
import com.dati.auth.server.pojo.UserImportRowError;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.service.PermissionService;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserImportService unit tests")
class UserImportServiceTest {

    @Mock private PermissionService permissionService;
    @Mock private UserAccountService userAccountService;
    @Mock private UserGroupAdminService userGroupAdminService;
    @Mock private UserRepository userRepository;
    @Mock private BCryptPasswordEncoder passwordEncoder;
    @Mock private PlatformTransactionManager transactionManager;

    private UserImportService service;

    @BeforeEach
    void setUp() {
        service = new UserImportService(permissionService, userAccountService, userGroupAdminService,
            userRepository, passwordEncoder, transactionManager);
        LocaleContextHolder.setLocale(Locale.ENGLISH);
    }

    @AfterEach
    void tearDown() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    @DisplayName("preview returns valid rows without passwords and states that imported accounts must change password")
    void previewReturnsValidRowsWithoutPasswords() throws Exception {
        when(userGroupAdminService.listGroups(null)).thenReturn(List.of(
            builtInGroup(), group("g-quality", "质量部"), group("g-duty", "值班组")));
        byte[] file = filledTemplate(
            new Object[]{"  张三 ", " ZhangSan ", "Secret001", "生产部", "一厂", "admin", "质量部、值班组"},
            new Object[]{"李四", "lisi", "Secret002", "", "", "", ""});

        UserImportPreview preview = service.preview(file);

        assertThat(preview.total()).isEqualTo(2);
        assertThat(preview.valid()).isEqualTo(2);
        assertThat(preview.invalid()).isZero();
        assertThat(preview.initialStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(preview.passwordChangeRequired()).isTrue();
        assertThat(preview.notice()).contains("first login");

        UserImportRow first = preview.rows().get(0);
        assertThat(first.rowNumber()).isEqualTo(2);
        assertThat(first.name()).isEqualTo("zhangsan");
        assertThat(first.displayName()).isEqualTo("张三");
        assertThat(first.role()).isEqualTo(UserRole.ADMIN);
        assertThat(first.org()).isEqualTo("一厂");
        assertThat(first.dept()).isEqualTo("生产部");
        assertThat(first.groups()).containsExactly("质量部", "值班组");
        assertThat(first.errors()).isEmpty();

        UserImportRow second = preview.rows().get(1);
        assertThat(second.rowNumber()).isEqualTo(3);
        assertThat(second.name()).isEqualTo("lisi");
        assertThat(second.role()).isEqualTo(UserRole.USER);
        assertThat(second.org()).isNull();
        assertThat(second.dept()).isNull();
        assertThat(second.groups()).isEmpty();

        verify(permissionService).requireAdmin();
        verifyNoInteractions(userAccountService);
        String json = JsonUtils.toJson(preview);
        assertThat(json).doesNotContain("Secret001").doesNotContain("Secret002");
        assertThat(json).doesNotContain("\"password\"");
    }

    @Test
    @DisplayName("every row error reports row number, column, type and message without echoing passwords")
    void reportsEveryRowError() throws Exception {
        when(userRepository.findNamesByNameIn(anyCollection())).thenAnswer(invocation -> {
            Collection<String> names = invocation.getArgument(0);
            return names.contains("existing") ? List.of("existing") : List.of();
        });
        byte[] file = filledTemplate(
            new Object[]{"", "", "", "生产部", "", "", ""},
            new Object[]{"Existing", "existing", "ValidPass1", "", "", "USER", ""},
            new Object[]{"Dup1", "DupUser", "ValidPass1", "", "", "USER", ""},
            new Object[]{"Dup2", " dupuser ", "ValidPass2", "", "", "USER", ""},
            new Object[]{"x".repeat(65), "y".repeat(65), "ValidPass3", "d".repeat(1025), "o".repeat(1025), "", ""},
            new Object[]{"短密码", "shortpw", "BadPw1", "", "", "manager", "MissingGroup"},
            new Object[]{"Numeric", 1234, 12345678, "", "", "USER", ""},
            new Object[]{"Control", "control", "ValidPass4", "a\nb", "", "", ""},
            new Object[]{"LongPw", "longpw", "a".repeat(73), "", "", "", ""});

        UserImportPreview preview = service.preview(file);

        assertThat(preview.total()).isEqualTo(9);
        assertThat(preview.valid()).isZero();
        assertThat(preview.invalid()).isEqualTo(9);
        List<String> errors = preview.rows().stream()
            .flatMap(row -> row.errors().stream())
            .map(error -> error.rowNumber() + ":" + error.column() + ":" + error.type())
            .toList();
        assertThat(errors).containsExactly(
            "2:姓名:REQUIRED",
            "2:登录名:REQUIRED",
            "2:初始密码:REQUIRED",
            "3:登录名:NAME_EXISTS",
            "4:登录名:NAME_DUPLICATED",
            "5:登录名:NAME_DUPLICATED",
            "6:姓名:TOO_LONG",
            "6:登录名:TOO_LONG",
            "6:部门:TOO_LONG",
            "6:组织:TOO_LONG",
            "7:初始密码:PASSWORD_INVALID",
            "7:角色:ROLE_UNKNOWN",
            "7:用户组:GROUP_NOT_FOUND",
            "8:登录名:NOT_TEXT",
            "8:初始密码:NOT_TEXT",
            "9:部门:INVALID_VALUE",
            "10:初始密码:PASSWORD_INVALID"
        );
        for (UserImportRow row : preview.rows()) {
            for (UserImportRowError error : row.errors()) {
                assertThat(error.message()).isNotBlank();
                assertThat(error.rowNumber()).isEqualTo(row.rowNumber());
            }
        }
        UserImportRow shortPassword = preview.rows().get(5);
        assertThat(shortPassword.role()).isNull();
        assertThat(shortPassword.groups()).containsExactly("MissingGroup");
        List<String> shortPasswordMessages = shortPassword.errors().stream()
            .map(UserImportRowError::message)
            .toList();
        assertThat(shortPasswordMessages)
            .anySatisfy(message -> assertThat(message).contains("MissingGroup"))
            .allSatisfy(message -> assertThat(message).doesNotContain("BadPw1"));
        String json = JsonUtils.toJson(preview);
        assertThat(json).doesNotContain("ValidPass1", "ValidPass2", "ValidPass3", "ValidPass4",
            "BadPw1", "12345678", "a".repeat(73));
        verifyNoInteractions(userAccountService, transactionManager);
    }

    @Test
    @DisplayName("messages follow the request locale")
    void messagesFollowLocale() throws Exception {
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        byte[] valid = filledTemplate(new Object[]{"张三", "zhangsan", "Secret001", "", "", "", ""});
        byte[] invalid = filledTemplate(new Object[]{"", "zhangsan", "Secret001", "", "", "", ""});

        UserImportPreview preview = service.preview(valid);
        UserImportPreview badPreview = service.preview(invalid);

        assertThat(preview.notice()).contains("导入的账号首次登录须改密");
        assertThat(badPreview.rows().get(0).errors().get(0).message()).contains("姓名").contains("不能为空");

        when(passwordEncoder.encode("Secret001")).thenReturn("hash-1");
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(userAccountService.createUser(any(CreateUserRequest.class), anyString())).thenReturn("u-1");
        UserImportResult result = service.importUsers(valid);
        assertThat(result.message()).contains("导入的账号首次登录须改密");
    }

    @Test
    @DisplayName("duplicate login names are compared after normalization and every involved row is marked")
    void duplicateLoginNamesAreNormalized() throws Exception {
        byte[] file = filledTemplate(
            new Object[]{"A", " Alice ", "Secret001", "", "", "", ""},
            new Object[]{"B", "alice", "Secret002", "", "", "", ""},
            new Object[]{"C", "ALICE", "Secret003", "", "", "", ""});

        UserImportPreview preview = service.preview(file);

        assertThat(preview.invalid()).isEqualTo(3);
        for (UserImportRow row : preview.rows()) {
            assertThat(row.errors()).singleElement().satisfies(error -> {
                assertThat(error.type()).isEqualTo(UserImportErrorType.NAME_DUPLICATED);
                assertThat(error.column()).isEqualTo("登录名");
                assertThat(error.message()).contains("2").contains("3").contains("4");
            });
        }
        assertThatThrownBy(() -> service.importUsers(file))
            .isInstanceOfSatisfying(UserImportRejectedException.class,
                rejected -> assertThat(rejected.getErrors()).hasSize(3));
        verifyNoInteractions(userAccountService, passwordEncoder, transactionManager);
    }

    @Test
    @DisplayName("an import with error rows rejects the whole batch before hashing or starting a transaction")
    void invalidImportRejectsWholeBatch() throws Exception {
        when(userRepository.findNamesByNameIn(anyCollection()))
            .thenAnswer(invocation -> List.of("existing"));
        byte[] file = filledTemplate(
            new Object[]{"Valid", "valid-new", "ValidPass1", "", "", "", ""},
            new Object[]{"Already", "existing", "ValidPass2", "", "", "", ""});

        assertThatThrownBy(() -> service.importUsers(file))
            .isInstanceOfSatisfying(UserImportRejectedException.class, rejected -> {
                assertThat(rejected.getMessage()).contains("1");
                assertThat(rejected.getErrors()).singleElement().satisfies(error -> {
                    assertThat(error.rowNumber()).isEqualTo(3);
                    assertThat(error.column()).isEqualTo("登录名");
                    assertThat(error.type()).isEqualTo(UserImportErrorType.NAME_EXISTS);
                });
            });
        verifyNoInteractions(userAccountService, passwordEncoder, transactionManager);
    }

    @Test
    @DisplayName("leading-zero login name and password reach the account service unchanged")
    void leadingZerosArePreserved() throws Exception {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger hashes = new AtomicInteger();
        when(passwordEncoder.encode("00012345")).thenAnswer(invocation -> {
            events.add("encode");
            return "hash-" + hashes.incrementAndGet();
        });
        when(transactionManager.getTransaction(any())).thenAnswer(invocation -> {
            events.add("tx");
            return status;
        });
        when(userAccountService.createUser(any(CreateUserRequest.class), anyString())).thenReturn("u-1");
        byte[] file = filledTemplate(new Object[]{"张三", "001234", "00012345", "", "", "", ""});

        UserImportResult result = service.importUsers(file);

        assertThat(result.created()).isOne();
        assertThat(result.initialStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(result.passwordChangeRequired()).isTrue();
        assertThat(result.message()).contains("first login");
        ArgumentCaptor<CreateUserRequest> request = ArgumentCaptor.forClass(CreateUserRequest.class);
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(userAccountService).createUser(request.capture(), hash.capture());
        assertThat(request.getValue().getName()).isEqualTo("001234");
        assertThat(request.getValue().getPassword()).isEqualTo("00012345");
        assertThat(request.getValue().getDisplayName()).isEqualTo("张三");
        assertThat(request.getValue().getRole()).isEqualTo(UserRole.USER);
        assertThat(request.getValue().getOrg()).isNull();
        assertThat(request.getValue().getDept()).isNull();
        assertThat(request.getValue().getGroupIds()).isEmpty();
        assertThat(hash.getValue()).isEqualTo("hash-1");
        assertThat(events).containsExactly("encode", "tx");
        verify(transactionManager).commit(status);
        verify(transactionManager, never()).rollback(any());
        assertThat(JsonUtils.toJson(result)).doesNotContain("00012345");
    }

    @Test
    @DisplayName("hashes are computed in parallel before the writing transaction starts")
    void hashesAreComputedBeforeTransaction() throws Exception {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        List<String> events = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger hashes = new AtomicInteger();
        when(passwordEncoder.encode(anyString())).thenAnswer(invocation -> {
            events.add("encode");
            return "hash-" + hashes.incrementAndGet();
        });
        when(transactionManager.getTransaction(any())).thenAnswer(invocation -> {
            events.add("tx");
            return status;
        });
        when(userAccountService.createUser(any(CreateUserRequest.class), anyString()))
            .thenReturn("u-1", "u-2");
        byte[] file = filledTemplate(
            new Object[]{"张三", "zhangsan", "Secret001", "", "", "", ""},
            new Object[]{"李四", "lisi", "Secret002", "", "", "", ""});

        UserImportResult result = service.importUsers(file);

        assertThat(result.created()).isEqualTo(2);
        assertThat(events).containsExactly("encode", "encode", "tx");
        verify(passwordEncoder).encode("Secret001");
        verify(passwordEncoder).encode("Secret002");
    }

    @Test
    @DisplayName("a failure while creating an account propagates and rolls back the transaction")
    void failureDuringCreationRollsBack() throws Exception {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(passwordEncoder.encode(anyString())).thenReturn("hash");
        when(transactionManager.getTransaction(any())).thenReturn(status);
        when(userAccountService.createUser(any(CreateUserRequest.class), anyString()))
            .thenReturn("u-1")
            .thenThrow(new DatiException(ErrorCode.INVALID_PARAMETER, "simulated failure"));
        byte[] file = filledTemplate(
            new Object[]{"张三", "zhangsan", "Secret001", "", "", "", ""},
            new Object[]{"李四", "lisi", "Secret002", "", "", "", ""});

        assertThatThrownBy(() -> service.importUsers(file))
            .isInstanceOf(DatiException.class)
            .hasMessageContaining("simulated failure");

        verify(transactionManager).rollback(status);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    @DisplayName("a unique constraint conflict during writing is revalidated and reported as row errors")
    void integrityConflictIsRevalidatedAsRowErrors() throws Exception {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(passwordEncoder.encode("Secret001")).thenReturn("hash-1");
        when(transactionManager.getTransaction(any())).thenReturn(status);
        when(userAccountService.createUser(any(CreateUserRequest.class), anyString()))
            .thenThrow(new DataIntegrityViolationException("duplicate user name"));
        when(userRepository.findNamesByNameIn(anyCollection()))
            .thenReturn(List.<String>of())
            .thenReturn(List.of("zhangsan"));
        byte[] file = filledTemplate(new Object[]{"张三", "ZhangSan", "Secret001", "", "", "", ""});

        assertThatThrownBy(() -> service.importUsers(file))
            .isInstanceOfSatisfying(UserImportRejectedException.class, rejected ->
                assertThat(rejected.getErrors()).singleElement().satisfies(error -> {
                    assertThat(error.rowNumber()).isEqualTo(2);
                    assertThat(error.column()).isEqualTo("登录名");
                    assertThat(error.type()).isEqualTo(UserImportErrorType.NAME_EXISTS);
                }));
        verify(transactionManager).rollback(status);
        verify(userRepository, times(2)).findNamesByNameIn(anyCollection());
    }

    @Test
    @DisplayName("a deadlock during writing is revalidated and reported as row errors")
    void deadlockIsRevalidatedAsRowErrors() throws Exception {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(passwordEncoder.encode("Secret001")).thenReturn("hash-1");
        when(transactionManager.getTransaction(any())).thenReturn(status);
        when(userAccountService.createUser(any(CreateUserRequest.class), anyString()))
            .thenThrow(new DeadlockLoserDataAccessException("deadlock while importing", null));
        when(userRepository.findNamesByNameIn(anyCollection()))
            .thenReturn(List.<String>of())
            .thenReturn(List.of("zhangsan"));
        byte[] file = filledTemplate(new Object[]{"张三", "ZhangSan", "Secret001", "", "", "", ""});

        assertThatThrownBy(() -> service.importUsers(file))
            .isInstanceOfSatisfying(UserImportRejectedException.class, rejected ->
                assertThat(rejected.getErrors()).singleElement().satisfies(error -> {
                    assertThat(error.rowNumber()).isEqualTo(2);
                    assertThat(error.type()).isEqualTo(UserImportErrorType.NAME_EXISTS);
                }));
        verify(transactionManager).rollback(status);
    }

    @Test
    @DisplayName("a constraint conflict that revalidation cannot explain is propagated")
    void unexplainedConstraintConflictIsPropagated() throws Exception {
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(passwordEncoder.encode("Secret001")).thenReturn("hash-1");
        when(transactionManager.getTransaction(any())).thenReturn(status);
        DataIntegrityViolationException conflict = new DataIntegrityViolationException("unexpected constraint");
        when(userAccountService.createUser(any(CreateUserRequest.class), anyString())).thenThrow(conflict);
        when(userRepository.findNamesByNameIn(anyCollection())).thenReturn(List.of());
        byte[] file = filledTemplate(new Object[]{"张三", "zhangsan", "Secret001", "", "", "", ""});

        assertThatThrownBy(() -> service.importUsers(file)).isSameAs(conflict);
        verify(transactionManager).rollback(status);
    }

    @Test
    @DisplayName("group names match stored groups ignoring case and duplicates, and never create groups")
    void groupNamesMatchStoredGroups() throws Exception {
        when(userGroupAdminService.listGroups(null)).thenReturn(List.of(builtInGroup(), group("g-1", "Quality")));
        byte[] file = filledTemplate(new Object[]{"张三", "zhangsan", "Secret001", "", "", "",
            "quality、QUALITY, Quality"});

        UserImportPreview preview = service.preview(file);

        assertThat(preview.valid()).isOne();
        assertThat(preview.rows().get(0).groups()).containsExactly("quality");
        assertThat(preview.rows().get(0).errors()).isEmpty();
        verify(userGroupAdminService, never()).createGroup(any(), any());

        when(passwordEncoder.encode("Secret001")).thenReturn("hash-1");
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(userAccountService.createUser(any(CreateUserRequest.class), anyString())).thenReturn("u-1");
        service.importUsers(file);
        ArgumentCaptor<CreateUserRequest> request = ArgumentCaptor.forClass(CreateUserRequest.class);
        verify(userAccountService).createUser(request.capture(), anyString());
        assertThat(request.getValue().getGroupIds()).containsExactly("g-1");
    }

    @Test
    @DisplayName("preview of an empty template reports zero rows while import rejects it")
    void emptyTemplateIsRejectedOnImport() throws Exception {
        byte[] file = filledTemplate();

        UserImportPreview preview = service.preview(file);

        assertThat(preview.total()).isZero();
        assertThat(preview.valid()).isZero();
        assertThat(preview.invalid()).isZero();
        assertThat(preview.rows()).isEmpty();
        assertThat(preview.initialStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(preview.passwordChangeRequired()).isTrue();
        assertThatThrownBy(() -> service.importUsers(file))
            .isInstanceOfSatisfying(DatiException.class, error -> {
                assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER);
                assertThat(error.getMessage()).contains("no data rows");
            });
        verifyNoInteractions(userAccountService, passwordEncoder, transactionManager);
    }

    @Test
    @DisplayName("template, preview and import require an administrator in the service layer")
    void everyEntryRequiresAdministrator() {
        doThrow(new DatiException(ErrorCode.PERMISSION_DENIED)).when(permissionService).requireAdmin();

        assertThatThrownBy(() -> service.template())
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThatThrownBy(() -> service.preview(new byte[0]))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        assertThatThrownBy(() -> service.importUsers(new byte[0]))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.PERMISSION_DENIED));
        verifyNoInteractions(userAccountService, userGroupAdminService, userRepository, passwordEncoder,
            transactionManager);
    }

    private static UserGroupVO group(String id, String name) {
        UserGroupVO group = new UserGroupVO();
        group.setId(id);
        group.setName(name);
        return group;
    }

    private static UserGroupVO builtInGroup() {
        UserGroupVO group = new UserGroupVO();
        group.setId("ALL_USERS");
        group.setName("ALL_USERS");
        group.setBuiltIn(true);
        return group;
    }

    private static byte[] filledTemplate(Object[]... rows) throws Exception {
        byte[] template = UserImportSheet.template();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(template));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.getSheetAt(0);
            for (int r = 0; r < rows.length; r++) {
                Row row = sheet.createRow(r + 1);
                for (int c = 0; c < rows[r].length; c++) {
                    Object value = rows[r][c];
                    if (value instanceof Number number) {
                        row.createCell(c).setCellValue(number.doubleValue());
                    } else if (value instanceof String text && !text.isEmpty()) {
                        row.createCell(c).setCellValue(text);
                    }
                }
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }
}
