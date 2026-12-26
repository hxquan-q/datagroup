package com.dati.auth;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.domain.service.UserAccountService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import com.dati.auth.repository.po.UserPO;
import com.dati.auth.server.pojo.CreateUserRequest;
import com.dati.base.RequestContext;
import com.jayway.jsonpath.JsonPath;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:user-import-conflict;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@DisplayName("User import conflict integration test")
class UserImportConflictIntegrationTest {

    private static final String DEFAULT_PASSWORD = "QaTest123456";
    private static final String XLSX_CONTENT_TYPE =
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String AUTH = HttpHeaders.AUTHORIZATION;

    @Autowired
    private MockMvc http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository users;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @Autowired
    private PlatformTransactionManager transactions;

    @MockitoBean
    private UserAccountService userAccountService;

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("A concurrent duplicate login makes the later import answer 409 AUTH013 with the row error and create nothing")
    void concurrentDuplicateLoginIsReportedAsRowError() throws Exception {
        String adminLogin = "imp-admin-" + shortId();
        User admin = new User();
        admin.setName(adminLogin);
        admin.setDisplayName(adminLogin);
        admin.setRole(UserRole.ADMIN);
        UserPO savedAdmin = users.save(UserMapper.toUserPO(admin, passwordEncoder.encode(DEFAULT_PASSWORD)));
        String adminToken = login(adminLogin, DEFAULT_PASSWORD);

        String login = "race-" + shortId();
        String password = "RacePass-" + shortId();
        byte[] file = filledTemplate(template(adminToken),
            new Object[]{"Race", login, password, "", "", "", ""});
        long usersBefore = count("users");
        long auditsBefore = count("admin_audit_log");

        TransactionTemplate concurrentWinner = new TransactionTemplate(transactions);
        concurrentWinner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        doAnswer(invocation -> {
            CreateUserRequest request = invocation.getArgument(0);
            String hash = invocation.getArgument(1);
            concurrentWinner.executeWithoutResult(status -> {
                UserPO winner = new UserPO();
                winner.setName(request.getName());
                winner.setDisplayName("Concurrent winner");
                winner.setPassword(hash);
                winner.setRole(request.getRole());
                winner.setStatus(UserStatus.ACTIVE);
                winner.setMustChangePassword(true);
                winner.setCreatedBy(savedAdmin.getId());
                winner.setUpdatedBy(savedAdmin.getId());
                users.saveAndFlush(winner);
            });
            UserPO imported = new UserPO();
            imported.setName(request.getName());
            imported.setDisplayName(request.getDisplayName());
            imported.setPassword(hash);
            imported.setRole(request.getRole());
            imported.setStatus(UserStatus.ACTIVE);
            imported.setMustChangePassword(true);
            imported.setCreatedBy(savedAdmin.getId());
            imported.setUpdatedBy(savedAdmin.getId());
            return users.saveAndFlush(imported).getId();
        }).when(userAccountService).createUser(any(CreateUserRequest.class), anyString());

        MvcResult result = http.perform(multipart("/v1/users/import")
                .file(new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, file))
                .header(AUTH, "Bearer " + adminToken)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en"))
            .andExpect(status().isConflict())
            .andReturn();
        String body = result.getResponse().getContentAsString();
        assertThat((String) JsonPath.read(body, "$.code")).isEqualTo("AUTH013");
        assertThat((Integer) JsonPath.read(body, "$.errors[0].row_number")).isEqualTo(2);
        assertThat((String) JsonPath.read(body, "$.errors[0].column")).isEqualTo("登录名");
        assertThat((String) JsonPath.read(body, "$.errors[0].type")).isEqualTo("NAME_EXISTS");
        assertThat((String) JsonPath.read(body, "$.errors[0].message")).isNotBlank();
        assertThat(body).doesNotContain(password);

        assertThat(count("users")).isEqualTo(usersBefore + 1);
        assertThat(jdbc.queryForObject("select count(*) from users where name = ?", Long.class, login))
            .isEqualTo(1);
        assertThat(jdbc.queryForObject("select display_name from users where name = ?", String.class, login))
            .isEqualTo("Concurrent winner");
        assertThat(jdbc.queryForObject("select count(*) from users where display_name = ?", Long.class, "Race"))
            .isZero();
        assertThat(count("admin_audit_log")).isEqualTo(auditsBefore);
    }

    private byte[] template(String token) throws Exception {
        MvcResult result = http.perform(get("/v1/users/import/template").header(AUTH, "Bearer " + token))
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
                    if (value instanceof String text && !text.isEmpty()) {
                        row.createCell(c).setCellValue(text);
                    }
                }
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private String login(String login, String password) throws Exception {
        MvcResult result = http.perform(post("/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"type":"local","name":"%s","password":"%s"}
                        """.formatted(login, password)))
            .andExpect(status().isOk())
            .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
