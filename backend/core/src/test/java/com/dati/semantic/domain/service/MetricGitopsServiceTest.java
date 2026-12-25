package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.repository.dao.MetricDAO;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.repository.po.TermPO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.MetricPO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("MetricGitopsService unit tests")
class MetricGitopsServiceTest {

    @Mock
    private MetricService metricService;

    @Mock
    private MetricDAO metricDAO;

    @Mock
    private TermService termService;

    @Mock
    private TermDAO termDAO;

    @Mock
    private TableRelationService tableRelationService;

    @Mock
    private TableInfoDAO tableInfoDAO;

    @Mock
    private SubjectDAO subjectDAO;

    @Mock
    private TableRelationDAO tableRelationDAO;

    @Mock
    private com.dati.permission.domain.service.PermissionService permissionService;

    @Mock
    private com.dati.permission.domain.service.AdminAuditService adminAuditService;

    @InjectMocks
    private MetricGitopsService gitopsService;

    @org.junit.jupiter.api.BeforeEach
    void stubSubject() {
        com.dati.semantic.repository.po.SubjectPO subject = new com.dati.semantic.repository.po.SubjectPO();
        subject.setId("subject-1");
        subject.setDatasourceId("ds-1");
        lenient().when(subjectDAO.findById("subject-1")).thenReturn(Optional.of(subject));
    }

    private Metric sampleMetric() {
        Metric metric = new Metric();
        metric.setCode("fpy");
        metric.setName("First Pass Yield");
        metric.setDescription("Ratio of units passing first inspection");
        metric.setAliases(List.of("一次通过率"));
        metric.setGrain("inspection");
        metric.setTimeField("inspect_time");
        metric.setNumeratorExpression("COUNT(DISTINCT CASE WHEN first_pass = 1 THEN sn END)");
        metric.setDenominatorExpression("COUNT(DISTINCT sn)");
        metric.setPermissionDimension("line");
        metric.setFactTableName("mes_inspection");
        MetricDimension dim = new MetricDimension();
        dim.setName("line");
        dim.setTableName("mes_inspection");
        dim.setColumn("line_code");
        metric.setDimensionMappings(List.of(dim));
        metric.setTimeout(30);
        metric.setMaxRows(1000);
        return metric;
    }

    @Test
    @DisplayName("export produces yaml containing metric definitions")
    void exportProducesYaml() {
        when(metricService.getMetrics(eq("subject-1"), any(), any()))
            .thenReturn(new PageImpl<>(List.of(sampleMetric())));
        when(termService.getTermsBySubject(eq("subject-1"), any(), any()))
            .thenReturn(new PageImpl<>(List.of()));
        when(tableRelationService.getRelations(eq("subject-1"), any()))
            .thenReturn(new PageImpl<>(List.of()));

        String yaml = gitopsService.exportYaml("subject-1");

        assertThat(yaml).contains("code: \"fpy\"").containsIgnoringCase("fpy");
        assertThat(yaml).contains("numerator_expression");
        assertThat(yaml).contains("line_code");
        assertThat(yaml).contains("一次通过率");
    }

    @Test
    @DisplayName("import creates metrics that do not exist yet")
    void importCreatesNewMetrics() {
        when(metricDAO.findBySubjectIdAndCode("subject-1", "fpy")).thenReturn(Optional.empty());
        when(metricService.createMetric(eq("subject-1"), any())).thenAnswer(inv -> inv.getArgument(1));

        String yaml = "version: 1\nmetrics:\n  - code: fpy\n    name: First Pass Yield\n"
            + "    numerator_expression: COUNT(a)\n    denominator_expression: COUNT(b)\n"
            + "    fact_table_name: mes_inspection\n    time_field: inspect_time\n";
        MetricGitopsService.ImportResult result = gitopsService.importYaml("subject-1", yaml);

        assertThat(result.created()).isEqualTo(1);
        assertThat(result.updated()).isZero();
        assertThat(result.codes()).containsExactly("fpy");
        verify(metricService).createMetric(eq("subject-1"), argThat(metric ->
            metric.getTimeout() == 30 && metric.getMaxRows() == 1000));
        verify(metricService, never()).updateMetric(any(), any());
    }

    @Test
    @DisplayName("import updates metrics whose code already exists")
    void importUpdatesExistingMetrics() {
        MetricPO existing = new MetricPO();
        existing.setId("metric-1");
        when(metricDAO.findBySubjectIdAndCode("subject-1", "fpy")).thenReturn(Optional.of(existing));
        when(metricService.updateMetric(eq("metric-1"), any())).thenAnswer(inv -> new Metric());

        String yaml = "version: 1\nmetrics:\n  - code: fpy\n    name: Renamed\n";
        MetricGitopsService.ImportResult result = gitopsService.importYaml("subject-1", yaml);

        assertThat(result.updated()).isEqualTo(1);
        assertThat(result.created()).isZero();
        verify(metricService).updateMetric(eq("metric-1"), argThat(metric ->
            metric.getTimeout() == null && metric.getMaxRows() == null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"max_rows: 1.5", "max_rows: 4294967297", "timeout: slow", "timeout: true"})
    void rejectsInvalidQueryBudget(String field) {
        assertThatThrownBy(() -> gitopsService.importYaml("subject-1", "metrics: [{code: fpy, " + field + "}]"))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER))
            .hasMessageContaining(field.substring(0, field.indexOf(':')));
        verifyNoInteractions(metricService);
    }

    @Test
    void acceptsNumericAndQuotedIntegerBudgets() {
        gitopsService.importYaml("subject-1", "metrics: [{code: fpy, timeout: 15, max_rows: ' 250 '}]");
        verify(metricService).createMetric(eq("subject-1"), argThat(metric ->
            metric.getTimeout() == 15 && metric.getMaxRows() == 250));
    }

    @Test
    @DisplayName("import requires a supported section")
    void importRejectsInvalidDocument() {
        assertThatThrownBy(() -> gitopsService.importYaml("subject-1", "version: 1\nfoo: bar\n"))
            .isInstanceOf(DatiException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "metrics: [", "terms: []\nmetrics: {code: orders}", "metrics: []\nterms: null",
        "relations: wrong\nterms: [{name: Orders}]"
    })
    void rejectsMalformedYamlOrSectionsBeforeApplyingEntries(String yaml) {
        assertThatThrownBy(() -> gitopsService.importYaml("subject-1", yaml))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_GITOPS_INVALID_DOCUMENT));
        verifyNoInteractions(metricService, termService, tableRelationService);
    }

    @Test
    @DisplayName("exported yaml round-trips through import")
    void exportImportRoundTrip() {
        Metric original = sampleMetric();
        when(metricService.getMetrics(eq("subject-1"), any(), any()))
            .thenReturn(new PageImpl<>(List.of(original)));
        when(termService.getTermsBySubject(eq("subject-1"), any(), any()))
            .thenReturn(new PageImpl<>(List.of()));
        when(tableRelationService.getRelations(eq("subject-1"), any()))
            .thenReturn(new PageImpl<>(List.of()));
        String yaml = gitopsService.exportYaml("subject-1");

        when(metricDAO.findBySubjectIdAndCode("subject-1", "fpy")).thenReturn(Optional.empty());
        final Metric[] captured = new Metric[1];
        when(metricService.createMetric(eq("subject-1"), any())).thenAnswer(inv -> {
            captured[0] = inv.getArgument(1);
            return captured[0];
        });

        gitopsService.importYaml("subject-1", yaml);

        assertThat(captured[0].getCode()).isEqualTo("fpy");
        assertThat(captured[0].getNumeratorExpression()).isEqualTo(original.getNumeratorExpression());
        assertThat(captured[0].getAliases()).containsExactly("一次通过率");
        assertThat(captured[0].getDimensionMappings()).hasSize(1);
        assertThat(captured[0].getDimensionMappings().getFirst().getColumn()).isEqualTo("line_code");
        assertThat(captured[0].getTimeout()).isEqualTo(30);
    }

    @Test
    @DisplayName("import upserts terms by name")
    void importUpsertsTerms() {
        when(termDAO.findTop2BySubjectIdAndName("subject-1", "一次通过率")).thenReturn(List.of());
        when(termService.createTerm(any())).thenAnswer(inv -> inv.getArgument(0));

        String yaml = "version: 1\nterms:\n  - name: 一次通过率\n    description: FPY\n    aliases: [fpy]\n";
        MetricGitopsService.ImportResult result = gitopsService.importYaml("subject-1", yaml);

        assertThat(result.created()).isEqualTo(1);
        assertThat(result.codes()).containsExactly("term:一次通过率");
        verify(termService).createTerm(any());
    }

    @Test
    @DisplayName("import updates existing term by name")
    void importUpdatesExistingTerm() {
        TermPO existing = new TermPO();
        existing.setId("term-1");
        when(termDAO.findTop2BySubjectIdAndName("subject-1", "一次通过率")).thenReturn(List.of(existing));
        when(termService.updateTerm(eq("term-1"), any())).thenAnswer(inv -> new Term());

        String yaml = "version: 1\nterms:\n  - name: 一次通过率\n    description: renamed\n";
        MetricGitopsService.ImportResult result = gitopsService.importYaml("subject-1", yaml);

        assertThat(result.updated()).isEqualTo(1);
        verify(termService).updateTerm(eq("term-1"), any());
    }

    @Test
    @DisplayName("import creates relations resolving table names to ids")
    void importCreatesRelations() {
        com.dati.semantic.repository.po.SubjectPO subject = new com.dati.semantic.repository.po.SubjectPO();
        subject.setId("subject-1");
        subject.setDatasourceId("ds-1");
        when(subjectDAO.findById("subject-1")).thenReturn(Optional.of(subject));
        com.dati.datasource.repository.po.TableInfoPO factTable = new com.dati.datasource.repository.po.TableInfoPO();
        factTable.setId("tbl-fact");
        factTable.setName("mes_inspection");
        com.dati.datasource.repository.po.TableInfoPO dimTable = new com.dati.datasource.repository.po.TableInfoPO();
        dimTable.setId("tbl-dim");
        dimTable.setName("mes_line");
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(factTable, dimTable));
        when(tableRelationDAO.findBySubjectId("subject-1")).thenReturn(List.of());
        when(tableRelationService.createRelation(eq("subject-1"), any())).thenAnswer(inv -> new com.dati.semantic.domain.model.TableRelation());

        String yaml = "version: 1\nrelations:\n  - fact_table: mes_inspection\n    fact_column: line\n"
                + "    dimension_table: mes_line\n    dimension_column: code\n    cardinality: N:1\n";
        MetricGitopsService.ImportResult result = gitopsService.importYaml("subject-1", yaml);

        assertThat(result.created()).isEqualTo(1);
        verify(tableRelationService).createRelation(eq("subject-1"), any());
    }

    @Test
    void exportedRelationsDistinguishDotsInSchemaAndTableNames() {
        var fact = table("fact", "sales.ops", "orders");
        var dimension = table("dim", "sales", "ops.orders");
        var other = table("other", "archive", "orders");
        var relation = new TableRelation();
        relation.setFactTableId("fact");
        relation.setDimensionTableId("dim");
        relation.setFactColumn("account_id");
        relation.setDimensionColumn("id");
        when(metricService.getMetrics(eq("subject-1"), any(), any())).thenReturn(new PageImpl<>(List.of()));
        when(termService.getTermsBySubject(eq("subject-1"), any(), any())).thenReturn(new PageImpl<>(List.of()));
        when(tableRelationService.getRelations(eq("subject-1"), any())).thenReturn(new PageImpl<>(List.of(relation)));
        when(tableInfoDAO.findById("fact")).thenReturn(Optional.of(fact));
        when(tableInfoDAO.findById("dim")).thenReturn(Optional.of(dimension));
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(other, dimension, fact));

        gitopsService.importYaml("subject-1", gitopsService.exportYaml("subject-1"));
        verify(tableRelationService).createRelation(eq("subject-1"), argThat(
            item -> "fact".equals(item.getFactTableId()) && "dim".equals(item.getDimensionTableId())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"orders", "ops.orders", "sales.ops.orders"})
    void ambiguousReferencesWithoutSchemaLeaveRelationsUnchanged(String reference) {
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(
            table("a", "sales.ops", "orders"), table("b", "sales", "ops.orders"), table("c", "ops", "orders")));
        String yaml = "relations: [{fact_table: " + reference + ", dimension_table: ops.orders, dimension_schema: ops}]";
        assertThatThrownBy(() -> gitopsService.importYaml("subject-1", yaml))
            .isInstanceOfSatisfying(DatiException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SM_GITOPS_INVALID_DOCUMENT));
        verifyNoInteractions(tableRelationService);
    }

    @Test
    void importsUniqueDottedTableNameWithoutSchema() {
        when(tableInfoDAO.findByDataSourceId("ds-1")).thenReturn(List.of(
            table("a", "sales", "ops.orders"), table("b", "archive", "customers")));
        gitopsService.importYaml("subject-1", "relations: [{fact_table: ops.orders, dimension_table: customers}]");
        verify(tableRelationService).createRelation(eq("subject-1"), argThat(
            item -> "a".equals(item.getFactTableId()) && "b".equals(item.getDimensionTableId())));
    }

    private static TableInfoPO table(String id, String schema, String name) {
        var table = new TableInfoPO();
        table.setId(id);
        table.setSchema(schema);
        table.setName(name);
        return table;
    }
}
