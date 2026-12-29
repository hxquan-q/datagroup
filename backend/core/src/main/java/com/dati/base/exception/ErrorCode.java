package com.dati.base.exception;

import lombok.Getter;


@Getter
public enum ErrorCode {

    // ── Generic ──────────────────────────────────────────

    INVALID_PARAMETER("CM001", 400, "Request parameter error: {0}"),
    NOT_FOUND("CM002", 404, "Resource not found"),
    INTERNAL_ERROR("CM003", 500, "Internal server error"),
    METHOD_NOT_ALLOWED("CM004", 405, "Method not allowed: {0}"),
    JSON_CONVERSION_FAILED("CM005", 500, "JSON conversion failed"),

    // ── DataSource module (DS) ───────────────────────────

    DS_CONNECTION_FAILED("DS001", 400, "Database connection failed: {0}"),
    DS_NOT_FOUND("DS002", 404, "Data source not found: {0}"),
    DS_SQL_ERROR("DS003", 400, "SQL execution error: {0}"),
    DS_SYNC_FAILED("DS004", 500, "Failed to sync metadata for data source: {0}"),
    DS_UNSUPPORTED_TYPE("DS005", 400, "Unsupported database type: {0}"),
    DS_SCHEMA_DETECTION_FAILED("DS006", 400, "Database connected, but no usable default schema/database was found. Check the JDBC URL's currentSchema/search_path or database name, and ensure the target schema exists."),
    DS_TABLE_NOT_FOUND("DS007", 404, "Table not found: {0}"),
    DS_COLUMN_NOT_FOUND("DS008", 404, "Column not found: {0}"),
    DS_INVALID_JDBC_URL("DS009", 400, "Invalid JDBC URL: {0}. Expected a URL like {1}."),
    DS_JDBC_TYPE_MISMATCH("DS010", 400, "The JDBC URL does not match the selected database type {0}. Expected a URL starting with {1}, but got: {2}"),
    DS_HOST_UNRESOLVED("DS011", 400, "Host {0} cannot be resolved. Check the database host name."),
    DS_CONNECT_REFUSED("DS012", 400, "Connection to {0}:{1} was refused. Check that the database is running and the port is correct."),
    DS_CONNECT_TIMEOUT("DS013", 400, "Connection to {0}:{1} timed out. Check the host, port and network."),
    DS_AUTH_FAILED("DS014", 400, "Authentication failed for user {0}. Check the username and password."),
    DS_DATABASE_NOT_FOUND("DS015", 400, "Database {0} does not exist on {1}:{2}."),
    DS_ACCESS_DENIED("DS016", 400, "User {0} cannot access database {1}."),
    DS_TLS_FAILED("DS017", 400, "TLS negotiation with {0}:{1} failed. Check the server's SSL configuration."),
    DS_DRIVER_MISSING("DS018", 400, "No JDBC driver accepts this URL. Select the database type that matches the URL prefix."),
    DS_DATABASE_NOT_SPECIFIED("DS019", 400, "The JDBC URL does not contain a database name. Add the database to the URL, e.g. {0}"),
    DS_PASSWORD_REQUIRED_FOR_TEST("DS020", 400, "The connection details differ from the saved data source. Enter the password to test the new connection."),
    DS_PASSWORD_REQUIRED_FOR_UPDATE("DS021", 400, "The connection details changed. Re-enter the password to save the new connection."),
    DS_SESSION_FAILED("DS022", 400, "The server accepted the TCP connection but the JDBC session failed. Check the proxy, SSL and driver settings."),
    DS_DESCRIBE_TIMEOUT("DS023", 504, "Connected to {0}, but reading the table structure took longer than {1} seconds. The database or the network to it responds too slowly; try again later."),
    DS_CONNECTION_PARAMETER_NOT_ALLOWED("DS024", 400, "The JDBC URL contains a disallowed connection parameter: {0}"),

    // ── Semantic module (SM) ─────────────────────────────

    SM_SUBJECT_NOT_FOUND("SM001", 404, "Subject not found: {0}"),
    SM_TERM_NOT_FOUND("SM002", 404, "Term not found: {0}"),
    SM_TABLE_NOT_IN_SUBJECT("SM003", 400, "Table {0} does not belong to subject {1}"),
    SM_TERM_RELATION_INVALID("SM004", 400, "Invalid term relation: {0}"),
    SM_TABLE_ALREADY_ASSOCIATED("SM005", 400, "Table {0} is already associated with subject {1}"),
    SM_ASSOCIATION_NOT_FOUND("SM006", 404, "Association between subject {0} and table {1} not found"),
    SM_METRIC_NOT_FOUND("SM007", 404, "Metric not found: {0}"),
    SM_METRIC_CODE_EXISTS("SM008", 409, "Metric code already exists in this subject: {0}"),
    SM_METRIC_CODE_INVALID("SM009", 400, "Metric code must be 1-128 chars, lowercase letters, digits and underscores only, starting with a letter"),
    SM_RELATION_EXISTS("SM010", 409, "Table relation already exists for the same fact and dimension columns"),
    SM_ASSISTANT_LLM_FAILED("SM011", 502, "Assistant model request failed"),
    SM_ASSISTANT_NOT_CONFIGURED("SM012", 400, "Assistant is not configured: set the model API key first"),
    SM_ASSISTANT_INVALID_DRAFT("SM013", 400, "Invalid assistant draft item: {0}"),
    SM_ASSISTANT_CONFLICT("SM014", 409, "Assistant conversation or proposal has changed"),
    SM_GITOPS_INVALID_DOCUMENT("SM015", 400, "Invalid GitOps YAML document. Check the YAML syntax and the entries in the metrics, terms, or relations lists."),
    SM_GITOPS_AMBIGUOUS_KEY("SM016", 409, "GitOps import key is ambiguous in this subject: {0}"),
    SM_FIRST_PASS_DIALECT_UNSUPPORTED("SM017", 400, "First-pass deduplication requires MySQL 8+ or Doris"),
    SM_CONCEPT_NOT_FOUND("SM018", 404, "Concept not found: {0}"),
    SM_CONCEPT_CODE_EXISTS("SM019", 409, "Concept code already exists in this subject: {0}"),
    SM_CONCEPT_COLUMN_INVALID("SM020", 400, "Column does not exist in the concept's mapped table: {0}"),
    SM_CONCEPT_RELATION_NOT_FOUND("SM021", 404, "Concept relation not found: {0}"),
    SM_CONCEPT_RELATION_INVALID("SM022", 400, "The table relation must connect the mapped tables of both concepts in this subject"),
    SM_CONCEPT_TABLE_IN_USE("SM023", 409, "Remove this concept's relations before changing its mapped table"),
    SM_TABLE_RELATION_IN_USE("SM024", 409, "Remove these concept relations before deleting the table relation: {0}"),
    SM_ONTOLOGY_MAPPING_INVALID("SM025", 409, "{0}: mapped table, primary key column, or display column is missing"),
    SM_ONTOLOGY_RELATION_INVALID("SM026", 409, "{0}: the table relation no longer connects valid concept mappings"),
    SM_ONTOLOGY_CARDINALITY_UNKNOWN("SM027", 409, "{0}: the physical join direction cannot be verified"),
    SM_ONTOLOGY_CARDINALITY_CONFLICT("SM028", 409, "{0}: concept cardinality conflicts with the physical join ({1})"),
    SM_ONTOLOGY_METRIC_FACT_MISMATCH("SM029", 409, "{0}: the owning concept does not map to the metric fact table"),
    SM_ONTOLOGY_DIMENSION_UNMAPPED("SM030", 409, "{0}: no concept maps dimension {1}"),
    SM_ONTOLOGY_TEMPLATE_NOT_FOUND("SM031", 404, "Ontology template not found: {0}"),
    SM_ONTOLOGY_IMPORT_INVALID("SM032", 400, "Invalid ontology template import selection: {0}"),
    SM_METRIC_TABLE_OUT_OF_SCOPE("SM033", 409, "{0}: table {1} is outside the subject scope"),
    SM_METRIC_TABLE_AMBIGUOUS("SM034", 409, "{0}: table {1} is ambiguous; specify its schema"),
    SM_METRIC_COLUMN_MISSING("SM035", 409, "{0}: column {2} is missing from the imported metadata for {1}"),
    SM_FIRST_PASS_DEFINITION_INVALID("SM036", 409, "{0}: invalid first-pass deduplication column configuration"),
    SM_DBT_PREVIEW_STALE("SM037", 409, "The dbt import preview is out of date. Preview again before applying."),
    SM_METRIC_PERMISSION_BINDING_INVALID("SM038", 409,
        "{0}: row-permission dimension {1} needs a fact-table column or one confirmed join that does not duplicate fact rows"),
    SM_PACKAGE_INVALID("SM039", 400, "Invalid semantic package: {0}"),
    SM_PACKAGE_FORMAT_UNSUPPORTED("SM040", 400, "The file is not a semantic package (format: {0})"),
    SM_PACKAGE_VERSION_UNSUPPORTED("SM041", 400, "Semantic package version {0} is newer than this platform supports (up to {1})"),
    SM_PACKAGE_PREVIEW_STALE("SM042", 409, "The target changed after the semantic package preview. Preview again before applying."),
    SM_PACKAGE_TABLE_MISSING("SM043", 409, "Table {0} does not exist in the target database"),
    SM_PACKAGE_COLUMN_MISSING("SM044", 409, "Column {0} does not exist in table {1} of the target"),
    SM_PACKAGE_DEPENDS_ON_SKIPPED("SM045", 409, "Depends on {0}, which is not imported"),
    SM_PACKAGE_AMBIGUOUS_MATCH("SM046", 409, "More than one object matches {0} in the package or the target"),
    SM_PACKAGE_MCP_CODE_TAKEN("SM047", 409, "MCP service code {0} belongs to a service you cannot edit or that uses data outside the target data source"),
    SM_PACKAGE_NOT_PERMITTED("SM048", 403, "No permission to change {0} in the target"),
    SM_PACKAGE_CUSTOM_TOOL_SQL_UNCHECKED("SM049", 409, "Custom tool SQL is imported as written and may still reference skipped tables: {0}"),
    SM_PACKAGE_TYPE_MISMATCH("SM050", 409, "The package was exported from a {0} data source but the target is {1}; review SQL in metrics and tools"),
    SM_PACKAGE_MCP_DRAFT("SM051", 409, "Imported MCP service changes are saved as drafts; published services keep serving their published version until someone publishes the draft in the target"),
    SM_PACKAGE_MCP_CALL_TIMEOUT_KEPT("SM052", 409, "MCP service {0} keeps its current call timeout: the timeout applies to live calls at once, so imports never change it. Adjust it in the access control of the service if needed."),
    SM_PACKAGE_MCP_SCOPE_KEPT("SM053", 409, "MCP service {0} keeps its existing scope {1}: imports never change the access mode or allowed schemas of an existing scope"),
    SM_DANGLING_RELATION("SM054", 409, "Table relation {0}.{1} → {2}.{3} references a table or column outside the subject"),
    SM_VALIDATION_METRIC_MISSING("SM055", 409, "Validation case {0}: its metric is no longer in the subject"),
    SM_VALIDATION_BASELINE_MISSING("SM056", 409, "Validation case {0}: its baseline metric is no longer in the subject"),
    SM_VALIDATION_NOT_RUN("SM057", 409, "Validation case {0} has not run"),
    SM_VALIDATION_NOT_PASSING("SM058", 409, "Validation case {0}: the latest run did not pass"),
    SM_VALIDATION_METRIC_CHANGED("SM059", 409, "Validation case {0}: the metric changed after its latest run"),
    SM_VALIDATION_BASELINE_CHANGED("SM060", 409, "Validation case {0}: the baseline metric changed after its latest run"),
    SM_VALIDATION_RELATIONS_CHANGED("SM061", 409, "Validation case {0}: table relations changed after its latest run"),
    SM_ASSISTANT_TIMEOUT("SM062", 504, "The assistant reached the time limit for this turn and was stopped. Narrow the question and try again."),

    FIELD_REQUIRED("VAL002", 400, "Field {0} is required"),

    // ── MCP module (MS) ──────────────────────────────────

    MS_SERVICE_NOT_FOUND("MS001", 404, "MCP service not found: {0}"),
    MS_TOOL_NOT_FOUND("MS002", 404, "MCP tool not found: {0}"),
    MS_TOOL_NAME_EXISTS("MS003", 409, "Tool name already exists in this service: {0}"),
    MS_TOOL_NAME_INVALID("MS004", 400, "Tool name must be 1-128 chars, allowed: A-Z, a-z, 0-9, _, -, ."),

    MS_PROMPT_NOT_FOUND("MS005", 404, "MCP prompt not found: {0}"),
    MS_PROMPT_NAME_EXISTS("MS006", 409, "Prompt name already exists in this service: {0}"),
    MS_PROMPT_ARG_MISMATCH("MS007", 400, "Prompt parameter mismatch: {0}"),
    MS_TEMPLATE_SYNTAX_ERROR("MS008", 400, "Template syntax error in {0}: {1}"),
    MS_TOOL_ARG_MISMATCH("MS009", 400, "Tool parameter mismatch: {0}"),
    MS_SERVICE_CODE_EXISTS("MS010", 409, "Service code already exists: {0}"),
    MS_SERVICE_CODE_INVALID("MS011", 400, "Service code must be 1-64 chars, lowercase letters, digits, hyphens and underscores only"),
    MS_SERVICE_CODE_REQUIRED("MS012", 400, "Service code is required"),
    MS_SQL_POLICY_VIOLATION("MS013", 403, "SQL operation not allowed by policy: {0}"),
    MS_SCOPE_ERROR("MS014", 400, "Data source or table not in scope: {0}"),
    MS_TOOL_DISABLED("MS015", 400, "Tool is disabled: {0}"),
    MS_SERVICE_STATUS_INVALID("MS016", 409, "Invalid status transition for MCP service: {0}"),
    MS_SERVICE_VERSION_NOT_FOUND("MS017", 404, "MCP service version not found: {0}"),
    MS_SERVICE_DATA_SCOPE_REQUIRED("MS018", 400, "Data scope is required when creating MCP service"),
    MS_SERVICE_DATA_SCOPE_EMPTY("MS019", 400, "Data scope is empty, cannot publish MCP service: {0}"),
    MS_TEMPLATE_QUOTED_VAR("MS020", 400, "Template variable(s) {0} are inside string literals; strings are auto-quoted, remove the surrounding quotes"),
    MS_SERVICE_VALIDATION_FAILED("MS021", 409, "Subject publish checks failed: {0}"),
    MS_LLM_NOT_CONFIGURED("MS022", 503, "Playground LLM is not configured"),
    MS_LLM_REQUEST_FAILED("MS023", 502, "LLM request failed"),
    MS_SERVICE_NOT_PUBLISHED("MS025", 409, "MCP service has no published version"),
    MS_SERVICE_VERSION_CONFLICT("MS026", 409, "The active MCP service version changed. Refresh the service and retry."),
    MS_SERVICE_VERSION_AMBIGUOUS("MS027", 409, "Multiple snapshots have version {0}. Select the exact snapshot ID from the service history."),
    MS_IP_ALLOWLIST_INVALID("MS028", 400, "IP allowlist entry must be an IPv4 or IPv6 address or CIDR block: {0}"),
    MS_CALL_TIMEOUT_INVALID("MS029", 400, "Call timeout must be between {0} and {1} seconds"),
    MS_QUERY_PERMISSION_DENIED("MS030", 403, "Your data permissions do not allow this query: {0}"),

    // ── Authentication module (AUTH) ──────────────────────

    AUTH_LOGIN_FAILED("AUTH001", 401, "Authentication failed: invalid credentials"),
    AUTH_TOKEN_INVALID("AUTH002", 401, "Token invalid or expired"),
    AUTH_TYPE_UNSUPPORTED("AUTH004", 400, "Unsupported authentication type: {0}"),
    AUTH_KEY_FORBIDDEN("AUTH005", 403, "Cannot operate on API key of another user"),
    AUTH_KEY_INVALID_EXPIRY("AUTH006", 400, "expiresInDays must be one of 7/30/90/180/365"),
    AUTH_KEY_OWNER_INVALID("AUTH008", 403, "API keys can only be created for registered user accounts"),
    AUTH_TOKEN_REQUIRED("AUTH009", 401, "Authentication token is required"),
    AUTH_PASSWORD_CHANGE_REQUIRED("AUTH010", 403, "Change your password before using this feature"),
    AUTH_CURRENT_PASSWORD_INCORRECT("AUTH011", 400, "Current password is incorrect"),
    AUTH_ADMIN_ACCOUNT_PROTECTED("AUTH012", 409,
        "Cannot disable yourself, change your own role, or leave no active administrator"),
    AUTH_IMPORT_INVALID("AUTH013", 409, "The import file has errors in {0} row(s); no accounts were created"),

    // ── Permission module (PM) ───────────────────────────

    PERMISSION_DENIED("PM001", 403, "No permission to access this resource"),
    ATTRIBUTE_INVALID("PM004", 400, "Invalid attribute: {0}"),
    ATTRIBUTE_DUPLICATE("PM005", 409, "Attribute key already exists: {0}"),
    ATTRIBUTE_IN_USE("PM006", 409, "Attribute is referenced by {0} row policies"),
    ROW_POLICY_INVALID("PM007", 400, "Invalid row policy predicate: {0}"),
    ROW_POLICY_TABLE_INVALID("PM008", 400, "Row policy target is not an imported table: {0}"),
    ROW_POLICY_NOT_FOUND("PM009", 404, "Row policy not found: {0}"),
    ATTRIBUTE_NOT_FOUND("PM010", 404, "Attribute not found: {0}"),
    ATTRIBUTE_USER_NOT_FOUND("PM011", 404, "User not found: {0}"),
    ROW_POLICY_UNSUPPORTED_DIALECT("PM012", 400, "Row policies are not supported for data source type: {0}");

    private final String code;
    private final int status;
    private final String template;

    ErrorCode(String code, int status, String template) {
        this.code = code;
        this.status = status;
        this.template = template;
    }
}
