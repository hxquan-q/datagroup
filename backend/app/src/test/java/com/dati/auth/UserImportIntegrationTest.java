package com.dati.auth;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.base.RequestContext;
import com.dati.common.JsonUtils;
import com.jayway.jsonpath.JsonPath;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:user-import;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("User import integration tests")
class UserImportIntegrationTest {

    private static final String DEFAULT_PASSWORD = "QaTest123456";
    private static final String XLSX_CONTENT_TYPE =
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String AUTH = HttpHeaders.AUTHORIZATION;
    private static final String ACCEPT_LANGUAGE = HttpHeaders.ACCEPT_LANGUAGE;

    @Autowired
    private MockMvc http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApiKeyService apiKeys;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("Admin previews and imports accounts matching the file while passwords stay out of responses and logs")
    void adminPreviewsAndImportsAccounts(CapturedOutput output) throws Exception {
        Session admin = account(UserRole.ADMIN);
        String suffix = shortId();
        String groupQuality = "质量部-" + suffix;
        String groupDuty = "值班组-" + suffix;
        String groupQualityId = createGroup(admin, groupQuality);
        String groupDutyId = createGroup(admin, groupDuty);
        String login1 = "zhangsan-" + suffix;
        String login3 = "lisi-" + suffix;
        String pass1 = "Imp-" + suffix + "-A1";
        String pass2 = "000" + suffix;
        String pass3 = "Zero" + suffix + "00";
        byte[] file = filledTemplate(template(admin),
            new Object[]{"张三", "ZhangSan-" + suffix, pass1,
                "生产部", "一厂", "admin", groupQuality + "、 " + groupDuty},
            new Object[]{"001234", "001234", pass2, "", "", "", ""},
            new Object[]{"李四", " " + login3 + " ", pass3,
                "质检部", "", "user", groupQuality + "," + groupDuty});
        long usersBefore = count("users");
        long aclsBefore = count("resource_acl");
        long auditsBefore = count("admin_audit_log");

        MvcResult previewResult = preview(admin, file, "zh-CN")
            .andExpect(status().isOk())
            .andReturn();
        String previewBody = previewResult.getResponse().getContentAsString();
        Map<String, Object> preview = JsonPath.read(previewBody, "$");
        assertThat(preview.get("total")).isEqualTo(3);
        assertThat(preview.get("valid")).isEqualTo(3);
        assertThat(preview.get("invalid")).isEqualTo(0);
        assertThat(preview.get("initial_status")).isEqualTo("ACTIVE");
        assertThat(preview.get("password_change_required")).isEqualTo(true);
        assertThat((String) preview.get("notice")).contains("导入的账号首次登录须改密");
        List<Map<String, Object>> previewRows = JsonPath.read(previewBody, "$.rows");
        assertThat(previewRows.get(0)).containsEntry("row_number", 2);
        assertThat(previewRows.get(0)).containsEntry("name", login1).containsEntry("display_name", "张三")
            .containsEntry("role", "ADMIN").containsEntry("org", "一厂").containsEntry("dept", "生产部");
        assertThat((List<String>) previewRows.get(0).get("groups")).containsExactly(groupQuality, groupDuty);
        assertThat(previewRows.get(0)).doesNotContainKey("password");
        assertThat(previewRows.get(1)).containsEntry("name", "001234").containsEntry("role", "USER");
        assertThat(previewBody).doesNotContain(pass1, pass2, pass3);
        assertThat(count("users")).isEqualTo(usersBefore);

        MvcResult importResult = importFile(admin, file, "zh-CN")
            .andExpect(status().isOk())
            .andReturn();
        String importBody = importResult.getResponse().getContentAsString();
        Map<String, Object> result = JsonPath.read(importBody, "$");
        assertThat(result.get("created")).isEqualTo(3);
        assertThat(result.get("initial_status")).isEqualTo("ACTIVE");
        assertThat(result.get("password_change_required")).isEqualTo(true);
        assertThat((String) result.get("message")).contains("导入的账号首次登录须改密");
        assertThat(importBody).doesNotContain(pass1, pass2, pass3);
        assertThat(count("users")).isEqualTo(usersBefore + 3);
        assertThat(count("resource_acl")).isEqualTo(aclsBefore);
        // Three USER CREATE entries plus three ATTRIBUTE_VALUE CREATE entries for org and dept.
        assertThat(count("admin_audit_log")).isEqualTo(auditsBefore + 6);

        Map<String, Object> first = jdbc.queryForMap("""
            select id, name, display_name, role, status, must_change_password, credential_version,
                   created_by, updated_by
            from users where name = ?
            """, login1);
        assertThat(first.get("DISPLAY_NAME")).isEqualTo("张三");
        assertThat(first.get("ROLE")).isEqualTo("ADMIN");
        assertThat(first.get("STATUS")).isEqualTo("ACTIVE");
        assertThat(first.get("MUST_CHANGE_PASSWORD")).isEqualTo(true);
        assertThat(first.get("CREDENTIAL_VERSION")).isEqualTo(0);
        assertThat(first.get("CREATED_BY")).isEqualTo(admin.userId());
        assertThat(first.get("UPDATED_BY")).isEqualTo(admin.userId());
        String firstId = (String) first.get("ID");
        assertThat(attributes(firstId)).containsEntry("org", "一厂").containsEntry("dept", "生产部");
        assertThat(groupIds(firstId)).containsExactlyInAnyOrder(groupQualityId, groupDutyId);
        AuditRow firstAudit = singleCreateAudit(firstId);
        assertThat(firstAudit.newValue()).doesNotContain("password", pass1, "$2a$", "$2b$");

        Map<String, Object> second = jdbc.queryForMap("""
            select id, name, display_name, role, status, must_change_password
            from users where name = ?
            """, "001234");
        assertThat(second.get("DISPLAY_NAME")).isEqualTo("001234");
        assertThat(second.get("ROLE")).isEqualTo("USER");
        assertThat(second.get("STATUS")).isEqualTo("ACTIVE");
        assertThat(second.get("MUST_CHANGE_PASSWORD")).isEqualTo(true);
        String secondId = (String) second.get("ID");
        assertThat(attributes(secondId)).isEmpty();
        assertThat(groupIds(secondId)).isEmpty();

        Map<String, Object> third = jdbc.queryForMap("""
            select id, name, display_name, role, status, must_change_password
            from users where name = ?
            """, login3);
        assertThat(third.get("DISPLAY_NAME")).isEqualTo("李四");
        assertThat(third.get("ROLE")).isEqualTo("USER");
        assertThat(third.get("STATUS")).isEqualTo("ACTIVE");
        assertThat(third.get("MUST_CHANGE_PASSWORD")).isEqualTo(true);
        assertThat(attributes((String) third.get("ID"))).containsEntry("dept", "质检部").doesNotContainKey("org");
        assertThat(groupIds((String) third.get("ID")))
            .containsExactlyInAnyOrder(groupQualityId, groupDutyId);

        String token = login("001234", pass2);
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("001234"))
            .andExpect(jsonPath("$.display_name").value("001234"))
            .andExpect(jsonPath("$.role").value("USER"))
            .andExpect(jsonPath("$.password_change_required").value(true));
        String firstToken = login(login1, pass1);
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + firstToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value(login1))
            .andExpect(jsonPath("$.display_name").value("张三"))
            .andExpect(jsonPath("$.role").value("ADMIN"))
            .andExpect(jsonPath("$.password_change_required").value(true));
        String thirdToken = login(login3, pass3);
        http.perform(get("/v1/auth/me").header(AUTH, "Bearer " + thirdToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value(login3))
            .andExpect(jsonPath("$.role").value("USER"))
            .andExpect(jsonPath("$.password_change_required").value(true));

        assertThat(output.getAll()).doesNotContain(pass1, pass2, pass3);
    }

    @Test
    @DisplayName("Import with a duplicate login on row 2 returns AUTH013 and writes no users, memberships or grants")
    void duplicateLoginOnRowTwoWritesNothing(CapturedOutput output) throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session existing = account(UserRole.USER);
        String groupName = "导入组-" + shortId();
        createGroup(admin, groupName);
        String validPass = "Whole-" + shortId() + "-B2";
        String duplicatePass = "Dup-" + shortId() + "-C3";
        String newLogin = "whole-" + shortId();
        byte[] file = filledTemplate(template(admin),
            new Object[]{"Duplicated", existing.login(), duplicatePass, "生产部", "一厂", "USER", groupName},
            new Object[]{"Whole", newLogin, validPass, "生产部", "一厂", "USER", groupName});
        Map<String, Long> before = tableCounts();

        MvcResult previewResult = preview(admin, file, "zh-CN")
            .andExpect(status().isOk())
            .andReturn();
        String previewBody = previewResult.getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(previewBody, "$.total")).isEqualTo(2);
        assertThat((Integer) JsonPath.read(previewBody, "$.valid")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(previewBody, "$.invalid")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(previewBody, "$.rows[0].errors[0].row_number")).isEqualTo(2);
        assertThat((String) JsonPath.read(previewBody, "$.rows[0].errors[0].column")).isEqualTo("登录名");
        assertThat((String) JsonPath.read(previewBody, "$.rows[0].errors[0].type")).isEqualTo("NAME_EXISTS");
        assertThat((String) JsonPath.read(previewBody, "$.rows[0].errors[0].message")).isNotBlank();
        assertThat((List<?>) JsonPath.read(previewBody, "$.rows[1].errors")).isEmpty();
        assertThat(previewBody).doesNotContain(validPass, duplicatePass);

        MvcResult importResult = importFile(admin, file, "zh-CN")
            .andExpect(status().isConflict())
            .andReturn();
        String body = importResult.getResponse().getContentAsString();
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("AUTH013");
        assertThat((String) JsonPath.read(body, "$.message")).isEqualTo("导入文件有错误行：共 1 行，未创建任何账号");
        assertThat((Integer) JsonPath.read(body, "$.errors[0].row_number")).isEqualTo(2);
        assertThat((String) JsonPath.read(body, "$.errors[0].column")).isEqualTo("登录名");
        assertThat((String) JsonPath.read(body, "$.errors[0].type")).isEqualTo("NAME_EXISTS");
        assertThat((String) JsonPath.read(body, "$.errors[0].message")).isNotBlank();
        assertThat(body).doesNotContain(validPass, duplicatePass);

        assertThat(tableCounts()).isEqualTo(before);
        assertThat(output.getAll()).doesNotContain(validPass, duplicatePass);
    }

    @Test
    @DisplayName("Duplicate logins inside the file are reported on every involved row and import is rejected")
    void duplicateWithinFileMarksBothRows() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String login = "twice-" + shortId();
        byte[] file = filledTemplate(template(admin),
            new Object[]{"First", login, "TwicePass-001", "", "", "", ""},
            new Object[]{"Second", " " + login.toUpperCase(Locale.ROOT) + " ", "TwicePass-002", "", "", "", ""});
        Map<String, Long> before = tableCounts();

        MvcResult previewResult = preview(admin, file, "en")
            .andExpect(status().isOk())
            .andReturn();
        String previewBody = previewResult.getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(previewBody, "$.invalid")).isEqualTo(2);
        assertThat((String) JsonPath.read(previewBody, "$.rows[0].errors[0].type")).isEqualTo("NAME_DUPLICATED");
        assertThat((Integer) JsonPath.read(previewBody, "$.rows[0].errors[0].row_number")).isEqualTo(2);
        assertThat((String) JsonPath.read(previewBody, "$.rows[1].errors[0].type")).isEqualTo("NAME_DUPLICATED");
        assertThat((Integer) JsonPath.read(previewBody, "$.rows[1].errors[0].row_number")).isEqualTo(3);

        MvcResult importResult = importFile(admin, file, "en")
            .andExpect(status().isConflict())
            .andReturn();
        String body = importResult.getResponse().getContentAsString();
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("AUTH013");
        assertThat((List<?>) JsonPath.read(body, "$.errors")).hasSize(2);
        assertThat((String) JsonPath.read(body, "$.errors[0].type")).isEqualTo("NAME_DUPLICATED");
        assertThat((String) JsonPath.read(body, "$.errors[1].type")).isEqualTo("NAME_DUPLICATED");
        assertThat(tableCounts()).isEqualTo(before);
    }

    @Test
    @DisplayName("Import revalidates the file against the current database state")
    void importRevalidatesAfterPreview() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String login = "race-" + shortId();
        String password = "RacePass-" + shortId();
        byte[] file = filledTemplate(template(admin),
            new Object[]{"Race", login, password, "", "", "", ""});
        preview(admin, file, "en").andExpect(status().isOk())
            .andExpect(jsonPath("$.valid").value(1));
        createViaApi(admin, login, "Race", "USER", null, null, List.of());
        long usersBefore = count("users");

        MvcResult result = importFile(admin, file, "en")
            .andExpect(status().isConflict())
            .andReturn();
        assertThat((String) JsonPath.read(result.getResponse().getContentAsString(), "$.code"))
            .isEqualTo("AUTH013");
        assertThat((String) JsonPath.read(result.getResponse().getContentAsString(),
            "$.errors[0].type")).isEqualTo("NAME_EXISTS");
        assertThat(count("users")).isEqualTo(usersBefore);
    }

    @Test
    @DisplayName("Import revalidates user groups after preview so a deleted group rejects the batch")
    void importRejectsGroupDeletedAfterPreview() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String groupName = "预检后删除组-" + shortId();
        String groupId = createGroup(admin, groupName);
        String login = "group-race-" + shortId();
        String password = "GroupPass-" + shortId();
        byte[] file = filledTemplate(template(admin),
            new Object[]{"Group", login, password, "生产部", "一厂", "USER", groupName});
        preview(admin, file, "en").andExpect(status().isOk())
            .andExpect(jsonPath("$.valid").value(1));
        http.perform(delete("/v1/user-groups/{id}", groupId).header(AUTH, admin.web()))
            .andExpect(status().isOk());
        long usersBefore = count("users");
        long membersBefore = count("user_group_member");
        long auditsBefore = count("admin_audit_log");

        MvcResult result = importFile(admin, file, "en")
            .andExpect(status().isConflict())
            .andReturn();
        String body = result.getResponse().getContentAsString();
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("AUTH013");
        assertThat((Integer) JsonPath.read(body, "$.errors[0].row_number")).isEqualTo(2);
        assertThat((String) JsonPath.read(body, "$.errors[0].column")).isEqualTo("用户组");
        assertThat((String) JsonPath.read(body, "$.errors[0].type")).isEqualTo("GROUP_NOT_FOUND");
        assertThat((String) JsonPath.read(body, "$.errors[0].message")).contains(groupName);
        assertThat(body).doesNotContain(password);
        assertThat(count("users")).isEqualTo(usersBefore);
        assertThat(count("user_group_member")).isEqualTo(membersBefore);
        assertThat(count("admin_audit_log")).isEqualTo(auditsBefore);
    }

    @Test
    @DisplayName("An initial password with surrounding spaces is trimmed: the trimmed password logs in and the spaced form does not")
    void initialPasswordIsTrimmedForLogin() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String login = "space-" + shortId();
        String password = "SpacePass-" + shortId();
        byte[] file = filledTemplate(template(admin),
            new Object[]{"Space", login, "  " + password + "  ", "", "", "", ""});

        importFile(admin, file, "en")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.created").value(1));

        String token = login(login, password);
        assertThat(token).isNotBlank();
        http.perform(post("/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"type":"local","name":"%s","password":"%s"}
                        """.formatted(login, "  " + password + "  ")))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("AUTH001"));
    }

    @Test
    @DisplayName("Row-level errors cover numeric cells, unknown roles, missing groups and password rules without creating groups")
    void rowErrorsAreReportedWithoutCreatingGroups() throws Exception {
        Session admin = account(UserRole.ADMIN);
        String badPassword = "Bad" + shortId().substring(0, 3);
        byte[] file = filledTemplate(template(admin),
            new Object[]{"Numeric", 1234, 12345678, "", "", "USER", ""},
            new Object[]{"BadRole", "badrole-" + shortId(), "GoodPass-1", "", "", "manager", ""},
            new Object[]{"BadGroup", "badgroup-" + shortId(), "GoodPass-2", "", "", "", "不存在组-" + shortId()},
            new Object[]{"短密码", "shortpw-" + shortId(), badPassword, "", "", "", ""},
            new Object[]{"Missing", "", "", "生产部", "", "", ""});
        Map<String, Long> before = tableCounts();

        MvcResult previewResult = preview(admin, file, "en")
            .andExpect(status().isOk())
            .andReturn();
        String previewBody = previewResult.getResponse().getContentAsString();
        assertThat((Integer) JsonPath.read(previewBody, "$.total")).isEqualTo(5);
        assertThat((Integer) JsonPath.read(previewBody, "$.invalid")).isEqualTo(5);
        assertThat((List<String>) JsonPath.read(previewBody, "$.rows[*].errors[*].type"))
            .containsExactly("NOT_TEXT", "NOT_TEXT", "ROLE_UNKNOWN", "GROUP_NOT_FOUND", "PASSWORD_INVALID",
                "REQUIRED", "REQUIRED");
        assertThat((List<String>) JsonPath.read(previewBody, "$.rows[*].errors[*].column"))
            .containsExactly("登录名", "初始密码", "角色", "用户组", "初始密码", "登录名", "初始密码");
        assertThat(previewBody).doesNotContain("GoodPass-1", "GoodPass-2", "12345678", badPassword);

        MvcResult importResult = importFile(admin, file, "en")
            .andExpect(status().isConflict())
            .andReturn();
        String body = importResult.getResponse().getContentAsString();
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("AUTH013");
        assertThat((List<?>) JsonPath.read(body, "$.errors")).hasSize(7);
        assertThat(body).doesNotContain("GoodPass-1", "GoodPass-2", "12345678", badPassword);
        assertThat(tableCounts()).isEqualTo(before);
    }

    @Test
    @DisplayName("Files over 500 data rows are rejected while exactly 500 rows preview successfully")
    void rowLimitBoundary() throws Exception {
        Session admin = account(UserRole.ADMIN);
        long usersBefore = count("users");
        byte[] fiveHundred = bulkTemplate(admin, 500);
        preview(admin, fiveHundred, "en")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(500))
            .andExpect(jsonPath("$.valid").value(500));

        byte[] fiveHundredOne = bulkTemplate(admin, 501);
        preview(admin, fiveHundredOne, "zh-CN")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"))
            .andExpect(jsonPath("$.message", containsString("500 行")));
        importFile(admin, fiveHundredOne, "en")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"));
        assertThat(count("users")).isEqualTo(usersBefore);
    }

    @Test
    @DisplayName("Template download is admin-only, text-formatted and explains the first-login password change")
    void templateAndAdminOnlyAccess() throws Exception {
        Session admin = account(UserRole.ADMIN);
        Session ordinary = account(UserRole.USER);
        Map<String, Long> before = tableCounts();

        MvcResult templateResult = http.perform(get("/v1/users/import/template").header(AUTH, admin.web()))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                containsString("user-import-template.xlsx")))
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, XLSX_CONTENT_TYPE))
            .andReturn();
        byte[] bytes = templateResult.getResponse().getContentAsByteArray();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertThat(workbook.getSheetName(0)).isEqualTo("人员导入");
            Sheet data = workbook.getSheetAt(0);
            assertThat(data.getRow(0).getCell(0).getStringCellValue()).isEqualTo("姓名（必填）");
            assertThat(data.getRow(0).getCell(1).getStringCellValue()).isEqualTo("登录名（必填）");
            assertThat(data.getRow(0).getCell(2).getStringCellValue()).isEqualTo("初始密码（必填）");
            assertThat(data.getRow(0).getCell(6).getStringCellValue()).isEqualTo("用户组（选填）");
            assertThat(data.getColumnStyle(1).getDataFormatString()).isEqualTo("@");
            assertThat(data.getColumnStyle(2).getDataFormatString()).isEqualTo("@");
            String guide = sheetText(workbook.getSheetAt(1));
            assertThat(guide).contains("导入的账号首次登录须改密");
            assertThat(guide).contains("内置的“全员”不能填写（全员不需要添加成员）");
        }
        byte[] oneRow = filledTemplate(bytes, new Object[]{"张三", "one-" + shortId(), "OnePass-123", "", "", "", ""});

        for (String identity : List.of(ordinary.web(), ordinary.api())) {
            http.perform(get("/v1/users/import/template").header(AUTH, identity))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
            http.perform(multipart("/v1/users/import/preview")
                    .file(new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, oneRow))
                    .header(AUTH, identity))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
            http.perform(multipart("/v1/users/import")
                    .file(new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, oneRow))
                    .header(AUTH, identity))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PM001"));
        }
        assertThat(tableCounts()).isEqualTo(before);
    }

    private ResultActions preview(Session admin, byte[] file, String language) throws Exception {
        return http.perform(multipart("/v1/users/import/preview")
            .file(new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, file))
            .header(AUTH, admin.web())
            .header(ACCEPT_LANGUAGE, language));
    }

    private ResultActions importFile(Session admin, byte[] file, String language) throws Exception {
        return http.perform(multipart("/v1/users/import")
            .file(new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, file))
            .header(AUTH, admin.web())
            .header(ACCEPT_LANGUAGE, language));
    }

    private byte[] template(Session admin) throws Exception {
        MvcResult result = http.perform(get("/v1/users/import/template").header(AUTH, admin.web()))
            .andExpect(status().isOk())
            .andReturn();
        return result.getResponse().getContentAsByteArray();
    }

    private static byte[] filledTemplate(byte[] template, Object[]... rows) throws Exception {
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

    private byte[] bulkTemplate(Session admin, int rows) throws Exception {
        Object[][] values = new Object[rows][];
        for (int i = 0; i < rows; i++) {
            values[i] = new Object[]{"用户" + i, "bulk-" + i, "BulkPass-" + i, "", "", "", ""};
        }
        return filledTemplate(template(admin), values);
    }

    private Session account(UserRole role) throws Exception {
        String login = "imp-" + role.name().toLowerCase(Locale.ROOT) + "-" + shortId();
        User user = new User();
        user.setName(login);
        user.setDisplayName(login);
        user.setRole(role);
        UserPO saved = users.save(UserMapper.toUserPO(user, passwordEncoder.encode(DEFAULT_PASSWORD)));
        String web = "Bearer " + login(login, DEFAULT_PASSWORD);
        String api = "Bearer " + apiKeys.create(saved.getId(), "import test", null).plaintext();
        return new Session(saved.getId(), login, DEFAULT_PASSWORD, web, api);
    }

    private String createViaApi(Session admin, String login, String displayName, String role,
                                String org, String dept, List<String> groupIds) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", login);
        request.put("display_name", displayName);
        request.put("password", "InitPass123");
        request.put("role", role);
        request.put("org", org);
        request.put("dept", dept);
        request.put("group_ids", groupIds);
        MvcResult created = http.perform(json(post("/v1/users"), request).header(AUTH, admin.web()))
            .andExpect(status().isOk())
            .andReturn();
        return JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    }

    private String createGroup(Session admin, String name) throws Exception {
        MvcResult result = http.perform(json(post("/v1/user-groups"), Map.of("name", name))
                .header(AUTH, admin.web()))
            .andExpect(status().isOk())
            .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private Map<String, String> attributes(String userId) {
        Map<String, String> values = new LinkedHashMap<>();
        jdbc.queryForList("""
            select d.attribute_key, v.value_text
            from user_attribute_value v
            join user_attribute_def d on d.id = v.attribute_id
            where v.user_id = ?
            """, userId).forEach(row ->
            values.put((String) row.get("ATTRIBUTE_KEY"), (String) row.get("VALUE_TEXT")));
        return values;
    }

    private List<String> groupIds(String userId) {
        return jdbc.queryForList("select group_id from user_group_member where user_id = ?", String.class, userId);
    }

    private AuditRow singleCreateAudit(String userId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            select action, new_value from admin_audit_log
            where target_type = 'USER' and target_id = ? order by created_at
            """, userId);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("ACTION")).isEqualTo("CREATE");
        return new AuditRow((String) rows.get(0).get("NEW_VALUE"));
    }

    private Map<String, Long> tableCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : List.of("users", "user_group", "user_group_member", "user_attribute_value",
            "resource_acl", "admin_audit_log")) {
            counts.put(table, count(table));
        }
        return counts;
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }

    private String login(String login, String password) throws Exception {
        MvcResult result = http.perform(post("/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"type":"local","name":"%s","password":"%s"}
                        """.formatted(login, password)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, Object body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(JsonUtils.toJson(body));
    }

    private static String sheetText(Sheet sheet) {
        StringBuilder text = new StringBuilder();
        for (Row row : sheet) {
            row.forEach(cell -> {
                if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING) {
                    text.append(cell.getStringCellValue()).append('\n');
                }
            });
        }
        return text.toString();
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record Session(String userId, String login, String password, String web, String api) {
    }

    private record AuditRow(String newValue) {
    }
}
