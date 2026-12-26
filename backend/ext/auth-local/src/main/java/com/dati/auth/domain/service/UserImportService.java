package com.dati.auth.domain.service;

import com.dati.auth.domain.model.LoginName;
import com.dati.auth.domain.model.UserImportErrorType;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.server.pojo.CreateUserRequest;
import com.dati.auth.server.pojo.UserImportPreview;
import com.dati.auth.server.pojo.UserImportResult;
import com.dati.auth.server.pojo.UserImportRow;
import com.dati.auth.server.pojo.UserGroupVO;
import com.dati.auth.server.pojo.UserImportRowError;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.UserAttributeService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Administrator bulk account import. Preview validates every row without writing; import revalidates
 * the same file, encodes all passwords outside any transaction and creates accounts through
 * {@link UserAccountService}, so status, role defaults, audit entries and login-name normalization
 * match single account creation. Any row error rejects the whole batch. Passwords are never logged,
 * audited or returned.
 */
@Service
public class UserImportService {

    private static final String DISPLAY_NAME_COLUMN = UserImportSheet.Field.DISPLAY_NAME.label();
    private static final String LOGIN_NAME_COLUMN = UserImportSheet.Field.LOGIN_NAME.label();
    private static final String PASSWORD_COLUMN = UserImportSheet.Field.PASSWORD.label();
    private static final String DEPT_COLUMN = UserImportSheet.Field.DEPT.label();
    private static final String ORG_COLUMN = UserImportSheet.Field.ORG.label();
    private static final String ROLE_COLUMN = UserImportSheet.Field.ROLE.label();
    private static final String GROUPS_COLUMN = UserImportSheet.Field.GROUPS.label();
    private static final int DISPLAY_NAME_MAX = UserAccountService.DISPLAY_NAME_MAX_LENGTH;
    private static final int LOGIN_NAME_MAX = UserAccountService.DISPLAY_NAME_MAX_LENGTH;
    private static final int ATTRIBUTE_VALUE_MAX = UserAttributeService.VALUE_MAX_LENGTH;
    private static final int MAX_HASH_THREADS = 8;
    private static final Pattern GROUP_SEPARATOR = Pattern.compile("[、,，]");

    private final PermissionService permissionService;
    private final UserAccountService userAccountService;
    private final UserGroupAdminService userGroupAdminService;
    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;

    public UserImportService(PermissionService permissionService,
                             UserAccountService userAccountService,
                             UserGroupAdminService userGroupAdminService,
                             UserRepository userRepository,
                             BCryptPasswordEncoder passwordEncoder,
                             PlatformTransactionManager transactionManager) {
        this.permissionService = permissionService;
        this.userAccountService = userAccountService;
        this.userGroupAdminService = userGroupAdminService;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /** Blank xlsx template to fill in and upload; administrators only. */
    public byte[] template() {
        permissionService.requireAdmin();
        return UserImportSheet.template();
    }

    /** Validates every data row without writing anything; the uploaded file is parsed outside any transaction. */
    public UserImportPreview preview(byte[] content) {
        permissionService.requireAdmin();
        Validation validation = validate(content);
        List<UserImportRow> rows = validation.rows().stream().map(ValidatedRow::toRow).toList();
        int valid = (int) rows.stream().filter(row -> row.errors().isEmpty()).count();
        return new UserImportPreview(rows.size(), valid, rows.size() - valid, UserStatus.ACTIVE, true,
            notice(), rows);
    }

    /**
     * Revalidates the uploaded file and creates every account in one transaction. Hashes are computed
     * before the transaction starts; a database failure rolls back the whole batch. A concurrent write
     * that violates an integrity or lock constraint rolls the batch back, then validation runs once more
     * against the stored state so the conflict is reported as row errors.
     */
    public UserImportResult importUsers(byte[] content) {
        permissionService.requireAdmin();
        Validation validation = validate(content);
        if (!validation.errors().isEmpty()) {
            throw new UserImportRejectedException(validation.errors());
        }
        List<ValidatedRow> rows = validation.rows();
        if (rows.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER,
                UserImportSheet.message("导入文件中没有数据行", "The import file has no data rows"));
        }
        List<String> hashes = encodePasswords(rows);
        int created;
        try {
            created = transactionTemplate.execute(status -> {
                for (int i = 0; i < rows.size(); i++) {
                    userAccountService.createUser(rows.get(i).toRequest(), hashes.get(i));
                }
                return rows.size();
            });
        } catch (DataIntegrityViolationException | PessimisticLockingFailureException conflict) {
            Validation revalidated = validate(content);
            if (revalidated.errors().isEmpty()) {
                throw conflict;
            }
            throw new UserImportRejectedException(revalidated.errors());
        }
        return new UserImportResult(created, UserStatus.ACTIVE, true, importedMessage(created));
    }

    private Validation validate(byte[] content) {
        UserImportSheet.RawSheet sheet = UserImportSheet.read(content);
        Map<String, String> groupIdsByKey = new LinkedHashMap<>();
        for (UserGroupVO group : userGroupAdminService.listGroups(null)) {
            if (!group.isBuiltIn()) {
                groupIdsByKey.putIfAbsent(key(group.getName()), group.getId());
            }
        }
        Set<String> candidateNames = new LinkedHashSet<>();
        for (UserImportSheet.RawRow raw : sheet.rows()) {
            if (raw.loginName().numeric()) {
                continue;
            }
            String normalized = LoginName.normalize(raw.loginName().text());
            if (normalized != null && !normalized.isEmpty() && normalized.length() <= LOGIN_NAME_MAX) {
                candidateNames.add(normalized);
            }
        }
        Set<String> existingNames = candidateNames.isEmpty() ? Set.of()
            : new HashSet<>(userRepository.findNamesByNameIn(candidateNames));

        List<ValidatedRow> rows = new ArrayList<>(sheet.rows().size());
        for (UserImportSheet.RawRow raw : sheet.rows()) {
            rows.add(validateRow(raw, groupIdsByKey));
        }
        markDuplicateLogins(rows);
        markExistingLogins(rows, existingNames);
        List<UserImportRowError> errors = rows.stream().flatMap(row -> row.errors().stream()).toList();
        return new Validation(rows, errors);
    }

    private static void markDuplicateLogins(List<ValidatedRow> rows) {
        Map<String, List<ValidatedRow>> byLogin = new LinkedHashMap<>();
        for (ValidatedRow row : rows) {
            if (row.loginKey() != null) {
                byLogin.computeIfAbsent(row.loginKey(), ignored -> new ArrayList<>()).add(row);
            }
        }
        for (List<ValidatedRow> same : byLogin.values()) {
            if (same.size() < 2) {
                continue;
            }
            String englishRows = same.stream().map(row -> String.valueOf(row.rowNumber()))
                .collect(Collectors.joining(", "));
            String chineseRows = same.stream().map(row -> String.valueOf(row.rowNumber()))
                .collect(Collectors.joining("、"));
            String message = UserImportSheet.message(
                "登录名在文件中重复出现（第 " + chineseRows + " 行）",
                "Login name is duplicated in the file (rows " + englishRows + ")");
            for (ValidatedRow row : same) {
                row.errors().add(error(row.rowNumber(), LOGIN_NAME_COLUMN, UserImportErrorType.NAME_DUPLICATED,
                    message));
            }
        }
    }

    private static void markExistingLogins(List<ValidatedRow> rows, Set<String> existingNames) {
        for (ValidatedRow row : rows) {
            if (row.loginKey() != null && existingNames.contains(row.loginKey())) {
                row.errors().add(error(row.rowNumber(), LOGIN_NAME_COLUMN, UserImportErrorType.NAME_EXISTS,
                    UserImportSheet.message("登录名已存在", "Login name already exists")));
            }
        }
    }

    private static ValidatedRow validateRow(UserImportSheet.RawRow raw, Map<String, String> groupIdsByKey) {
        int rowNumber = raw.rowNumber();
        List<UserImportRowError> errors = new ArrayList<>();

        String displayName = raw.displayName().text().isEmpty() ? null : raw.displayName().text();
        if (displayName == null) {
            errors.add(error(rowNumber, DISPLAY_NAME_COLUMN, UserImportErrorType.REQUIRED,
                requiredMessage(DISPLAY_NAME_COLUMN)));
        } else if (displayName.length() > DISPLAY_NAME_MAX) {
            errors.add(error(rowNumber, DISPLAY_NAME_COLUMN, UserImportErrorType.TOO_LONG,
                tooLongMessage(DISPLAY_NAME_COLUMN, DISPLAY_NAME_MAX)));
        }

        String loginName = null;
        String loginKey = null;
        if (raw.loginName().numeric()) {
            errors.add(error(rowNumber, LOGIN_NAME_COLUMN, UserImportErrorType.NOT_TEXT, notTextLoginMessage()));
        } else {
            String text = raw.loginName().text();
            if (text.isEmpty()) {
                errors.add(error(rowNumber, LOGIN_NAME_COLUMN, UserImportErrorType.REQUIRED,
                    requiredMessage(LOGIN_NAME_COLUMN)));
            } else {
                String normalized = LoginName.normalize(text);
                loginName = normalized;
                loginKey = normalized;
                if (text.length() > LOGIN_NAME_MAX || normalized.length() > LOGIN_NAME_MAX) {
                    errors.add(error(rowNumber, LOGIN_NAME_COLUMN, UserImportErrorType.TOO_LONG,
                        tooLongMessage(LOGIN_NAME_COLUMN, LOGIN_NAME_MAX)));
                }
            }
        }

        String password = null;
        if (raw.password().numeric()) {
            errors.add(error(rowNumber, PASSWORD_COLUMN, UserImportErrorType.NOT_TEXT, notTextPasswordMessage()));
        } else {
            String text = raw.password().text();
            if (text.isEmpty()) {
                errors.add(error(rowNumber, PASSWORD_COLUMN, UserImportErrorType.REQUIRED,
                    requiredMessage(PASSWORD_COLUMN)));
            } else if (!PasswordPolicy.isValid(text)) {
                errors.add(error(rowNumber, PASSWORD_COLUMN, UserImportErrorType.PASSWORD_INVALID,
                    passwordInvalidMessage()));
            } else {
                password = text;
            }
        }

        String dept = validateAttribute(raw.dept(), DEPT_COLUMN, rowNumber, errors);
        String org = validateAttribute(raw.org(), ORG_COLUMN, rowNumber, errors);
        UserRole role = parseRole(raw.role().text(), rowNumber, errors);

        List<String> groupNames = splitGroups(raw.groups().text());
        List<String> groupIds = new ArrayList<>();
        for (String groupName : groupNames) {
            String groupId = groupIdsByKey.get(key(groupName));
            if (groupId == null) {
                errors.add(error(rowNumber, GROUPS_COLUMN, UserImportErrorType.GROUP_NOT_FOUND,
                    groupNotFoundMessage(groupName)));
            } else if (!groupIds.contains(groupId)) {
                groupIds.add(groupId);
            }
        }

        return new ValidatedRow(rowNumber, displayName, loginName, loginKey, password, org, dept, role,
            List.copyOf(groupNames), List.copyOf(groupIds), errors);
    }

    private static String validateAttribute(UserImportSheet.RawCell cell, String column, int rowNumber,
                                            List<UserImportRowError> errors) {
        String text = cell.text();
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > ATTRIBUTE_VALUE_MAX) {
            errors.add(error(rowNumber, column, UserImportErrorType.TOO_LONG,
                tooLongMessage(column, ATTRIBUTE_VALUE_MAX)));
        } else if (text.chars().anyMatch(Character::isISOControl)) {
            errors.add(error(rowNumber, column, UserImportErrorType.INVALID_VALUE, controlCharMessage(column)));
        }
        return text;
    }

    private static UserRole parseRole(String text, int rowNumber, List<UserImportRowError> errors) {
        if (text.isEmpty()) {
            return UserRole.USER;
        }
        try {
            return UserRole.valueOf(text.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            errors.add(error(rowNumber, ROLE_COLUMN, UserImportErrorType.ROLE_UNKNOWN, roleUnknownMessage()));
            return null;
        }
    }

    private static List<String> splitGroups(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        Map<String, String> distinct = new LinkedHashMap<>();
        for (String part : GROUP_SEPARATOR.split(text)) {
            String name = part.trim();
            if (!name.isEmpty()) {
                distinct.putIfAbsent(key(name), name);
            }
        }
        return List.copyOf(distinct.values());
    }

    private List<String> encodePasswords(List<ValidatedRow> rows) {
        int threads = Math.min(rows.size(), Math.min(MAX_HASH_THREADS,
            Math.max(1, Runtime.getRuntime().availableProcessors())));
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<String>> futures = new ArrayList<>(rows.size());
            for (ValidatedRow row : rows) {
                futures.add(pool.submit(() -> passwordEncoder.encode(row.password())));
            }
            List<String> hashes = new ArrayList<>(rows.size());
            for (Future<String> future : futures) {
                hashes.add(future.get());
            }
            return hashes;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("user import interrupted", error);
        } catch (ExecutionException error) {
            if (error.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("user import password encoding failed", error.getCause());
        }
    }

    private static String key(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static UserImportRowError error(int rowNumber, String column, UserImportErrorType type, String message) {
        return new UserImportRowError(rowNumber, column, type, message);
    }

    private static String requiredMessage(String column) {
        return UserImportSheet.message(column + "不能为空", column + " is required");
    }

    private static String tooLongMessage(String column, int maxLength) {
        return UserImportSheet.message(column + "不能超过 " + maxLength + " 个字符",
            column + " must be at most " + maxLength + " characters");
    }

    private static String passwordInvalidMessage() {
        return UserImportSheet.message(
            "初始密码不符合要求：至少 " + PasswordPolicy.MIN_CHARACTERS + " 个字符，按 UTF-8 不超过 "
                + PasswordPolicy.MAX_UTF8_BYTES + " 字节",
            "Password must be at least " + PasswordPolicy.MIN_CHARACTERS + " characters and at most "
                + PasswordPolicy.MAX_UTF8_BYTES + " UTF-8 bytes");
    }

    private static String roleUnknownMessage() {
        return UserImportSheet.message("角色只能是 ADMIN 或 USER，留空为 USER",
            "Role must be ADMIN or USER, or blank for USER");
    }

    private static String groupNotFoundMessage(String groupName) {
        String shown = groupName.length() > 64 ? groupName.substring(0, 64) + "…" : groupName;
        return UserImportSheet.message("用户组不存在：" + shown, "User group not found: " + shown);
    }

    private static String notTextLoginMessage() {
        return UserImportSheet.message("登录名是数字格式，请将该列设为文本格式后重新填写",
            "Login name is a numeric cell; format the column as text and re-enter it");
    }

    private static String notTextPasswordMessage() {
        return UserImportSheet.message("初始密码是数字格式，请将该列设为文本格式后重新填写",
            "Password is a numeric cell; format the column as text and re-enter it");
    }

    private static String controlCharMessage(String column) {
        return UserImportSheet.message(column + "包含控制字符", column + " contains control characters");
    }

    private static String notice() {
        return UserImportSheet.message(
            "导入的账号初始状态为启用，角色按文件填写（留空为普通用户）；导入的账号首次登录须改密。",
            "Imported accounts are created as active with the role from the file (USER when blank); "
                + "imported accounts must change their password on first login.");
    }

    private static String importedMessage(int created) {
        return UserImportSheet.message(
            "已导入 " + created + " 个账号；导入的账号首次登录须改密。",
            "Imported " + created + " account(s); imported accounts must change their password on first login.");
    }

    private record Validation(List<ValidatedRow> rows, List<UserImportRowError> errors) {
    }

    private record ValidatedRow(int rowNumber, String displayName, String loginName, String loginKey,
                                String password, String org, String dept, UserRole role,
                                List<String> groupNames, List<String> groupIds,
                                List<UserImportRowError> errors) {

        UserImportRow toRow() {
            return new UserImportRow(rowNumber, loginName, displayName, role, org, dept, groupNames,
                List.copyOf(errors));
        }

        CreateUserRequest toRequest() {
            CreateUserRequest request = new CreateUserRequest();
            request.setName(loginName);
            request.setDisplayName(displayName);
            request.setPassword(password);
            request.setRole(role);
            request.setOrg(org);
            request.setDept(dept);
            request.setGroupIds(groupIds);
            return request;
        }
    }
}
