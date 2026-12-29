package com.dati.semantic.domain.service;

import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import com.dati.semantic.domain.model.Concept;
import com.dati.semantic.domain.model.ConceptRelation;
import com.dati.semantic.domain.model.OntologyTemplate;
import com.dati.semantic.repository.dao.ConceptDAO;
import com.dati.semantic.repository.dao.ConceptRelationDAO;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.ConceptPO;
import com.dati.semantic.repository.po.ConceptRelationPO;
import com.dati.semantic.repository.po.SubjectTablePO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.common.JsonUtils;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OntologyTemplateService {
    private static final String KEY_SEPARATOR = "\u0001";

    private final ConceptDAO concepts;
    private final ConceptRelationDAO conceptRelations;
    private final SubjectTableDAO subjectTables;
    private final TableRelationDAO tableRelations;
    private final TableInfoDAO tables;
    private final ColumnInfoDAO columns;
    private final OntologyService ontology;
    private final PermissionService permissions;

    private volatile Map<String, OntologyTemplate> templates;

    @Schema(name = "OntologyTemplateInfo")
    public record TemplateInfo(String key, String name, String description, int conceptCount, int relationCount) {}

    @Schema(name = "OntologyTemplateTableOption")
    public record TableOption(String tableId, String name, String schema) {}

    @Schema(name = "OntologyTemplateRelationOption")
    public record RelationOption(String id, String name,
                                 String factTableId, String factSchema, String factTableName, String factColumn,
                                 String dimensionTableId, String dimensionSchema, String dimensionTableName,
                                 String dimensionColumn) {}

    @Schema(name = "OntologyTemplateConceptItem")
    public record ConceptItemPreview(String code, String name, String definition, List<String> synonyms,
                                     String tableName, String primaryKeyColumn, String displayColumn,
                                     String status, String tableId, List<TableOption> candidates) {}

    @Schema(name = "OntologyTemplateRelationItem")
    public record RelationItemPreview(String fromCode, String toCode, String name,
                                      ConceptRelation.Cardinality cardinality, String definition,
                                      String status, String tableRelationId, List<RelationOption> candidates) {}

    @Schema(name = "OntologyTemplatePreview")
    public record TemplatePreview(String key, String name, String description,
                                  List<ConceptItemPreview> concepts, List<RelationItemPreview> relations) {}

    @Schema(name = "OntologyTemplateConceptSelection")
    public record ConceptSelection(@NotBlank @Size(max = 128) String code,
                                   @Size(max = 64) String tableId) {}

    @Schema(name = "OntologyTemplateRelationSelection")
    public record RelationSelection(@NotBlank @Size(max = 128) String fromCode,
                                    @NotBlank @Size(max = 128) String toCode,
                                    @NotBlank @Size(max = 128) String name,
                                    @Size(max = 64) String tableRelationId) {}

    @Schema(name = "OntologyTemplateImportRequest")
    public record ImportRequest(@Valid List<ConceptSelection> concepts, @Valid List<RelationSelection> relations) {
        public ImportRequest {
            concepts = concepts == null ? List.of() : concepts;
            relations = relations == null ? List.of() : relations;
        }
    }

    @Schema(name = "OntologyTemplateImportItem")
    public record ImportItemResult(String kind, String code, String name, String status, String id, String message) {}

    @Schema(name = "OntologyTemplateImportResult")
    public record ImportResult(List<ImportItemResult> items) {}

    @Transactional(readOnly = true)
    public List<TemplateInfo> listTemplates(String subjectId) {
        permissions.requireSubject(subjectId, Permission.VIEW);
        return templates().values().stream()
            .sorted(Comparator.comparing(OntologyTemplate::key))
            .map(template -> new TemplateInfo(template.key(), template.name(), template.description(),
                template.concepts().size(), template.relations().size()))
            .toList();
    }

    @Transactional(readOnly = true)
    public TemplatePreview preview(String subjectId, String key) {
        permissions.requireSubject(subjectId, Permission.VIEW);
        OntologyTemplate template = requireTemplate(key);
        SubjectContext context = loadSubjectContext(subjectId);

        Map<String, ConceptItemPreview> conceptItems = new LinkedHashMap<>();
        for (var item : template.concepts()) {
            conceptItems.put(item.code(), previewConcept(item, context));
        }
        List<RelationItemPreview> relationItems = new ArrayList<>();
        for (var item : template.relations()) {
            relationItems.add(previewRelation(item, conceptItems, context));
        }
        return new TemplatePreview(template.key(), template.name(), template.description(),
            new ArrayList<>(conceptItems.values()), relationItems);
    }

    public ImportResult importTemplate(String subjectId, String key, ImportRequest request) {
        permissions.requireSubject(subjectId, Permission.EDIT);
        OntologyTemplate template = requireTemplate(key);
        Map<String, String> conceptSelections = indexConceptSelections(request.concepts());
        Map<String, String> relationSelections = indexRelationSelections(request.relations());
        request.concepts().stream().map(OntologyTemplateService.ConceptSelection::code)
            .filter(code -> template.concepts().stream().noneMatch(item -> item.code().equals(code)))
            .findFirst().ifPresent(code -> { throw new DatiException(ErrorCode.SM_ONTOLOGY_IMPORT_INVALID, code); });
        request.relations().stream()
            .filter(selection -> template.relations().stream().noneMatch(item -> relationKey(item).equals(
                selection.fromCode() + KEY_SEPARATOR + selection.toCode() + KEY_SEPARATOR + selection.name())))
            .findFirst().ifPresent(selection -> { throw new DatiException(ErrorCode.SM_ONTOLOGY_IMPORT_INVALID,
                selection.fromCode() + "→" + selection.toCode()); });

        Map<String, String> codeToId = new HashMap<>();
        concepts.findBySubjectId(subjectId).forEach(po -> codeToId.put(po.getCode(), po.getId()));
        List<ImportItemResult> items = new ArrayList<>();
        for (var item : template.concepts()) {
            items.add(importConcept(subjectId, item, conceptSelections.get(item.code()), codeToId));
        }

        Set<String> existingRelations = conceptRelations.findBySubjectId(subjectId).stream()
            .map(po -> po.getFromConceptId() + KEY_SEPARATOR + po.getToConceptId() + KEY_SEPARATOR + po.getName())
            .collect(Collectors.toSet());
        String actor = RequestContext.currentUserId();
        for (var item : template.relations()) {
            items.add(importRelation(subjectId, item, relationSelections.get(relationKey(item)),
                codeToId, existingRelations, actor));
        }
        return new ImportResult(items);
    }

    private ImportItemResult importConcept(String subjectId, OntologyTemplate.ConceptItem item,
                                           String tableId, Map<String, String> codeToId) {
        if (tableId == null || tableId.isBlank()) {
            return skipped("CONCEPT", item.code(), item.name(), "未选择映射表");
        }
        if (codeToId.containsKey(item.code())) {
            return skipped("CONCEPT", item.code(), item.name(), "编码已存在");
        }
        try {
            String actor = RequestContext.currentUserId();
            Concept created = ontology.createConcept(subjectId, new Concept(null, null, item.code(), item.name(),
                item.definition(), item.synonyms(), tableId, item.primaryKeyColumn(), item.displayColumn(),
                actor, actor));
            codeToId.put(item.code(), created.id());
            return new ImportItemResult("CONCEPT", item.code(), item.name(), "CREATED", created.id(), null);
        } catch (DatiException error) {
            return failed("CONCEPT", item.code(), item.name(), error);
        }
    }

    private ImportItemResult importRelation(String subjectId, OntologyTemplate.RelationItem item, String tableRelationId,
                                            Map<String, String> codeToId, Set<String> existingRelations, String actor) {
        String fromId = codeToId.get(item.fromCode());
        String toId = codeToId.get(item.toCode());
        if (tableRelationId == null || tableRelationId.isBlank()) {
            return skipped("RELATION", relationKey(item), item.name(), "未选择表关系");
        }
        if (fromId == null || toId == null) {
            return skipped("RELATION", relationKey(item), item.name(), "端点概念不可用");
        }
        if (existingRelations.contains(fromId + KEY_SEPARATOR + toId + KEY_SEPARATOR + item.name())) {
            return skipped("RELATION", relationKey(item), item.name(), "已存在相同关系");
        }
        try {
            ConceptRelation created = ontology.createRelation(subjectId, new ConceptRelation(null, null, fromId, toId,
                item.name(), item.cardinality(), item.definition(), tableRelationId, actor, actor));
            return new ImportItemResult("RELATION", relationKey(item), item.name(), "CREATED", created.id(), null);
        } catch (DatiException error) {
            return failed("RELATION", relationKey(item), item.name(), error);
        }
    }

    private ConceptItemPreview previewConcept(OntologyTemplate.ConceptItem item, SubjectContext context) {
        ConceptPO existing = context.existingConcepts().get(item.code());
        if (existing != null) {
            String tableId = existing.getSubjectTable().getTableId();
            TableInfoPO table = context.tables().get(tableId);
            String name = table == null ? item.tableName() : table.getName();
            List<TableOption> candidates = table != null
                && hasColumns(context, tableId, existing.getPrimaryKeyColumn(), existing.getDisplayColumn())
                ? List.of(new TableOption(tableId, name, table.getSchema())) : List.of();
            return new ConceptItemPreview(item.code(), item.name(), item.definition(), item.synonyms(), name,
                existing.getPrimaryKeyColumn(), existing.getDisplayColumn(), "EXISTING",
                table == null ? null : tableId, candidates);
        }
        var matches = context.tables().values().stream()
            .filter(table -> table.getName() != null && table.getName().equalsIgnoreCase(item.tableName()))
            .toList();
        List<TableOption> candidates = matches.stream()
            .filter(table -> hasColumns(context, table.getId(), item.primaryKeyColumn(), item.displayColumn()))
            .map(table -> new TableOption(table.getId(), table.getName(), table.getSchema()))
            .sorted(Comparator.comparing(TableOption::name).thenComparing(option -> option.schema() == null ? "" : option.schema()))
            .toList();
        String tableId = null;
        String status;
        if (matches.isEmpty()) {
            status = "MISSING_TABLE";
        } else if (candidates.isEmpty()) {
            status = "COLUMN_MISSING";
        } else if (matches.size() > 1) {
            status = "AMBIGUOUS_TABLE";
        } else {
            status = "READY";
            tableId = candidates.getFirst().tableId();
        }
        return new ConceptItemPreview(item.code(), item.name(), item.definition(), item.synonyms(), item.tableName(),
            item.primaryKeyColumn(), item.displayColumn(), status, tableId, candidates);
    }

    private RelationItemPreview previewRelation(OntologyTemplate.RelationItem item,
                                                Map<String, ConceptItemPreview> conceptItems, SubjectContext context) {
        ConceptItemPreview from = conceptItems.get(item.fromCode());
        ConceptItemPreview to = conceptItems.get(item.toCode());
        Set<String> fromTables = candidateTableIds(from);
        Set<String> toTables = candidateTableIds(to);
        var existingFrom = context.existingConcepts().get(item.fromCode());
        var existingTo = context.existingConcepts().get(item.toCode());
        Set<String> storedJoins = existingFrom == null || existingTo == null ? Set.of()
            : context.existingRelations().getOrDefault(
                existingFrom.getId() + KEY_SEPARATOR + existingTo.getId() + KEY_SEPARATOR + item.name(), Set.of());
        List<RelationOption> candidates = context.tableRelations().stream()
            .filter(join -> storedJoins.isEmpty() || storedJoins.contains(join.getId()))
            .filter(join -> connects(join, fromTables, toTables))
            .filter(join -> context.columnsByTable().get(join.getFactTableId()).contains(join.getFactColumn())
                && context.columnsByTable().get(join.getDimensionTableId()).contains(join.getDimensionColumn()))
            .map(join -> {
                var fact = context.tables().get(join.getFactTableId());
                var dimension = context.tables().get(join.getDimensionTableId());
                return new RelationOption(join.getId(), join.getName(),
                    fact.getId(), fact.getSchema(), fact.getName(), join.getFactColumn(),
                    dimension.getId(), dimension.getSchema(), dimension.getName(), join.getDimensionColumn());
            })
            .toList();
        boolean mapped = !fromTables.isEmpty() && !toTables.isEmpty() && from.tableId() != null && to.tableId() != null;
        String tableRelationId = mapped && candidates.size() == 1 ? candidates.getFirst().id() : null;
        String status;
        if (!storedJoins.isEmpty()) {
            status = "EXISTING";
        } else if (!mapped) {
            status = "BLOCKED";
        } else if (candidates.isEmpty()) {
            status = "MISSING_TABLE_RELATION";
        } else if (candidates.size() > 1) {
            status = "AMBIGUOUS_TABLE_RELATION";
        } else {
            status = "READY";
        }
        return new RelationItemPreview(item.fromCode(), item.toCode(), item.name(), item.cardinality(), item.definition(),
            status, tableRelationId, candidates);
    }

    private SubjectContext loadSubjectContext(String subjectId) {
        List<SubjectTablePO> links = subjectTables.findBySubjectId(subjectId);
        List<TableInfoPO> tableList = tables.findAllById(links.stream().map(SubjectTablePO::getTableId).toList());
        Map<String, TableInfoPO> byId = tableList.stream().collect(Collectors.toMap(TableInfoPO::getId, Function.identity()));
        Map<String, Set<String>> columnsByTable = new HashMap<>();
        if (!byId.isEmpty()) {
            for (ColumnInfoPO column : columns.findByTableIdIn(byId.keySet())) {
                columnsByTable.computeIfAbsent(column.getTableId(), ignored -> new HashSet<>()).add(column.getName());
            }
        }
        var existingConcepts = concepts.findBySubjectId(subjectId).stream()
            .collect(Collectors.toMap(ConceptPO::getCode, Function.identity()));
        var existingRelations = conceptRelations.findBySubjectId(subjectId).stream()
            .collect(Collectors.groupingBy(
                po -> po.getFromConceptId() + KEY_SEPARATOR + po.getToConceptId() + KEY_SEPARATOR + po.getName(),
                Collectors.mapping(ConceptRelationPO::getTableRelationId, Collectors.toSet())));
        return new SubjectContext(byId, columnsByTable, existingConcepts, existingRelations,
            tableRelations.findBySubjectId(subjectId));
    }

    private static Set<String> candidateTableIds(ConceptItemPreview item) {
        return item == null ? Set.of() : item.candidates().stream().map(TableOption::tableId).collect(Collectors.toSet());
    }

    private boolean hasColumns(SubjectContext context, String tableId, String primaryKeyColumn, String displayColumn) {
        Set<String> names = context.columnsByTable().getOrDefault(tableId, Set.of());
        return names.contains(primaryKeyColumn) && (displayColumn == null || names.contains(displayColumn));
    }

    private static boolean connects(TableRelationPO join, Set<String> first, Set<String> second) {
        return (first.contains(join.getFactTableId()) && second.contains(join.getDimensionTableId()))
            || (second.contains(join.getFactTableId()) && first.contains(join.getDimensionTableId()));
    }

    private Map<String, OntologyTemplate> templates() {
        Map<String, OntologyTemplate> loaded = templates;
        if (loaded == null) {
            synchronized (this) {
                loaded = templates;
                if (loaded == null) {
                    loaded = loadTemplates();
                    templates = loaded;
                }
            }
        }
        return loaded;
    }

    private Map<String, OntologyTemplate> loadTemplates() {
        Map<String, OntologyTemplate> loaded = new LinkedHashMap<>();
        try {
            for (Resource resource : new PathMatchingResourcePatternResolver()
                .getResources("classpath*:ontology-templates/*.json")) {
                String key = Objects.requireNonNull(resource.getFilename()).replace(".json", "");
                String json = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                loaded.put(key, JsonUtils.fromJson(json, OntologyTemplate.class));
            }
        } catch (IOException error) {
            throw new UncheckedIOException("Failed to load ontology templates", error);
        }
        return loaded;
    }

    private OntologyTemplate requireTemplate(String key) {
        OntologyTemplate template = templates().get(key);
        if (template == null) {
            throw new DatiException(ErrorCode.SM_ONTOLOGY_TEMPLATE_NOT_FOUND, key);
        }
        return template;
    }

    private static Map<String, String> indexConceptSelections(List<ConceptSelection> selections) {
        return selections.stream().collect(Collectors.toMap(ConceptSelection::code, selection ->
            selection.tableId() == null ? "" : selection.tableId(), (first, second) -> first));
    }

    private static Map<String, String> indexRelationSelections(List<RelationSelection> selections) {
        Map<String, String> result = new HashMap<>();
        for (RelationSelection selection : selections) {
            String key = selection.fromCode() + KEY_SEPARATOR + selection.toCode() + KEY_SEPARATOR + selection.name();
            result.put(key, selection.tableRelationId() == null ? "" : selection.tableRelationId());
        }
        return result;
    }

    private static String relationKey(OntologyTemplate.RelationItem item) {
        return item.fromCode() + KEY_SEPARATOR + item.toCode() + KEY_SEPARATOR + item.name();
    }

    private static ImportItemResult skipped(String kind, String code, String name, String message) {
        return new ImportItemResult(kind, code, name, "SKIPPED", null, message);
    }

    private static ImportItemResult failed(String kind, String code, String name, DatiException error) {
        return new ImportItemResult(kind, code, name, "FAILED", null, error.getMessage());
    }

    private record SubjectContext(Map<String, TableInfoPO> tables, Map<String, Set<String>> columnsByTable,
                                  Map<String, ConceptPO> existingConcepts,
                                  Map<String, Set<String>> existingRelations, List<TableRelationPO> tableRelations) {}
}
