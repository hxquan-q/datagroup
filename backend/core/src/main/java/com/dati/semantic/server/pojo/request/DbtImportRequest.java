package com.dati.semantic.server.pojo.request;

import com.dati.semantic.domain.service.DbtImportService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class DbtImportRequest {
    private DbtImportRequest() {}

    @Schema(name = "DbtImportPreviewRequest")
    public record Preview(@NotBlank @Size(max = DbtImportService.MAX_YAML_LENGTH) String yaml) {}

    public record Apply(@NotBlank @Size(max = DbtImportService.MAX_YAML_LENGTH) String yaml,
                        @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String token,
                        @NotEmpty @Size(max = DbtImportService.MAX_SELECTION)
                        List<@NotBlank @Size(max = 400) String> selectedIds) {}
}
