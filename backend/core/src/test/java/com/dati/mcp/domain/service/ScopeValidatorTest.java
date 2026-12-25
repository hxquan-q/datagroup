package com.dati.mcp.domain.service;

import com.dati.db.analysis.TableRef;
import com.dati.mcp.domain.model.McpDataScopeAccessMode;
import com.dati.mcp.domain.model.McpDataScopeType;
import com.dati.mcp.domain.model.McpResolvedTable;
import com.dati.mcp.domain.model.McpServiceDataScope;
import com.dati.mcp.domain.model.ToolError;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.po.SubjectPO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ScopeValidator unit tests")
class ScopeValidatorTest {

    @Mock
    private SubjectDAO subjectDAO;

    @InjectMocks
    private ScopeValidator validator;

    private static final String DS_ID = "ds-1";

    private static McpServiceDataScope dataSourceScope(String dsId) {
        McpServiceDataScope s = new McpServiceDataScope();
        s.setScopeType(McpDataScopeType.DATA_SOURCE);
        s.setReferenceId(dsId);
        return s;
    }

    private static McpServiceDataScope dataSourceScopeWithSchemas(String dsId, String... schemas) {
        McpServiceDataScope s = dataSourceScope(dsId);
        s.setAccessMode(McpDataScopeAccessMode.SCHEMA_SCOPE);
        s.setAllowedSchemas(List.of(schemas));
        return s;
    }

    private static McpServiceDataScope subjectScope() {
        McpServiceDataScope s = new McpServiceDataScope();
        s.setScopeType(McpDataScopeType.SUBJECT);
        s.setReferenceId("sub-1");
        return s;
    }


    /** Calls the production entry point with the given default schema. */
    private void validate(List<McpServiceDataScope> scopeItems, String dsId,
                          Set<TableRef> referencedTables, Set<TableRef> createdTables,
                          String defaultSchema) {
        validator.validate(scopeItems, dsId, referencedTables, createdTables, defaultSchema);
    }

    private static SubjectPO subject() {
        SubjectPO po = new SubjectPO();
        po.setId("sub-1");
        po.setName("销售");
        return po;
    }

    @Test
    @DisplayName("Empty scopeItems → throws TOOL_SCOPE_VIOLATION")
    void shouldRejectEmptyScope() {
        assertThatThrownBy(() -> validator.validate(List.of(), DS_ID, Set.of(), Set.of(), null))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessage("No data scope configured")
            .extracting(e -> ((ToolExecuteException) e).getToolError())
            .isEqualTo(ToolError.SCOPE_VIOLATION);
    }

    @Test
    @DisplayName("Data source outside scope is rejected")
    void shouldRejectOutOfScopeDataSource() {
        assertThatThrownBy(() -> validator.validate(
            List.of(dataSourceScope("ds-other")), DS_ID, Set.of(), Set.of(), null))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessage("Data source ds-1 not in service scope")
            .extracting(e -> ((ToolExecuteException) e).getToolError())
            .isEqualTo(ToolError.SCOPE_VIOLATION);
    }

    @Test
    @DisplayName("DATA_SOURCE covers dsId → passes (no table-level check)")
    void shouldPassWhenDataSourceScopeCovers() {
        assertThatCode(() ->
            validate(List.of(dataSourceScope(DS_ID)), DS_ID, Set.of(), Set.of(), null))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SUBJECT covers dsId → passes (no table-level check)")
    void shouldPassWhenSubjectScopeCovers() {
        McpServiceDataScope scope = subjectScope();
        scope.setResolvedTables(List.of(new McpResolvedTable(DS_ID, "public", "users")));

        assertThatCode(() ->
            validate(List.of(scope), DS_ID, Set.of(), Set.of(), null))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Table outside scope → actionable table-level message")
    void shouldRejectTableNotInScopeWithActionableMessage() {

        assertThatThrownBy(() -> validator.validate(
            List.of(dataSourceScope(DS_ID)), DS_ID,
            Set.of(new TableRef("public", "orders")), Set.of(), "public"))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("Table public.orders is outside this service's data scope")
            .hasMessageContaining("list_tables_and_terms")
            .extracting(e -> ((ToolExecuteException) e).getToolError())
            .isEqualTo(ToolError.SCOPE_VIOLATION);
    }

    @Test
    @DisplayName("SQL without schema + defaultSchema set → resolved and matched against allowed tables")
    void shouldResolveSchemaUsingDefaultSchema() {
        McpServiceDataScope scope = dataSourceScope(DS_ID);
        scope.setResolvedTables(List.of(new McpResolvedTable(DS_ID, "public", "users")));

        assertThatCode(() ->
            validate(
                List.of(scope), DS_ID,
                Set.of(new TableRef(null, "users")), Set.of(), "public"))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SQL without schema + null defaultSchema → unresolvable, throws SCOPE_VIOLATION")
    void shouldRejectUnqualifiedTableWhenDefaultSchemaNull() {
        McpServiceDataScope scope = dataSourceScope(DS_ID);
        scope.setResolvedTables(List.of(new McpResolvedTable(DS_ID, "public", "users")));

        assertThatThrownBy(() ->
            validate(
                List.of(scope), DS_ID,
                Set.of(new TableRef(null, "users")), Set.of(), null))
            .isInstanceOf(ToolExecuteException.class)
            .extracting(e -> ((ToolExecuteException) e).getToolError())
            .isEqualTo(ToolError.SCOPE_VIOLATION);
    }

    @Test
    @DisplayName("validateDataSource passes when ds covered by DATA_SOURCE scope")
    void validateDataSourcePasses() {
        assertThatCode(() -> validator.validateDataSource(List.of(dataSourceScope("ds-1")), "ds-1"))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("validateDataSource passes when ds covered via SUBJECT scope tables")
    void validateDataSourcePassesViaSubjectTables() {
        McpServiceDataScope scope = subjectScope();
        scope.setResolvedTables(List.of(new McpResolvedTable(DS_ID, "public", "users")));

        assertThatCode(() -> validator.validateDataSource(List.of(scope), DS_ID))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("validateDataSource rejects ds outside scope")
    void validateDataSourceRejects() {
        assertThatThrownBy(() -> validator.validateDataSource(List.of(dataSourceScope("ds-other")), DS_ID))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    @Test
    @DisplayName("validateDataSource rejects empty scope")
    void validateDataSourceRejectsEmptyScope() {
        assertThatThrownBy(() -> validator.validateDataSource(List.of(), DS_ID))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    @Test
    @DisplayName("resolveSubjectInScope returns subjectId matching name")
    void resolveSubjectInScopeMatches() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subject()));

        String subjectId = validator.resolveSubjectInScope(List.of(subjectScope()), "销售");

        assertThat(subjectId).isEqualTo("sub-1");
    }

    @Test
    @DisplayName("resolveSubjectInScope takes the first match in scope order")
    void resolveSubjectInScopeFirstMatchWins() {
        McpServiceDataScope first = subjectScope();
        McpServiceDataScope second = new McpServiceDataScope();
        second.setScopeType(McpDataScopeType.SUBJECT);
        second.setReferenceId("sub-2");
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subject()));

        String subjectId = validator.resolveSubjectInScope(List.of(first, second), "销售");

        assertThat(subjectId).isEqualTo("sub-1");
    }

    @Test
    @DisplayName("resolveSubjectInScope rejects subject not in scope")
    void resolveSubjectInScopeRejects() {
        when(subjectDAO.findById("sub-1")).thenReturn(Optional.of(subject()));

        assertThatThrownBy(() -> validator.resolveSubjectInScope(List.of(subjectScope()), "财务"))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessage("Subject 财务 not in service scope")
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    // ============ SCHEMA_SCOPE ============

    @Test
    @DisplayName("SCHEMA_SCOPE allows referenced table in authorized schema without import")
    void schemaScopeReferencedTableInSchema_shouldPass() {
        assertThatCode(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(new TableRef("sandbox", "orders")), Set.of(),
            "public"))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SCHEMA_SCOPE rejects referenced table outside authorized schema")
    void schemaScopeReferencedTableOutsideSchema_shouldReject() {

        assertThatThrownBy(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(new TableRef("public", "orders")), Set.of(),
            "public"))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    @Test
    @DisplayName("SCHEMA_SCOPE combines with frozen subject tables outside authorized schemas")
    void schemaScopeCombinesWithFrozenSubjectTables() {
        McpServiceDataScope subject = subjectScope();
        subject.setResolvedTables(List.of(new McpResolvedTable(DS_ID, "public", "users")));

        assertThatCode(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox"), subject), DS_ID,
            Set.of(new TableRef(null, "users")), Set.of(),
            "public"))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SCHEMA_SCOPE allows created table in authorized schema")
    void schemaScopeCreatedTable_shouldPass() {
        assertThatCode(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(), Set.of(new TableRef("sandbox", "tmp")),
            "public"))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SCHEMA_SCOPE rejects created table outside authorized schema")
    void schemaScopeCreatedTableOutsideSchema_shouldReject() {
        assertThatThrownBy(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(), Set.of(new TableRef("public", "tmp")),
            "public"))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    @Test
    @DisplayName("IMPORTED_TABLES rejects CREATE TABLE without schema scope")
    void importedTablesCreatedTable_shouldReject() {
        assertThatThrownBy(() -> validate(
            List.of(dataSourceScope(DS_ID)), DS_ID,
            Set.of(), Set.of(new TableRef("public", "tmp")),
            "public"))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    @Test
    @DisplayName("SCHEMA_SCOPE resolves unqualified created table using default schema")
    void schemaScopeCreatedTableWithoutSchema_shouldUseDefaultSchema() {
        assertThatCode(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(), Set.of(TableRef.of("tmp")),
            "sandbox"))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SCHEMA_SCOPE rejects unqualified created table when default schema is null")
    void schemaScopeCreatedTableWithoutSchemaAndDefaultSchema_shouldReject() {
        assertThatThrownBy(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(), Set.of(TableRef.of("tmp")),
            null))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    @Test
    @DisplayName("SCHEMA_SCOPE rejects unqualified created table when default schema is not in schema scope")
    void schemaScopeCreatedTableDefaultSchemaNotInScope_shouldReject() {
        assertThatThrownBy(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(), Set.of(TableRef.of("tmp")),
            "public"))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    @Test
    @DisplayName("System schemas are allowed when explicitly in schema scope")
    void systemSchemaExplicitlyInSchemaScope_shouldPass() {
        assertThatCode(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "information_schema")), DS_ID,
            Set.of(new TableRef("information_schema", "tables")), Set.of(),
            null))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("IMPORTED_TABLES allows imported system schema tables")
    void importedSystemSchemaTable_shouldPass() {
        McpServiceDataScope scope = dataSourceScope(DS_ID);
        scope.setResolvedTables(List.of(new McpResolvedTable(DS_ID, "information_schema", "tables")));

        assertThatCode(() -> validate(
            List.of(scope), DS_ID,
            Set.of(new TableRef("information_schema", "tables")), Set.of(), null))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SCHEMA_SCOPE allows created table in explicitly listed system schema")
    void systemSchemaCreatedTable_shouldPassWhenInSchemaScope() {
        assertThatCode(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "information_schema")), DS_ID,
            Set.of(), Set.of(new TableRef("information_schema", "tmp")),
            null))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SCHEMA_SCOPE allows same-call CREATE and INSERT on authorized schema")
    void schemaScopeSameCallCreateAndInsert_shouldPass() {
        TableRef ref = new TableRef("sandbox", "tmp");

        assertThatCode(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(ref), Set.of(ref),
            "public"))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("SCHEMA_SCOPE still rejects references outside authorized schema in same call")
    void schemaScopeSameCallOutsideReference_shouldReject() {

        assertThatThrownBy(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(new TableRef("public", "sensitive")),
            Set.of(new TableRef("sandbox", "tmp")),
            "public"))
            .isInstanceOf(ToolExecuteException.class)
            .satisfies(e -> assertThat(((ToolExecuteException) e).getToolError())
                .isEqualTo(ToolError.SCOPE_VIOLATION));
    }

    @Test
    @DisplayName("validate honors schema scope for referenced tables")
    void validateHonorsSchemaScope() {
        assertThatCode(() -> validate(
            List.of(dataSourceScopeWithSchemas(DS_ID, "sandbox")), DS_ID,
            Set.of(new TableRef("sandbox", "orders")), Set.of(),
            "public"))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("subject scope uses frozen resolved tables instead of live subject membership")
    void subjectScopeUsesFrozenResolvedTables() {
        McpServiceDataScope scope = subjectScope();
        scope.setResolvedTables(List.of(new McpResolvedTable(DS_ID, "public", "frozen_table")));

        assertThatCode(() -> validator.validate(List.of(scope), DS_ID,
            Set.of(new TableRef("public", "frozen_table")), Set.of(), "public"))
            .doesNotThrowAnyException();

        assertThatThrownBy(() -> validator.validate(List.of(scope), DS_ID,
            Set.of(new TableRef("public", "new_live_table")), Set.of(), "public"))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("data scope");
    }

    @Test
    @DisplayName("imported data source scope uses frozen resolved tables")
    void importedDataSourceScopeUsesFrozenResolvedTables() {
        McpServiceDataScope scope = dataSourceScope(DS_ID);
        scope.setResolvedTables(List.of(new McpResolvedTable(DS_ID, "public", "orders")));

        assertThatCode(() -> validator.validate(List.of(scope), DS_ID,
            Set.of(new TableRef("public", "orders")), Set.of(), "public"))
            .doesNotThrowAnyException();

        assertThatThrownBy(() -> validator.validate(List.of(scope), DS_ID,
            Set.of(new TableRef("public", "customers")), Set.of(), "public"))
            .isInstanceOf(ToolExecuteException.class);
    }

    @Test
    @DisplayName("schema-qualified reference is rejected when the frozen table has no schema")
    void rejectsSchemaQualifiedReferenceAgainstFrozenTableWithoutSchema() {
        McpServiceDataScope scope = dataSourceScope(DS_ID);
        scope.setResolvedTables(List.of(new McpResolvedTable(DS_ID, null, "orders")));

        assertThatThrownBy(() -> validator.validate(List.of(scope), DS_ID,
            Set.of(new TableRef("other_db", "orders")), Set.of(), "public"))
            .isInstanceOf(ToolExecuteException.class)
            .hasMessageContaining("Table other_db.orders is outside this service's data scope")
            .extracting(e -> ((ToolExecuteException) e).getToolError())
            .isEqualTo(ToolError.SCOPE_VIOLATION);
    }

}
