package com.dati.semantic.server.controller;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.semantic.domain.service.SemanticWorkbookExportService;
import com.dati.semantic.domain.service.SemanticWorkbookImportService;
import com.dati.semantic.domain.service.SemanticWorkbookImportService.Applied;
import com.dati.semantic.domain.service.SemanticWorkbookImportService.Preview;
import com.dati.semantic.domain.service.SemanticWorkbookSigningKey;
import com.dati.semantic.server.assembler.SemanticWorkbookPreviewAssembler;
import com.dati.semantic.server.pojo.SemanticWorkbookPreview;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/v1/subjects/{id}/semantic-workbook")
public class SemanticWorkbookController {

    public static final long MAX_WORKBOOK_BYTES = 10L * 1024 * 1024;
    private static final MediaType XLSX_MEDIA_TYPE =
        MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final SemanticWorkbookExportService exports;
    private final SemanticWorkbookImportService imports;
    private final SemanticWorkbookPreviewAssembler assembler;
    private final SemanticWorkbookSigningKey signingKey;

    public SemanticWorkbookController(SemanticWorkbookExportService exports,
                                      SemanticWorkbookImportService imports,
                                      SemanticWorkbookPreviewAssembler assembler,
                                      SemanticWorkbookSigningKey signingKey) {
        this.exports = exports;
        this.imports = imports;
        this.assembler = assembler;
        this.signingKey = signingKey;
    }

    @Operation(summary = "Download the subject's semantic workbook as xlsx")
    @GetMapping
    public ResponseEntity<byte[]> download(@PathVariable String id) {
        byte[] workbook = exports.export(id, signingKey.get());
        String fileName = workbookFileName(id);
        ContentDisposition disposition = StandardCharsets.US_ASCII.newEncoder().canEncode(fileName)
            ? ContentDisposition.attachment().filename(fileName).build()
            : ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
            .contentType(XLSX_MEDIA_TYPE)
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
            .contentLength(workbook.length)
            .body(workbook);
    }

    @Operation(summary = "Preview an uploaded semantic workbook without writing")
    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SemanticWorkbookPreview preview(@PathVariable String id,
                                           @RequestParam("file") MultipartFile file) {
        byte[] content = readWorkbook(file);
        Preview preview = imports.preview(id, content, signingKey.get());
        return assembler.toPreview(preview.previewToken(), preview.uploadedRows(),
            preview.plan(), preview.warnings());
    }

    @Operation(summary = "Apply an uploaded semantic workbook using its preview token")
    @PostMapping(value = "/apply", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Applied apply(@PathVariable String id,
                         @RequestParam("file") MultipartFile file,
                         @RequestParam("preview_token") String previewToken) {
        if (previewToken == null || previewToken.isBlank()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "preview_token is required");
        }
        byte[] content = readWorkbook(file);
        return imports.apply(id, content, previewToken, signingKey.get(), RequestContext.currentUserId());
    }

    private static byte[] readWorkbook(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "Workbook file is empty");
        }
        if (file.getSize() > MAX_WORKBOOK_BYTES) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "Workbook file exceeds 10 MB limit");
        }
        try {
            byte[] content = file.getBytes();
            if (content.length > MAX_WORKBOOK_BYTES) {
                throw new DatiException(ErrorCode.INVALID_PARAMETER, "Workbook file exceeds 10 MB limit");
            }
            return content;
        } catch (IOException error) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, "Unable to read workbook file");
        }
    }

    private static String workbookFileName(String subjectId) {
        String base = subjectId == null ? ""
            : subjectId.trim().replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (base.isEmpty()) {
            base = "subject";
        }
        return "semantic-workbook-" + base + ".xlsx";
    }
}
