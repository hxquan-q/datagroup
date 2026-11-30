package com.dati.semantic.server.controller;

import com.dati.semantic.domain.service.DbtImportService;
import com.dati.semantic.server.pojo.request.DbtImportRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/subjects/{subjectId}/metrics/dbt-import")
public class DbtImportController {
    private final DbtImportService imports;

    @PostMapping("/preview")
    public DbtImportService.Preview preview(@PathVariable String subjectId, @Valid @RequestBody DbtImportRequest.Preview request) {
        return imports.preview(subjectId, request.yaml());
    }

    @PostMapping("/apply")
    public DbtImportService.Applied apply(@PathVariable String subjectId, @Valid @RequestBody DbtImportRequest.Apply request) {
        return imports.apply(subjectId, request.yaml(), request.token(), request.selectedIds());
    }
}
