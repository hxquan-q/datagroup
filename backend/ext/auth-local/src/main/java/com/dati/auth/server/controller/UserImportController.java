package com.dati.auth.server.controller;

import com.dati.auth.domain.service.UserImportRejectedException;
import com.dati.auth.domain.service.UserImportService;
import com.dati.auth.domain.service.UserImportSheet;
import com.dati.auth.server.pojo.UserImportErrorResponse;
import com.dati.auth.server.pojo.UserImportPreview;
import com.dati.auth.server.pojo.UserImportResult;
import com.dati.auth.server.pojo.UserImportRowError;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.exception.ErrorMessages;
import com.dati.permission.domain.service.PermissionService;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/** Admin-only bulk account import: template download, read-only preview and batch creation. */
@RestController
@RequestMapping("/v1/users/import")
public class UserImportController {

    private static final MediaType XLSX_MEDIA_TYPE =
        MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final UserImportService userImportService;
    private final PermissionService permissionService;

    public UserImportController(UserImportService userImportService, PermissionService permissionService) {
        this.userImportService = userImportService;
        this.permissionService = permissionService;
    }

    @Operation(summary = "Download the xlsx template for bulk user import")
    @GetMapping("/template")
    public ResponseEntity<byte[]> downloadUserImportTemplate() {
        permissionService.requireAdmin();
        byte[] template = userImportService.template();
        return ResponseEntity.ok()
            .contentType(XLSX_MEDIA_TYPE)
            .header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename("user-import-template.xlsx").build().toString())
            .contentLength(template.length)
            .body(template);
    }

    @Operation(summary = "Validate an uploaded user import file without writing")
    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UserImportPreview previewUserImport(@RequestParam("file") MultipartFile file) {
        permissionService.requireAdmin();
        return userImportService.preview(readFile(file));
    }

    @Operation(summary = "Import accounts from an uploaded user import file")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UserImportResult importUsers(@RequestParam("file") MultipartFile file) {
        permissionService.requireAdmin();
        return userImportService.importUsers(readFile(file));
    }

    /** Answers AUTH013 with the row errors; the message carries the count of failing rows, never passwords. */
    @ExceptionHandler(UserImportRejectedException.class)
    public ResponseEntity<UserImportErrorResponse> handleRejected(UserImportRejectedException error) {
        List<UserImportRowError> errors = error.getErrors();
        long failedRows = errors.stream().mapToInt(UserImportRowError::rowNumber).distinct().count();
        ErrorCode code = ErrorCode.AUTH_IMPORT_INVALID;
        String message = ErrorMessages.formatLocalized(code, new Object[]{failedRows},
            LocaleContextHolder.getLocale());
        return ResponseEntity.status(code.getStatus())
            .contentType(MediaType.APPLICATION_JSON)
            .body(new UserImportErrorResponse(code.getCode(), message, errors, System.currentTimeMillis()));
    }

    private static byte[] readFile(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException error) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, UserImportSheet.message(
                "无法读取上传的导入文件", "Unable to read the uploaded import file"));
        }
    }
}
