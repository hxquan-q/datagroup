package com.dati.semantic.server.pojo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Preview response for an uploaded semantic workbook. Field names follow the frontend protocol in
 * frontend/src/api/semantic-workbook.ts through the API's SNAKE_CASE JSON naming.
 */
@Schema(name = "SemanticWorkbookPreview")
public record SemanticWorkbookPreview(String previewToken, List<RowPreview> rows, List<String> warnings,
                                      List<NewMetricRequest> newMetricRequests) {

    public SemanticWorkbookPreview {
        rows = rows == null ? List.of() : List.copyOf(rows);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        newMetricRequests = newMetricRequests == null ? List.of() : List.copyOf(newMetricRequests);
    }

    @Schema(name = "SemanticWorkbookPreviewRow")
    public record RowPreview(String sheet, int rowNumber, String objectName, String action,
                             @Schema(nullable = true) String field,
                             @Schema(nullable = true) String oldValue,
                             @Schema(nullable = true) String newValue,
                             @Schema(nullable = true) String reason) {
    }

    @Schema(name = "SemanticWorkbookNewMetricRequest")
    public record NewMetricRequest(String code, String name,
                                   @Schema(nullable = true) String description) {
    }
}
