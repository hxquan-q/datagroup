package com.dati.semantic.server.controller;

import com.dati.base.RequestContext;
import com.dati.semantic.domain.model.SemanticPackage;
import com.dati.semantic.domain.model.SemanticPackageImport;
import com.dati.semantic.domain.service.SemanticPackageExportService;
import com.dati.semantic.domain.service.SemanticPackageImportService;
import com.dati.semantic.server.pojo.request.SemanticPackageRequest;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

@RestController
@RequiredArgsConstructor
public class SemanticPackageController {

    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final SemanticPackageExportService exports;
    private final SemanticPackageImportService imports;

    @Operation(summary = "Download the semantic assets of a data source as a semantic package (requires EDIT)")
    @GetMapping("/v1/data-sources/{id}/semantic-package")
    public ResponseEntity<SemanticPackage> exportSemanticPackage(@PathVariable String id) {
        SemanticPackage semanticPackage = exports.export(id);
        String fileName = safeFileName(semanticPackage.dataSource().name()) + "-semantic-"
            + FILE_DATE.format(semanticPackage.exportedAt().atZone(ZoneId.systemDefault())) + ".json";
        ContentDisposition disposition = StandardCharsets.US_ASCII.newEncoder().canEncode(fileName)
            ? ContentDisposition.attachment().filename(fileName).build()
            : ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
            .body(semanticPackage);
    }

    @Operation(summary = "Preview importing a semantic package into a new or an existing data source; writes nothing")
    @PostMapping("/v1/semantic-packages/preview")
    public SemanticPackageImport.Preview previewSemanticPackage(
            @Valid @RequestBody SemanticPackageRequest.Preview request) {
        return imports.preview(request.semanticPackage(), request.target());
    }

    @Operation(summary = "Apply a previewed semantic package import in one transaction")
    @PostMapping("/v1/semantic-packages/apply")
    public SemanticPackageImport.Applied applySemanticPackage(
            @Valid @RequestBody SemanticPackageRequest.Apply request) {
        return imports.apply(request.semanticPackage(), request.target(), request.token(),
            RequestContext.currentUserId());
    }

    /** Data source names may contain characters that file systems reject in a file name. */
    private static String safeFileName(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
    }
}
