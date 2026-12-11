package com.dati.semantic.server.pojo.request;

import com.dati.semantic.domain.model.SemanticPackage;
import com.dati.semantic.domain.model.SemanticPackageImport;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public final class SemanticPackageRequest {
    private SemanticPackageRequest() {
    }

    @Schema(name = "SemanticPackagePreviewRequest")
    public record Preview(@JsonProperty("package") @NotNull SemanticPackage semanticPackage,
                          @NotNull SemanticPackageImport.Target target) {
    }

    @Schema(name = "SemanticPackageApplyRequest")
    public record Apply(@JsonProperty("package") @NotNull SemanticPackage semanticPackage,
                        @NotNull SemanticPackageImport.Target target,
                        @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String token) {
    }
}
