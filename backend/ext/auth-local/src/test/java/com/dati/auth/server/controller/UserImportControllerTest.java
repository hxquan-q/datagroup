package com.dati.auth.server.controller;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserImportErrorType;
import com.dati.auth.domain.model.UserRole;
import com.dati.auth.domain.model.UserStatus;
import com.dati.auth.domain.service.AuthenticationService;
import com.dati.auth.domain.service.UserImportRejectedException;
import com.dati.auth.domain.service.UserImportService;
import com.dati.auth.server.pojo.UserImportPreview;
import com.dati.auth.server.pojo.UserImportResult;
import com.dati.auth.server.pojo.UserImportRow;
import com.dati.auth.server.pojo.UserImportRowError;
import com.dati.base.RequestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(UserImportController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("UserImportController tests")
class UserImportControllerTest {

    private static final String XLSX_CONTENT_TYPE =
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UserImportService userImportService;

    @MockitoBean
    private AuthenticationService authenticationService;

    @BeforeEach
    void setUp() {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.ADMIN)));
    }

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("Template download returns an attachment xlsx to an administrator")
    void templateDownload() throws Exception {
        byte[] bytes = {1, 2, 3, 4};
        when(userImportService.template()).thenReturn(bytes);

        mockMvc.perform(get("/v1/users/import/template"))
            .andExpect(status().isOk())
            .andExpect(content().contentType(XLSX_CONTENT_TYPE))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"user-import-template.xlsx\""))
            .andExpect(content().bytes(bytes));

        verify(userImportService).template();
    }

    @Test
    @DisplayName("Preview forwards the uploaded file bytes and returns the row contract")
    void previewForwardsFile() throws Exception {
        byte[] content = {5, 6, 7};
        UserImportRowError error = new UserImportRowError(3, "登录名", UserImportErrorType.NAME_EXISTS,
            "Login name already exists");
        UserImportPreview preview = new UserImportPreview(2, 1, 1, UserStatus.ACTIVE, true,
            "Imported accounts must change their password on first login.",
            List.of(new UserImportRow(2, "zhangsan", "张三", UserRole.ADMIN, "一厂", "生产部",
                    List.of("质量部"), List.of()),
                new UserImportRow(3, "existing", "Existing", UserRole.USER, null, null,
                    List.of(), List.of(error))));
        when(userImportService.preview(content)).thenReturn(preview);

        mockMvc.perform(multipart("/v1/users/import/preview")
                .file(new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, content))
                .header("Accept-Language", "en"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(2))
            .andExpect(jsonPath("$.valid").value(1))
            .andExpect(jsonPath("$.invalid").value(1))
            .andExpect(jsonPath("$.initial_status").value("ACTIVE"))
            .andExpect(jsonPath("$.password_change_required").value(true))
            .andExpect(jsonPath("$.notice").value(preview.notice()))
            .andExpect(jsonPath("$.rows[0].row_number").value(2))
            .andExpect(jsonPath("$.rows[0].name").value("zhangsan"))
            .andExpect(jsonPath("$.rows[0].display_name").value("张三"))
            .andExpect(jsonPath("$.rows[0].role").value("ADMIN"))
            .andExpect(jsonPath("$.rows[0].org").value("一厂"))
            .andExpect(jsonPath("$.rows[0].dept").value("生产部"))
            .andExpect(jsonPath("$.rows[0].groups[0]").value("质量部"))
            .andExpect(jsonPath("$.rows[1].errors[0].row_number").value(3))
            .andExpect(jsonPath("$.rows[1].errors[0].column").value("登录名"))
            .andExpect(jsonPath("$.rows[1].errors[0].type").value("NAME_EXISTS"))
            .andExpect(jsonPath("$.rows[1].errors[0].message").value("Login name already exists"));

        verify(userImportService).preview(content);
    }

    @Test
    @DisplayName("Import returns the created count and first-login password notice")
    void importReturnsResult() throws Exception {
        byte[] content = {8, 9};
        UserImportResult result = new UserImportResult(2, UserStatus.ACTIVE, true,
            "Imported 2 account(s); imported accounts must change their password on first login.");
        when(userImportService.importUsers(content)).thenReturn(result);

        mockMvc.perform(multipart("/v1/users/import")
                .file(new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, content)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.created").value(2))
            .andExpect(jsonPath("$.initial_status").value("ACTIVE"))
            .andExpect(jsonPath("$.password_change_required").value(true))
            .andExpect(jsonPath("$.message").value(result.message()));

        verify(userImportService).importUsers(content);
    }

    @Test
    @DisplayName("Import with error rows answers 409 AUTH013 with localized message and per-row details")
    void rejectedImportReturnsDetails() throws Exception {
        byte[] content = {1};
        UserImportRowError error = new UserImportRowError(3, "登录名", UserImportErrorType.NAME_EXISTS,
            "Login name already exists");
        when(userImportService.importUsers(any())).thenThrow(new UserImportRejectedException(List.of(error)));

        mockMvc.perform(multipart("/v1/users/import")
                .file(new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, content))
                .header("Accept-Language", "zh-CN"))
            .andExpect(status().isConflict())
            .andExpect(content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.code").value("AUTH013"))
            .andExpect(jsonPath("$.message").value("导入文件有错误行：共 1 行，未创建任何账号"))
            .andExpect(jsonPath("$.errors.length()").value(1))
            .andExpect(jsonPath("$.errors[0].row_number").value(3))
            .andExpect(jsonPath("$.errors[0].column").value("登录名"))
            .andExpect(jsonPath("$.errors[0].type").value("NAME_EXISTS"))
            .andExpect(jsonPath("$.errors[0].message").value("Login name already exists"))
            .andExpect(jsonPath("$.timestamp").isNumber());
    }

    @Test
    @DisplayName("Every endpoint rejects non-administrators before touching the service")
    void nonAdministratorIsRejected() throws Exception {
        when(authenticationService.authenticate(any())).thenReturn(Optional.of(user(UserRole.USER)));
        MockMultipartFile file = new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, new byte[]{1});

        mockMvc.perform(get("/v1/users/import/template").header(HttpHeaders.AUTHORIZATION, "Bearer test"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        mockMvc.perform(multipart("/v1/users/import/preview").file(file)
                .header(HttpHeaders.AUTHORIZATION, "Bearer test"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));
        mockMvc.perform(multipart("/v1/users/import").file(file)
                .header(HttpHeaders.AUTHORIZATION, "Bearer test"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("PM001"));

        verifyNoInteractions(userImportService);
    }

    @Test
    @DisplayName("A request without a file part is rejected as a bad request")
    void missingFileIsRejected() throws Exception {
        mockMvc.perform(multipart("/v1/users/import/preview"))
            .andExpect(status().isBadRequest());

        verifyNoInteractions(userImportService);
    }

    @Test
    @DisplayName("An unreadable upload answers 400 with the message in the request language")
    void unreadableUploadIsLocalized() throws Exception {
        MockMultipartFile unreadable = new MockMultipartFile("file", "users.xlsx", XLSX_CONTENT_TYPE, new byte[]{1}) {
            @Override
            public byte[] getBytes() throws IOException {
                throw new IOException("disk read failed");
            }
        };

        mockMvc.perform(multipart("/v1/users/import/preview").file(unreadable)
                .header("Accept-Language", "zh-CN"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"))
            .andExpect(jsonPath("$.message").value("请求参数错误：无法读取上传的导入文件"));
        mockMvc.perform(multipart("/v1/users/import").file(unreadable)
                .header("Accept-Language", "en"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("CM001"))
            .andExpect(jsonPath("$.message").value("Request parameter error: Unable to read the uploaded import file"));

        verifyNoInteractions(userImportService);
    }

    private static User user(UserRole role) {
        User user = new User();
        user.setId("user-id");
        user.setName("user");
        user.setRole(role);
        return user;
    }
}
