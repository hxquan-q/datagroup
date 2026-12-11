package com.dati.semantic.domain.model;

import com.dati.base.exception.ErrorCode;
import com.dati.mcp.domain.model.McpServiceStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Locale;

/** Target, outcome and report types of importing a {@link SemanticPackage}. */
public final class SemanticPackageImport {

    private SemanticPackageImport() {
    }

    public enum Mode { NEW, EXISTING }

    /** Report categories in the order assets are written. */
    public enum Category {
        TABLES, COLUMNS, COLUMN_VALUES, SUBJECTS, TERMS, RELATIONS, CONCEPTS, CONCEPT_RELATIONS, METRICS,
        VALIDATION_CASES, MCP_SERVICES;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Why an object of the package is not imported; the message comes from the localized error template. */
    public enum SkipReason {
        TABLE_MISSING_IN_TARGET(ErrorCode.SM_PACKAGE_TABLE_MISSING),
        COLUMN_MISSING_IN_TARGET(ErrorCode.SM_PACKAGE_COLUMN_MISSING),
        DEPENDS_ON_SKIPPED(ErrorCode.SM_PACKAGE_DEPENDS_ON_SKIPPED),
        AMBIGUOUS_MATCH(ErrorCode.SM_PACKAGE_AMBIGUOUS_MATCH),
        MCP_CODE_TAKEN(ErrorCode.SM_PACKAGE_MCP_CODE_TAKEN),
        NOT_PERMITTED(ErrorCode.SM_PACKAGE_NOT_PERMITTED);

        private final ErrorCode message;

        SkipReason(ErrorCode message) {
            this.message = message;
        }

        public ErrorCode message() {
            return message;
        }
    }

    /** Advice about an import that still proceeds. */
    public enum WarningCode {
        CUSTOM_TOOL_SQL_UNCHECKED(ErrorCode.SM_PACKAGE_CUSTOM_TOOL_SQL_UNCHECKED),
        DATA_SOURCE_TYPE_MISMATCH(ErrorCode.SM_PACKAGE_TYPE_MISMATCH),
        MCP_SERVICES_STAY_DRAFT(ErrorCode.SM_PACKAGE_MCP_DRAFT),
        MCP_CALL_TIMEOUT_KEPT(ErrorCode.SM_PACKAGE_MCP_CALL_TIMEOUT_KEPT),
        MCP_SCOPE_KEPT(ErrorCode.SM_PACKAGE_MCP_SCOPE_KEPT);

        private final ErrorCode message;

        WarningCode(ErrorCode message) {
            this.message = message;
        }

        public ErrorCode message() {
            return message;
        }
    }

    /** Connection of a data source the import creates; the password is used to connect and then stored encrypted. */
    @Schema(name = "SemanticPackageConnection")
    public record Connection(String name, String description, String jdbcUrl, String username,
                             @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) String password) {
        @Override
        public String toString() {
            return "Connection[name=" + name + ", username=" + username + "]";
        }
    }

    /** Where a package goes: a new data source with {@code connection}, or the existing {@code dataSourceId}. */
    @Schema(name = "SemanticPackageTarget")
    public record Target(Mode mode, @Schema(nullable = true) String dataSourceId,
                         @Schema(nullable = true) Connection connection) {
    }

    @Schema(name = "SemanticPackageTargetSummary")
    public record TargetSummary(Mode mode, @Schema(nullable = true) String dataSourceId, String name) {
    }

    /** Objects of one category by outcome; {@code skipped} equals the number of skipped entries of the category. */
    @Schema(name = "SemanticPackageCategory")
    public record CategoryCount(String key, int created, int updated, int unchanged, int skipped) {
    }

    @Schema(name = "SemanticPackageSkippedItem")
    public record SkippedItem(String category, String key, String reasonCode, String reason) {
    }

    @Schema(name = "SemanticPackageWarning")
    public record Warning(String code, String message) {
    }

    @Schema(name = "SemanticPackagePreview")
    public record Preview(String token, TargetSummary target, List<CategoryCount> categories,
                          List<SkippedItem> skipped, List<Warning> warnings) {
    }

    @Schema(name = "SemanticPackageAppliedService")
    public record AppliedService(String id, String code, String name, McpServiceStatus status) {
    }

    @Schema(name = "SemanticPackageApplied")
    public record Applied(String dataSourceId, List<CategoryCount> categories, List<SkippedItem> skipped,
                          List<AppliedService> mcpServices) {
    }
}
