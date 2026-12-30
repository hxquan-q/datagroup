package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.DbType;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OntologyTemplateServiceTest {
    @Mock private ConceptDAO concepts;
    @Mock private ConceptRelationDAO conceptRelations;
    @Mock private SubjectTableDAO subjectTables;
    @Mock private TableRelationDAO tableRelations;
    @Mock private TableRelationService tableRelationService;
    @Mock private TableInfoDAO tables;
    @Mock private ColumnInfoDAO columns;
    @Mock private OntologyService ontology;
    @Mock private PermissionService permissions;
    private OntologyTemplateService service;

    @BeforeEach
    void setUp() {
        service = new OntologyTemplateService(concepts, conceptRelations, subjectTables, tableRelations, tableRelationService,
            tables, columns, ontology, permissions);
    }

    @Test
    void listsBuiltInTemplates() {
        var templates = service.listTemplates("subject");
        assertThat(templates).hasSize(1);
        assertThat(templates.get(0).key()).isEqualTo("mes_manufacturing");
        assertThat(templates.get(0).conceptCount()).isEqualTo(5);
    }

    @Test
    void previewMarksReadyAndAmbiguousConcepts() {
        stubSubject(List.of(table("t1", "t_mo"), table("t2", "t_mo"), table("t3", "t_mes_passstaion")),
            List.of(), List.of());
        when(columns.findByTableIdIn(any())).thenReturn(List.of(
            column("t1", "F_id"), column("t1", "FCode"), column("t3", "F_id"), column("t3", "FBarcode")));

        var preview = service.preview("subject", "mes_manufacturing");
        var byCode = preview.concepts().stream()
            .collect(java.util.stream.Collectors.toMap(OntologyTemplateService.ConceptItemPreview::code, item -> item));
        assertThat(byCode.get("work_order").status()).isEqualTo("AMBIGUOUS_TABLE");
        assertThat(byCode.get("pass_station").status()).isEqualTo("READY");
        assertThat(byCode.get("station").status()).isEqualTo("MISSING_TABLE");
        assertThat(byCode.get("pass_station").tableId()).isEqualTo("t3");
        assertThat(byCode.get("pass_station").schema()).isEqualTo("dbo");
        assertThat(byCode.get("work_order").schema()).isNull();
        verify(permissions).requireSubject("subject", Permission.VIEW);
    }

    @Test
    void previewDetectsMissingColumnsAndExistingCodes() {
        stubSubject(List.of(table("t1", "t_mo")), List.of(), List.of());
        when(columns.findByTableIdIn(any())).thenReturn(List.of(column("t1", "F_id")));
        ConceptPO existing = new ConceptPO();
        existing.setId("c1");
        existing.setSubjectId("subject");
        existing.setCode("work_order");
        var mapping = new SubjectTablePO();
        mapping.setTableId("t1");
        existing.setSubjectTable(mapping);
        existing.setPrimaryKeyColumn("F_id");
        when(concepts.findBySubjectId("subject")).thenReturn(List.of(existing));

        var preview = service.preview("subject", "mes_manufacturing");
        var workOrder = preview.concepts().get(0);
        assertThat(workOrder.status()).isEqualTo("EXISTING");
        assertThat(workOrder.tableId()).isEqualTo("t1");
    }

    @Test
    void previewUsesAnExistingConceptsMappedTableWhenChoosingTheJoin() {
        var existing = new ConceptPO();
        existing.setCode("work_order");
        existing.setId("order");
        var mapping = new SubjectTablePO();
        mapping.setTableId("custom");
        existing.setSubjectTable(mapping);
        existing.setPrimaryKeyColumn("local_id");
        existing.setDisplayColumn("order_number");
        var custom = table("custom", "local_orders");
        custom.setSchema("archive");
        stubSubject(List.of(custom, table("nominal", "t_mo"),
            table("pass", "t_mes_passstaion")),
            List.of(join("custom-join", "custom", "id", "pass", "order_id"),
                join("nominal-join", "nominal", "id", "pass", "old_order_id")), List.of(existing));
        var passColumns = List.of(column("pass", "F_id"), column("pass", "FBarcode"));
        when(columns.findByTableIdIn(any())).thenReturn(List.of(passColumns.get(0), passColumns.get(1),
            column("custom", "local_id"), column("custom", "order_number"),
            column("custom", "id"), column("pass", "order_id"))).thenReturn(passColumns);

        var preview = service.preview("subject", "mes_manufacturing");
        assertThat(preview.concepts().getFirst().tableId()).isEqualTo("custom");
        assertThat(preview.concepts().getFirst().tableName()).isEqualTo("local_orders");
        assertThat(preview.concepts().getFirst().primaryKeyColumn()).isEqualTo("local_id");
        assertThat(preview.concepts().getFirst().displayColumn()).isEqualTo("order_number");
        assertThat(preview.concepts().getFirst().candidates()).extracting(OntologyTemplateService.TableOption::tableId)
            .containsExactly("custom");
        assertThat(preview.relations().getFirst().tableRelationId()).isEqualTo("custom-join");
        var stale = service.preview("subject", "mes_manufacturing");
        var order = stale.concepts().getFirst();
        assertThat(order.tableId()).isEqualTo("custom");
        assertThat(order.tableName()).isEqualTo("local_orders");
        assertThat(order.schema()).isEqualTo("archive");
        assertThat(order.candidates()).isEmpty();
        assertThat(stale.relations().getFirst().status()).isEqualTo("BLOCKED");
        assertThat(stale.relations().getFirst().candidates()).isEmpty();
    }

    @Test
    void previewDoesNotRemapAnUnlistedExistingConceptToTheTemplateTable() {
        stubSubject(List.of(table("nominal", "t_mo"), table("pass", "t_mes_passstaion")),
            List.of(join("nominal-join", "nominal", "F_id", "pass", "order_id")),
            List.of(mappedConcept("work_order", "removed")));
        when(columns.findByTableIdIn(any())).thenReturn(List.of(
            column("nominal", "F_id"), column("nominal", "FCode"),
            column("pass", "F_id"), column("pass", "FBarcode"), column("pass", "order_id")));

        var preview = service.preview("subject", "mes_manufacturing");
        var order = preview.concepts().getFirst();
        assertThat(order.status()).isEqualTo("EXISTING");
        assertThat(order.tableId()).isNull();
        assertThat(order.tableName()).isEqualTo("t_mo");
        assertThat(order.schema()).isNull();
        assertThat(order.candidates()).isEmpty();
        assertThat(preview.relations().getFirst().candidates()).isEmpty();
    }

    @Test
    void previewBlocksRelationsWhenAnEndpointCannotBeCreated() {
        stubSubject(List.of(table("order", "t_mo"), table("pass", "t_mes_passstaion")),
            List.of(join("join", "order", "id", "pass", "order_id")), List.of());
        when(columns.findByTableIdIn(any())).thenReturn(List.of(column("order", "F_id"), column("order", "FCode")));
        var preview = service.preview("subject", "mes_manufacturing");
        var endpoint = preview.concepts().stream().filter(item -> item.code().equals("pass_station")).findFirst().orElseThrow();
        assertThat(endpoint.status()).isEqualTo("COLUMN_MISSING");
        assertThat(endpoint.tableId()).isNull();
        assertThat(endpoint.candidates()).isEmpty();
        assertThat(preview.relations().getFirst().status()).isEqualTo("BLOCKED");
        assertThat(preview.relations().getFirst().tableRelationId()).isNull();
    }

    @Test
    void previewKeepsJoinsForMappableTablesAcrossSchemasBeforeEitherTableIsSelected() {
        var archived = table("archived", "t_mo");
        archived.setSchema("archive");
        var scan = table("scan", "t_mes_passstaion");
        scan.setSchema(null);
        var missing = table("incomplete", "t_mo");
        missing.setSchema("staging");
        stubSubject(List.of(archived, table("live", "t_mo"), missing, scan, table("pass", "t_mes_passstaion")),
            List.of(join("reverse", "pass", "FMoID", "archived", "F_id"),
                join("forward", "live", "F_id", "scan", "FMoID"),
                join("missing-display", "incomplete", "F_id", "pass", "FMoID"),
                join("missing-key", "pass", "deleted", "live", "F_id"),
                join("outside", "other", "F_id", "pass", "FMoID"),
                join("wrong-pair", "live", "F_id", "archived", "F_id")), List.of());
        when(columns.findByTableIdIn(any())).thenReturn(List.of(
            column("archived", "F_id"), column("archived", "FCode"),
            column("live", "F_id"), column("live", "FCode"), column("incomplete", "F_id"),
            column("pass", "F_id"), column("pass", "FBarcode"), column("pass", "FMoID"),
            column("scan", "F_id"), column("scan", "FBarcode"), column("scan", "FMoID")));

        var preview = service.preview("subject", "mes_manufacturing");
        var relation = preview.relations().getFirst();
        assertThat(relation.tableRelationId()).isNull();
        assertThat(relation.candidates()).containsExactly(
            new OntologyTemplateService.RelationOption("reverse", "reverse",
                "pass", "dbo", "t_mes_passstaion", "FMoID", "archived", "archive", "t_mo", "F_id"),
            new OntologyTemplateService.RelationOption("forward", "forward",
                "live", "dbo", "t_mo", "F_id", "scan", null, "t_mes_passstaion", "FMoID"));
        assertThat(preview.concepts().getFirst().candidates()).extracting(OntologyTemplateService.TableOption::tableId)
            .containsExactly("archived", "live");
    }

    @Test
    void previewKeepsOnlyStoredJoinsForExistingRelations() {
        var order = mappedConcept("work_order", "t1");
        var pass = mappedConcept("pass_station", "t2");
        var existing = new ConceptRelationPO();
        existing.setFromConceptId(order.getId());
        existing.setToConceptId(pass.getId());
        existing.setTableRelationId("stored");
        stubSubject(List.of(table("t1", "orders"), table("t2", "passes")),
            List.of(join("other", "t1", "F_id", "t2", "order_id"),
                join("stored", "t2", "order_id", "t1", "F_id")), List.of(order, pass));
        when(columns.findByTableIdIn(any())).thenReturn(List.of(
            column("t1", "F_id"), column("t2", "F_id"), column("t2", "order_id")));
        existing.setName("工单包含过站记录");
        var second = new ConceptRelationPO();
        second.setFromConceptId(order.getId());
        second.setToConceptId(pass.getId());
        second.setName(existing.getName());
        second.setTableRelationId("other");
        when(conceptRelations.findBySubjectId("subject")).thenReturn(List.of(existing), List.of(existing, second));

        var relation = service.preview("subject", "mes_manufacturing").relations().getFirst();
        assertThat(relation.status()).isEqualTo("EXISTING");
        assertThat(relation.tableRelationId()).isEqualTo("stored");
        assertThat(relation.candidates()).extracting(OntologyTemplateService.RelationOption::id)
            .containsExactly("stored");
        var multiple = service.preview("subject", "mes_manufacturing").relations().getFirst();
        assertThat(multiple.status()).isEqualTo("EXISTING");
        assertThat(multiple.tableRelationId()).isNull();
        assertThat(multiple.candidates()).extracting(OntologyTemplateService.RelationOption::id)
            .containsExactlyInAnyOrder("stored", "other");

        order.setDisplayColumn("removed_name");
        var stale = service.preview("subject", "mes_manufacturing");
        assertThat(stale.concepts().getFirst().candidates()).isEmpty();
        assertThat(stale.relations().getFirst().status()).isEqualTo("EXISTING");
        assertThat(stale.relations().getFirst().candidates()).extracting(OntologyTemplateService.RelationOption::id)
            .containsExactlyInAnyOrder("stored", "other");

        when(conceptRelations.findBySubjectId("subject")).thenReturn(List.of());
        var unavailable = service.preview("subject", "mes_manufacturing").relations().getFirst();
        assertThat(unavailable.status()).isEqualTo("BLOCKED");
        assertThat(unavailable.candidates()).isEmpty();
    }

    @Test
    void previewOffersTableRelationCandidates() {
        stubSubject(List.of(table("t1", "t_mo"), table("t2", "t_mes_passstaion")),
            List.of(join("j1", "t1", "F_id", "t2", "FMoID"), join("j2", "t2", "FMoID", "t1", "F_id")),
            List.of());
        when(columns.findByTableIdIn(any())).thenReturn(List.of(
            column("t1", "F_id"), column("t1", "FCode"), column("t2", "F_id"), column("t2", "FBarcode"),
            column("t2", "FMoID")));

        var preview = service.preview("subject", "mes_manufacturing");
        var relation = preview.relations().get(0);
        assertThat(relation.status()).isEqualTo("AMBIGUOUS_TABLE_RELATION");
        assertThat(relation.tableRelationId()).isNull();
        assertThat(relation.candidates()).hasSize(2);
    }

    @Test
    void importExplainsUnavailableEndpointsBeforeAnEmptyJoinSelection() {
        var result = service.importTemplate("subject", "mes_manufacturing",
            new OntologyTemplateService.ImportRequest(List.of(), List.of()));
        assertThat(result.items()).filteredOn("kind", "RELATION").extracting("message")
            .containsOnly("端点概念不可用");
        verify(permissions).requireSubject("subject", Permission.EDIT);
    }

    @Nested
    @DataJpaTest
    @ActiveProfiles("test")
    @Import({OntologyTemplateService.class, OntologyService.class, TableRelationService.class})
    class StoredMappings {
        @Autowired private EntityManager em;
        @Autowired private OntologyTemplateService templates;
        @Autowired private ConceptDAO savedConcepts;
        @Autowired private ConceptRelationDAO savedRelations;
        @MockitoBean private PermissionService permissionService;
        private final DataSourcePO source = new DataSourcePO();
        private final SubjectPO subject = new SubjectPO();
        private String orders;
        private String passes;

        @BeforeEach
        void seed() {
            source.setType(DbType.MYSQL);
            em.persist(source);
            subject.setDatasourceId(source.getId());
            em.persist(subject);
            orders = addTable("archive", "t_mo", "F_id", "FCode");
            passes = addTable("live", "t_mes_passstaion", "F_id", "FBarcode", "FMoID", "AltMoID");
        }

        @ParameterizedTest
        @CsvSource({"MYSQL,READY", "MARIADB,READY", "DORIS,READY", "POSTGRESQL,MISSING_TABLE_RELATION",
            "CLICKHOUSE,MISSING_TABLE_RELATION"})
        void previewUsesDatabaseCaseRulesOnlyForJoinColumns(DbType type, String expectedStatus) {
            source.setType(type);
            String joinId = addJoin("fmoid", "F_ID");
            addJoin("deleted", "F_id");
            addTable("old", "t_mes_station", "f_id", "FName");
            addTable("old", "t_mes_workshop", "F_id", "fname");

            var preview = templates.preview(subject.getId(), "mes_manufacturing");
            var relation = preview.relations().getFirst();
            assertThat(relation.status()).isEqualTo(expectedStatus);
            assertThat(relation.tableRelationId()).isEqualTo(expectedStatus.equals("READY") ? joinId : null);
            assertThat(preview.concepts()).filteredOn(item -> List.of("station", "workshop").contains(item.code()))
                .extracting("status").containsExactly("COLUMN_MISSING", "COLUMN_MISSING");
        }

        @Test
        void importDistinguishesAnUnselectedJoinFromAStaleEndpoint() {
            String subjectId = subject.getId();
            addJoin("FMoID", "F_id");
            templates.importTemplate(subjectId, "mes_manufacturing", selection(orders, passes, null));
            var available = templates.importTemplate(subjectId, "mes_manufacturing", selection(null, null, null));
            assertThat(available.items()).filteredOn("name", "工单包含过站记录").extracting("message")
                .containsExactly("未选择表关系");
            var order = savedConcepts.findBySubjectIdAndCode(subjectId, "work_order").orElseThrow();
            order.setDisplayColumn("former_code");
            var stale = templates.importTemplate(subjectId, "mes_manufacturing", selection(null, null, null));
            assertThat(stale.items()).filteredOn("name", "工单包含过站记录").extracting("message")
                .containsExactly("端点概念不可用");
        }

        @Test
        void importCreatesConceptsThenRelationsAndSkipsExisting() {
            addJoin("AltMoID", "F_id");
            String selected = addJoin("FMoID", "F_id");
            String subjectId = subject.getId();
            var result = templates.importTemplate(subjectId, "mes_manufacturing", selection(orders, passes, selected));
            em.clear();
            var order = savedConcepts.findBySubjectIdAndCode(subjectId, "work_order").orElseThrow();
            var pass = savedConcepts.findBySubjectIdAndCode(subjectId, "pass_station").orElseThrow();
            assertThat(order.getSubjectTable().getTableId()).isEqualTo(orders);
            assertThat(pass.getSubjectTable().getTableId()).isEqualTo(passes);
            var relations = savedRelations.findBySubjectId(subjectId);
            assertThat(relations).singleElement().satisfies(relation -> {
                assertThat(relation.getFromConceptId()).isEqualTo(order.getId());
                assertThat(relation.getToConceptId()).isEqualTo(pass.getId());
                assertThat(relation.getTableRelationId()).isEqualTo(selected);
            });
            assertThat(result.items()).filteredOn("status", "CREATED").extracting("id")
                .containsExactlyInAnyOrder(order.getId(), pass.getId(), relations.getFirst().getId());

            var again = templates.importTemplate(subjectId, "mes_manufacturing", selection(null, null, null));
            assertThat(again.items()).extracting("status").containsOnly("SKIPPED");
            assertThat(again.items()).filteredOn(item -> List.of("work_order", "pass_station").contains(item.code()))
                .extracting("message").containsExactly("编码已存在", "编码已存在");
            assertThat(again.items()).filteredOn("name", "工单包含过站记录").extracting("message")
                .containsExactly("已存在相同关系");
            assertThat(savedConcepts.findBySubjectId(subjectId)).extracting(ConceptPO::getId)
                .containsExactlyInAnyOrder(order.getId(), pass.getId());
            assertThat(savedRelations.findBySubjectId(subjectId)).extracting(ConceptRelationPO::getId)
                .containsExactly(relations.getFirst().getId());
        }

        private String addTable(String schema, String name, String... names) {
            var table = table(null, name);
            table.setSchema(schema);
            table.setDataSourceId(source.getId());
            em.persist(table);
            var link = new SubjectTablePO();
            link.setSubjectId(subject.getId());
            link.setTableId(table.getId());
            em.persist(link);
            for (String column : names) {
                em.persist(column(table.getId(), column));
            }
            return table.getId();
        }

        private String addJoin(String fact, String dimension) {
            var join = join(null, passes, fact, orders, dimension);
            join.setSubjectId(subject.getId());
            join.setName(fact);
            em.persist(join);
            return join.getId();
        }

        private OntologyTemplateService.ImportRequest selection(String from, String to, String joinId) {
            return new OntologyTemplateService.ImportRequest(
                List.of(new OntologyTemplateService.ConceptSelection("work_order", from),
                    new OntologyTemplateService.ConceptSelection("pass_station", to)),
                List.of(new OntologyTemplateService.RelationSelection("work_order", "pass_station",
                    "工单包含过站记录", joinId)));
        }
    }

    @Test
    void importRejectsUnknownCodes() {
        assertThatThrownBy(() -> service.importTemplate("subject", "mes_manufacturing",
            new OntologyTemplateService.ImportRequest(
                List.of(new OntologyTemplateService.ConceptSelection("unknown", "t1")), List.of())))
            .isInstanceOf(DatiException.class)
            .extracting(error -> ((DatiException) error).getCode()).isEqualTo(ErrorCode.SM_ONTOLOGY_IMPORT_INVALID);
    }

    @Test
    void unknownTemplateIsNotFound() {
        assertThatThrownBy(() -> service.preview("subject", "nope"))
            .isInstanceOf(DatiException.class)
            .extracting(error -> ((DatiException) error).getCode()).isEqualTo(ErrorCode.SM_ONTOLOGY_TEMPLATE_NOT_FOUND);
    }

    private void stubSubject(List<TableInfoPO> tables, List<TableRelationPO> joins, List<ConceptPO> conceptList) {
        List<SubjectTablePO> links = tables.stream().map(table -> {
            SubjectTablePO link = new SubjectTablePO();
            link.setSubjectId("subject");
            link.setTableId(table.getId());
            return link;
        }).toList();
        when(subjectTables.findBySubjectId("subject")).thenReturn(links);
        when(this.tables.findAllById(any())).thenReturn(tables);
        when(tableRelations.findBySubjectId("subject")).thenReturn(joins);
        when(concepts.findBySubjectId("subject")).thenReturn(conceptList);
        when(conceptRelations.findBySubjectId("subject")).thenReturn(List.of());
    }

    private static ConceptPO mappedConcept(String code, String tableId) {
        var concept = new ConceptPO();
        concept.setCode(code);
        concept.setId("id-" + code);
        var mapping = new SubjectTablePO();
        mapping.setTableId(tableId);
        concept.setSubjectTable(mapping);
        concept.setPrimaryKeyColumn("F_id");
        return concept;
    }

    private static TableInfoPO table(String id, String name) {
        TableInfoPO table = new TableInfoPO();
        table.setId(id);
        table.setName(name);
        table.setSchema("dbo");
        return table;
    }

    private static ColumnInfoPO column(String tableId, String name) {
        ColumnInfoPO column = new ColumnInfoPO();
        column.setTableId(tableId);
        column.setName(name);
        return column;
    }

    private static TableRelationPO join(String id, String factTable, String factColumn,
                                        String dimensionTable, String dimensionColumn) {
        TableRelationPO join = new TableRelationPO();
        join.setId(id);
        join.setSubjectId("subject");
        join.setName(id);
        join.setFactTableId(factTable);
        join.setFactColumn(factColumn);
        join.setDimensionTableId(dimensionTable);
        join.setDimensionColumn(dimensionColumn);
        return join;
    }
}
