package com.dati.semantic.server.controller;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.semantic.domain.service.SemanticAssistantService;
import com.dati.semantic.domain.service.SemanticAssistantService.DictionaryPreview;
import com.dati.semantic.domain.service.SemanticAssistantService.DraftItem;
import com.dati.semantic.domain.service.SemanticAssistantService.UnmatchedRow;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Semantic configuration assistant endpoints. Preview is read-only: it turns the
 * subject schema plus an optional xlsx field dictionary into reviewable draft items.
 * Apply persists one user-confirmed item through the existing domain services.
 */
@RestController
@RequestMapping("/v1/subjects/{subjectId}/semantic-assistant")
public class SemanticAssistantController {

    public record PreviewRequest(String dictionary_base64, String instructions) {
    }

    public record PreviewResponse(List<DraftItem> items, List<UnmatchedRow> unmatched_rows, boolean llm_configured) {
    }

    public record ApplyRequest(String type, Map<String, Object> target, String field,
                               String suggested_value) {
    }

    public record ApplyResponse(String result) {
    }

    private static final MediaType XLSX_MEDIA_TYPE =
        MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final SemanticAssistantService assistantService;

    public SemanticAssistantController(SemanticAssistantService assistantService) {
        this.assistantService = assistantService;
    }

    @Operation(summary = "Download the blank xlsx field dictionary template")
    @GetMapping("/dictionary-template")
    public ResponseEntity<byte[]> dictionaryTemplate(@PathVariable String subjectId) {
        byte[] template = assistantService.dictionaryTemplate(subjectId);
        return ResponseEntity.ok()
            .contentType(XLSX_MEDIA_TYPE)
            .header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename("field-dictionary-template.xlsx").build().toString())
            .contentLength(template.length)
            .body(template);
    }

    @PostMapping("/preview")
    public PreviewResponse preview(@PathVariable String subjectId, @RequestBody PreviewRequest request) {
        byte[] xlsx = null;
        if (request.dictionary_base64() != null && !request.dictionary_base64().isBlank()) {
            try {
                xlsx = Base64.getDecoder().decode(request.dictionary_base64());
            } catch (IllegalArgumentException e) {
                throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "dictionary is not valid base64");
            }
        }
        DictionaryPreview preview = assistantService.preview(subjectId, xlsx, request.instructions());
        return new PreviewResponse(preview.items(), preview.unmatchedRows(), true);
    }

    @PostMapping("/apply-item")
    public ApplyResponse applyItem(@PathVariable String subjectId, @RequestBody ApplyRequest request) {
        if (request.type() == null || request.suggested_value() == null) {
            throw new DatiException(ErrorCode.SM_ASSISTANT_INVALID_DRAFT, "type and suggested_value are required");
        }
        DraftItem item = new DraftItem(request.type(), null, request.target(), request.field(),
            null, request.suggested_value(), null, null, null, List.of());
        return new ApplyResponse(assistantService.applyItem(subjectId, item));
    }
}
