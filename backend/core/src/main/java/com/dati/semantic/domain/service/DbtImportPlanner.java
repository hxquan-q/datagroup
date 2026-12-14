package com.dati.semantic.domain.service;

import com.dati.common.JsonUtils;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.repository.po.MetricPO;
import com.dati.semantic.repository.po.TableRelationPO;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.dati.semantic.domain.service.DbtImportService.*;

final class DbtImportPlanner {
    private static final YAMLMapper YAML = YAMLMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");
    private static final Pattern METRIC_CODE = Pattern.compile("[a-z][a-z0-9_]{0,127}");
    private static final Pattern REF = Pattern.compile("ref\\(\\s*(['\"])([A-Za-z_][A-Za-z0-9_]{0,127})\\1\\s*\\)");
    private static final Set<String> COMMON = Set.of("name", "description", "label", "meta");
    private static final Set<String> GRAINS = Set.of("day", "week", "month");

    private final List<TableInfoPO> tables;
    private final Map<String, Set<String>> columns;
    private final List<MetricPO> existingMetrics;
    private final List<TableRelationPO> existingRelations;

    DbtImportPlanner(List<TableInfoPO> tables, List<ColumnInfoPO> columns,
                     List<MetricPO> existingMetrics, List<TableRelationPO> existingRelations) {
        this.tables = tables;
        this.columns = columns.stream().collect(Collectors.groupingBy(ColumnInfoPO::getTableId,
            Collectors.mapping(ColumnInfoPO::getName, Collectors.toSet())));
        this.existingMetrics = existingMetrics;
        this.existingRelations = existingRelations;
    }

    List<Draft> plan(String yaml) {
        Map<?, ?> doc;
        try {
            Object parsed = YAML.readValue(yaml, Object.class);
            if (!(parsed instanceof Map<?, ?> map)) throw invalid("DBT_INVALID_YAML");
            doc = map;
        } catch (JacksonException e) {
            throw invalid("DBT_INVALID_YAML");
        }
        if (!doc.containsKey("semantic_models") && !doc.containsKey("metrics")) throw invalid("DBT_INVALID_YAML");
        var models = entries(doc, "semantic_models").stream().map(this::readModel).toList();
        var metrics = entries(doc, "metrics");
        if (models.size() + metrics.size() > MAX_SELECTION) throw invalid("DBT_TOO_MANY_ITEMS");
        Map<String, List<Model>> modelNames = models.stream().collect(Collectors.groupingBy(Model::name));
        models.forEach(model -> {
            if (modelNames.get(model.name()).size() > 1) {
                var duplicate = issue("DUPLICATE_NAME", model.name(), "Semantic model name occurs more than once.");
                model.baseIssues().add(duplicate);
                model.issues().add(duplicate);
            }
        });
        var drafts = new ArrayList<Draft>();
        for (Object key : doc.keySet()) {
            if (!Set.of("version", "semantic_models", "metrics").contains(key)) {
                drafts.add(draft("root:" + key, Kind.MODEL, String.valueOf(key), List.of(), List.of(
                    issue("UNSUPPORTED_FIELD", String.valueOf(key), "Only semantic_models and metrics can be imported."))));
            }
        }
        for (Model model : models) {
            drafts.add(draft("model:" + model.name(), Kind.MODEL, model.name(), model.bindings(), model.issues()));
        }
        Map<String, List<Map<?, ?>>> metricsByCode = metrics.stream()
            .collect(Collectors.groupingBy(entry -> text(entry, "name")));
        Map<String, Long> labels = metrics.stream().collect(Collectors.groupingBy(
            entry -> label(entry).toLowerCase(Locale.ROOT), Collectors.counting()));
        for (var metric : metrics) drafts.add(metric(metric, models, metricsByCode, labels));
        drafts.addAll(relationships(models));
        return List.copyOf(drafts);
    }

    private Model readModel(Map<?, ?> input) {
        String name = text(input, "name");
        var issues = new ArrayList<Issue>();
        if (!identifier(name)) issues.add(issue("INVALID_NAME", name, "Expected a semantic model identifier."));
        checkKeys(input, Set.of("model", "defaults", "dimensions", "entities", "measures"), name, issues);
        String source = text(input, "model");
        var table = bindTable(source, issues);
        var defaults = optionalMap(input, "defaults", name, issues);
        checkKeys(defaults, Set.of("agg_time_dimension"), name, issues);
        checkTimeDimension(defaults, name, issues);
        var bindings = new ArrayList<Binding>();
        if (table != null) bindings.add(binding("model", table, null));
        List<Field> dimensions = readFields(input, "dimensions", table);
        List<Field> measures = readFields(input, "measures", table);
        List<Field> entities = readFields(input, "entities", table);
        var modelIssues = new ArrayList<>(issues);
        for (var fields : List.of(dimensions, measures, entities)) {
            for (Field field : fields) {
                issues.addAll(field.issues());
                if (field.column() != null) bindings.add(binding(field.name(), table, field.column()));
            }
        }
        return new Model(name, table, text(defaults, "agg_time_dimension"), dimensions, measures, entities, bindings, modelIssues, issues);
    }

    private List<Field> readFields(Map<?, ?> input, String key, TableInfoPO table) {
        var names = new HashSet<String>();
        var fields = new ArrayList<Field>();
        for (var field : entries(input, key)) {
            String name = text(field, "name");
            var issues = new ArrayList<Issue>();
            if (!identifier(name) || !names.add(name)) {
                issues.add(issue("INVALID_OR_DUPLICATE_FIELD", name, "Expected a unique field identifier within its model."));
            }
            String type = text(field, "measures".equals(key) ? "agg" : "type");
            String grain = "";
            String timeDimension = "";
            switch (key) {
                case "dimensions" -> {
                    checkKeys(field, Set.of("type", "expr", "type_params"), name, issues);
                    var params = optionalMap(field, "type_params", name, issues);
                    if ("time".equals(type)) {
                        checkKeys(params, Set.of("time_granularity"), name, issues);
                        grain = text(params, "time_granularity");
                        if (!GRAINS.contains(grain)) {
                            issues.add(issue("UNSUPPORTED_TIME_GRAIN", name, "Only day, week and month time dimensions are supported."));
                        }
                    } else if (!"categorical".equals(type) || !params.isEmpty()) {
                        issues.add(issue("UNSUPPORTED_DIMENSION", name, "Expected a categorical or supported time dimension."));
                    }
                }
                case "measures" -> {
                    checkKeys(field, Set.of("agg", "expr", "agg_time_dimension"), name, issues);
                    checkTimeDimension(field, name, issues);
                    timeDimension = text(field, "agg_time_dimension");
                    if (!Set.of("sum", "count", "count_distinct", "avg", "min", "max").contains(type)) {
                        issues.add(issue("UNSUPPORTED_AGGREGATION", name, "Measure aggregation cannot be converted."));
                    }
                }
                case "entities" -> {
                    checkKeys(field, Set.of("type", "expr"), name, issues);
                    if (!Set.of("foreign", "primary", "unique").contains(type)) {
                        issues.add(issue("UNSUPPORTED_ENTITY", name, "Expected a foreign, primary or unique entity."));
                    }
                }
                default -> throw new IllegalArgumentException(key);
            }
            String expression = field.containsKey("expr") ? String.valueOf(field.get("expr")) : name;
            boolean countRows = "measures".equals(key) && "count".equals(type) && "1".equals(expression);
            String column = countRows ? null : bindColumn(table, expression, issues);
            fields.add(new Field(name, type, column, grain, timeDimension, countRows, issues));
        }
        Set<String> duplicates = fields.stream().collect(Collectors.groupingBy(Field::name, Collectors.counting()))
            .entrySet().stream().filter(entry -> entry.getValue() > 1).map(Map.Entry::getKey).collect(Collectors.toSet());
        fields.stream().filter(field -> duplicates.contains(field.name())).forEach(field ->
            field.issues().add(issue("DUPLICATE_FIELD", field.name(), "Field name occurs more than once.")));
        return fields;
    }

    private Draft metric(Map<?, ?> input, List<Model> models, Map<String, List<Map<?, ?>>> metricsByCode,
                         Map<String, Long> labels) {
        String code = text(input, "name");
        String name = label(input);
        var issues = new ArrayList<Issue>();
        if (!METRIC_CODE.matcher(code).matches() || name.length() > 64 || text(input, "description").length() > 1024) {
            issues.add(issue("INVALID_METRIC_NAME", code, "Expected a lowercase metric code and a label of at most 64 characters."));
        }
        if (metricsByCode.get(code).size() > 1 || labels.get(name.toLowerCase(Locale.ROOT)) > 1) {
            issues.add(issue("DUPLICATE_NAME", code, "Metric code or display name occurs more than once in the document."));
        }
        var components = components(input, models, metricsByCode, issues);
        var bindings = new ArrayList<Binding>();
        Metric target = null;
        if (!components.isEmpty()) {
            Model model = components.getFirst().model();
            bindings.addAll(model.bindings().stream().filter(binding -> "model".equals(binding.field())).toList());
            for (var dimension : model.dimensions()) {
                issues.addAll(dimension.issues());
                if (dimension.column() != null) bindings.add(binding(dimension.name(), model.table(), dimension.column()));
            }
            for (Component component : components) {
                issues.addAll(component.measure().issues());
                if (component.measure().column() != null) {
                    bindings.add(binding(component.measure().name(), component.model().table(), component.measure().column()));
                }
            }
            var timeDimensions = model.dimensions().stream().filter(field -> "time".equals(field.type())).toList();
            Field time = timeDimension(components.getFirst(), timeDimensions, issues);
            if (components.size() == 2 && (model != components.getLast().model()
                || !Objects.equals(time, timeDimension(components.getLast(), timeDimensions, issues)))) {
                issues.add(issue("INCOMPATIBLE_RATIO", code, "Ratio inputs must use the same semantic model and time dimension."));
            }
            if (timeDimensions.size() > 1) {
                issues.add(issue("UNSUPPORTED_TIME_DIMENSIONS", code, "The target metric can bind only one time dimension."));
            }
            if (issues.isEmpty() && model.table() != null) {
                target = toMetric(input, model, time, components);
            }
        }
        var existingByCode = existingMetrics.stream().filter(metric -> code.equalsIgnoreCase(metric.getCode())).toList();
        boolean nameConflict = existingMetrics.stream().anyMatch(metric ->
            name.equalsIgnoreCase(metric.getName()) && !code.equalsIgnoreCase(metric.getCode()));
        MetricPO existing = existingByCode.size() == 1 ? existingByCode.getFirst() : null;
        if (nameConflict || existingByCode.size() > 1) {
            issues.add(issue("EXISTING_NAME_CONFLICT", name, "An existing metric has this name with a different code, or the code is ambiguous."));
        }
        if (existing != null && existing.getPermissionDimension() != null && !existing.getPermissionDimension().isBlank()) {
            issues.add(issue("EXISTING_GOVERNED_METRIC", code, "A metric with a row-permission mapping must be updated manually."));
        }
        if (existing != null && existing.getParameters() != null && !existing.getParameters().isEmpty()) {
            issues.add(issue("EXISTING_PARAMETERIZED_METRIC", code,
                "dbt cannot port local metric parameters automatically; update this metric manually."));
        }
        String id = "metric:" + code;
        if (!issues.isEmpty() || target == null) return draft(id, Kind.METRIC, name, bindings, issues);
        if (existing != null) {
            target.setAliases(null);
            target.setTimeout(null);
            target.setMaxRows(null);
            if (existing.getFirstPassDedup() != null) {
                issues.add(issue("FIRST_PASS_DEDUP_REMOVED", code, "Replacing this metric removes its first-pass deduplication rule:"));
            }
        }
        return new Draft(new Item(id, Kind.METRIC, name, existing == null ? Status.NEW : Status.UPDATE,
            existing == null ? null : existing.getId(), existing == null ? null : existing.getRevision(),
            List.copyOf(bindings), List.copyOf(issues), existing == null ? List.of() : changes(existing, target)),
            target, null);
    }

    private List<Component> components(Map<?, ?> input, List<Model> models, Map<String, List<Map<?, ?>>> metricsByCode,
                                       List<Issue> issues) {
        String code = text(input, "name");
        String type = text(input, "type");
        if ("simple".equals(type)) {
            var simple = simple(input, models, issues);
            return simple == null ? List.of() : List.of(simple);
        }
        checkKeys(input, Set.of("type", "type_params"), code, issues);
        if (!"ratio".equals(type)) {
            issues.add(issue("UNSUPPORTED_METRIC_TYPE", code, "Only simple and compatible ratio metrics can be imported."));
            return List.of();
        }
        var params = optionalMap(input, "type_params", code, issues);
        checkKeys(params, Set.of("numerator", "denominator"), code, issues);
        var numerator = ratioInput(params.get("numerator"), models, metricsByCode, issues);
        var denominator = ratioInput(params.get("denominator"), models, metricsByCode, issues);
        if (numerator == null || denominator == null) return List.of();
        return List.of(numerator, denominator);
    }

    private Component ratioInput(Object reference, List<Model> models, Map<String, List<Map<?, ?>>> metricsByCode, List<Issue> issues) {
        String name = referenceName(reference, issues);
        var candidates = metricsByCode.getOrDefault(name, List.of());
        if (candidates.size() != 1 || !"simple".equals(text(candidates.getFirst(), "type"))) {
            issues.add(issue("UNSUPPORTED_RATIO_INPUT", name, "Each ratio input must reference one simple metric in this document."));
            return null;
        }
        return simple(candidates.getFirst(), models, issues);
    }

    private Component simple(Map<?, ?> input, List<Model> models, List<Issue> issues) {
        String code = text(input, "name");
        checkKeys(input, Set.of("type", "type_params"), code, issues);
        var params = optionalMap(input, "type_params", code, issues);
        checkKeys(params, Set.of("measure"), code, issues);
        String measureName = referenceName(params.get("measure"), issues);
        List<Component> matches = models.stream().flatMap(model -> model.measures().stream()
            .filter(measure -> measureName.equals(measure.name())).map(measure -> new Component(model, measure))).toList();
        if (matches.size() != 1) {
            issues.add(issue("UNRESOLVED_MEASURE", measureName, "Expected one named measure in the supplied semantic models."));
            return null;
        }
        var match = matches.getFirst();
        issues.addAll(match.model().baseIssues());
        return match;
    }

    private Field timeDimension(Component component, List<Field> dimensions, List<Issue> issues) {
        String dimension = component.measure().timeDimension();
        if (dimension.isBlank()) dimension = component.model().timeDimension();
        if (dimension.isBlank()) return dimensions.size() == 1 ? dimensions.getFirst() : null;
        String name = dimension;
        return dimensions.stream().filter(field -> name.equals(field.name())).findFirst().orElseGet(() -> {
            issues.add(issue("UNBOUND_TIME_DIMENSION", name, "Aggregation time dimension is not declared as a time dimension."));
            return null;
        });
    }

    private Metric toMetric(Map<?, ?> input, Model model, Field time, List<Component> components) {
        var target = new Metric();
        target.setCode(text(input, "name"));
        target.setName(label(input));
        target.setDescription(text(input, "description"));
        target.setFactTableName(model.table().getName());
        target.setFactSchema(Objects.toString(model.table().getSchema(), ""));
        target.setTimeField(time == null ? "" : time.column());
        target.setGrain(time == null ? "" : time.grain());
        target.setTimeZone("UTC");
        target.setSqlTemplate("");
        target.setMeasureExpression(components.size() == 1 ? aggregate(components.getFirst().measure()) : "");
        target.setNumeratorExpression(components.size() == 2 ? aggregate(components.getFirst().measure()) : "");
        target.setDenominatorExpression(components.size() == 2 ? aggregate(components.getLast().measure()) : "");
        var dimensions = model.dimensions().stream().filter(field -> "categorical".equals(field.type())).map(field -> {
            var mapping = new MetricDimension();
            mapping.setName(field.name());
            mapping.setSchema(model.table().getSchema());
            mapping.setTableName(model.table().getName());
            mapping.setColumn(field.column());
            return mapping;
        }).toList();
        target.setDimensionMappings(dimensions);
        target.setAllowedDimensions(dimensions.stream().map(MetricDimension::getName).toList());
        return target;
    }

    private String aggregate(Field measure) {
        if (measure.countRows()) return "COUNT(1)";
        if ("count_distinct".equals(measure.type())) return "COUNT(DISTINCT f." + measure.column() + ")";
        return measure.type().toUpperCase(Locale.ROOT) + "(f." + measure.column() + ")";
    }

    private List<Draft> relationships(List<Model> models) {
        var result = new ArrayList<Draft>();
        for (Model fact : models) {
            for (Field foreign : fact.entities()) {
                if (!"foreign".equals(foreign.type())) continue;
                List<Component> targets = models.stream().filter(other -> other != fact)
                    .flatMap(other -> other.entities().stream().filter(entity ->
                        foreign.name().equals(entity.name()) && Set.of("primary", "unique").contains(entity.type()))
                        .map(entity -> new Component(other, entity))).toList();
                String prefix = "relation:" + fact.name() + ":" + foreign.name();
                if (targets.size() != 1) {
                    var issue = targets.isEmpty()
                        ? issue("UNBOUND_ENTITY", foreign.name(), "No matching primary or unique entity is declared.")
                        : issue("AMBIGUOUS_ENTITY", foreign.name(), "Multiple primary or unique entities match this foreign entity.");
                    result.add(draft(prefix, Kind.RELATION, foreign.name(), List.of(), List.of(issue)));
                } else {
                    result.add(relationship(fact, foreign, targets.getFirst(), prefix));
                }
                if (result.size() > MAX_SELECTION) throw invalid("DBT_TOO_MANY_ITEMS");
            }
        }
        var pairs = result.stream().filter(draft -> draft.relation() != null)
            .collect(Collectors.groupingBy(draft -> List.of(draft.relation().getFactTableId(), draft.relation().getDimensionTableId())
                .stream().sorted().toList(), Collectors.counting()));
        return result.stream().map(draft -> {
            if (draft.relation() == null) return draft;
            var pair = List.of(draft.relation().getFactTableId(), draft.relation().getDimensionTableId()).stream().sorted().toList();
            if (pairs.get(pair) == 1) return draft;
            return draft(draft.item().id(), Kind.RELATION, draft.item().name(), draft.item().bindings(), List.of(
                issue("AMBIGUOUS_ENTITY", draft.item().name(), "Multiple imported joins connect the same two tables.")));
        }).toList();
    }

    private Draft relationship(Model fact, Field foreign, Component target, String prefix) {
        Model dimension = target.model();
        Field key = target.measure();
        var name = fact.name() + " → " + dimension.name() + " (" + foreign.name() + ")";
        var id = prefix + ":" + dimension.name();
        var bindings = new ArrayList<Binding>();
        if (foreign.column() != null) bindings.add(binding("foreign", fact.table(), foreign.column()));
        if (key.column() != null) bindings.add(binding(key.type(), dimension.table(), key.column()));
        var issues = new ArrayList<>(fact.baseIssues());
        issues.addAll(dimension.baseIssues());
        issues.addAll(foreign.issues());
        issues.addAll(key.issues());
        if (!issues.isEmpty()) return draft(id, Kind.RELATION, name, bindings, issues);
        String factId = fact.table().getId();
        String dimensionId = dimension.table().getId();
        if (factId.equals(dimensionId)) {
            return draft(id, Kind.RELATION, name, bindings, List.of(
                issue("SELF_RELATION", foreign.name(), "A self join cannot be represented as a governed relation.")));
        }
        List<TableRelationPO> touching = existingRelations.stream().filter(relation ->
            (factId.equals(relation.getFactTableId()) && dimensionId.equals(relation.getDimensionTableId()))
                || (dimensionId.equals(relation.getFactTableId()) && factId.equals(relation.getDimensionTableId()))).toList();
        TableRelationPO existing = touching.size() == 1 ? touching.getFirst() : null;
        if (!touching.isEmpty() && (existing == null || !factId.equals(existing.getFactTableId())
            || !foreign.column().equals(existing.getFactColumn()) || !key.column().equals(existing.getDimensionColumn())
            || !"MANY_TO_ONE".equals(existing.getCardinality()))) {
            return draft(id, Kind.RELATION, name, bindings, List.of(
                issue("EXISTING_JOIN_CONFLICT", foreign.name(), "An incompatible relation already connects these tables.")));
        }
        var relation = new TableRelation();
        relation.setFactTableId(factId);
        relation.setFactColumn(foreign.column());
        relation.setDimensionTableId(dimensionId);
        relation.setDimensionColumn(key.column());
        relation.setCardinality("MANY_TO_ONE");
        return new Draft(new Item(id, Kind.RELATION, name, existing == null ? Status.NEW : Status.UPDATE,
            existing == null ? null : existing.getId(), existing == null ? null : existing.getRevision(),
            List.copyOf(bindings), List.of(), List.of()), null, relation);
    }

    private TableInfoPO bindTable(String source, List<Issue> issues) {
        var ref = REF.matcher(source);
        String target = ref.matches() ? ref.group(2) : source;
        String[] parts = target.split("\\.", -1);
        if (parts.length > 2 || List.of(parts).stream().anyMatch(part -> !identifier(part))) {
            issues.add(issue("UNSUPPORTED_MODEL_REFERENCE", source, "Use a literal table, schema.table or ref('table'). Jinja and SQL are not executed."));
            return null;
        }
        List<TableInfoPO> matches = tables.stream()
            .filter(table -> parts[parts.length - 1].equals(table.getName()))
            .filter(table -> parts.length == 1 || parts[0].equals(table.getSchema())).toList();
        if (matches.size() != 1) {
            issues.add(issue("UNBOUND_TABLE", source, "Expected one matching table already attached to the target subject."));
            return null;
        }
        TableInfoPO table = matches.getFirst();
        if (table.getSchema() != null && !table.getSchema().isEmpty() && !identifier(table.getSchema())) {
            issues.add(issue("UNSUPPORTED_MODEL_REFERENCE", source, "The bound schema is not a supported SQL identifier."));
            return null;
        }
        return table;
    }

    private String bindColumn(TableInfoPO table, String expression, List<Issue> issues) {
        if (!identifier(expression)) {
            issues.add(issue("UNSUPPORTED_EXPRESSION", expression, "Only literal column identifiers and count of 1 are supported."));
            return null;
        }
        if (table == null || !columns.getOrDefault(table.getId(), Set.of()).contains(expression)) {
            issues.add(issue("UNBOUND_COLUMN", expression, "Column is not present in the bound subject table metadata."));
            return null;
        }
        return expression;
    }

    private static String referenceName(Object value, List<Issue> issues) {
        if (value instanceof String name) return name;
        if (value instanceof Map<?, ?> map) {
            checkKeys(map, Set.of(), text(map, "name"), issues);
            return text(map, "name");
        }
        return "";
    }

    private static List<Map<?, ?>> entries(Map<?, ?> input, String key) {
        if (!input.containsKey(key)) return List.of();
        if (!(input.get(key) instanceof List<?> list) || list.size() > MAX_SELECTION) throw invalid("DBT_INVALID_YAML");
        var entries = new ArrayList<Map<?, ?>>();
        for (Object element : list) {
            if (!(element instanceof Map<?, ?> map)) throw invalid("DBT_INVALID_YAML");
            entries.add(map);
        }
        return entries;
    }

    private static Map<?, ?> optionalMap(Map<?, ?> input, String key, String name, List<Issue> issues) {
        if (!input.containsKey(key)) return Map.of();
        if (input.get(key) instanceof Map<?, ?> map) return map;
        issues.add(issue("INVALID_FIELD", name + "." + key, "Expected a YAML mapping."));
        return Map.of();
    }

    private static void checkKeys(Map<?, ?> input, Set<String> supported, String name, List<Issue> issues) {
        for (Object key : input.keySet()) {
            if (!(key instanceof String text) || (!supported.contains(text) && !COMMON.contains(text))) {
                issues.add(issue("UNSUPPORTED_FIELD", name + "." + key, "This configuration cannot be represented in the target."));
            }
        }
    }

    private static void checkTimeDimension(Map<?, ?> input, String name, List<Issue> issues) {
        if (input.containsKey("agg_time_dimension") && !identifier(text(input, "agg_time_dimension"))) {
            issues.add(issue("INVALID_TIME_DIMENSION", name, "Expected a named aggregation time dimension."));
        }
    }

    private static Draft draft(String id, Kind kind, String name, List<Binding> bindings, List<Issue> issues) {
        Status status;
        if (issues.isEmpty()) status = Status.BOUND;
        else if (issues.stream().anyMatch(issue -> issue.code().startsWith("EXISTING_") || issue.code().startsWith("DUPLICATE_")
            || "AMBIGUOUS_ENTITY".equals(issue.code()))) status = Status.CONFLICT;
        else if (issues.stream().allMatch(issue -> issue.code().startsWith("UNBOUND_"))) status = Status.UNBOUND;
        else status = Status.UNSUPPORTED;
        return new Draft(new Item(id, kind, name, status, null, null, List.copyOf(bindings),
            issues.stream().distinct().toList(), List.of()), null, null);
    }

    /**
     * Compares the fields the patch sets with the stored metric; a null patch field keeps its stored value.
     * Mappings are replaced as a whole list, and an applied update always removes the first-pass rule.
     */
    private static List<Change> changes(MetricPO existing, Metric target) {
        var changes = new ArrayList<Change>();
        change(changes, "name", existing.getName(), target.getName());
        change(changes, "description", existing.getDescription(), target.getDescription());
        change(changes, "fact_schema", existing.getFactSchema(), target.getFactSchema());
        change(changes, "fact_table_name", existing.getFactTableName(), target.getFactTableName());
        change(changes, "time_field", existing.getTimeField(), target.getTimeField());
        change(changes, "grain", existing.getGrain(), target.getGrain());
        change(changes, "time_zone", existing.getTimeZone(), target.getTimeZone());
        change(changes, "sql_template", existing.getSqlTemplate(), target.getSqlTemplate());
        change(changes, "measure_expression", existing.getMeasureExpression(), target.getMeasureExpression());
        change(changes, "numerator_expression", existing.getNumeratorExpression(), target.getNumeratorExpression());
        change(changes, "denominator_expression", existing.getDenominatorExpression(), target.getDenominatorExpression());
        change(changes, "allowed_dimensions", joined(existing.getAllowedDimensions()), joined(target.getAllowedDimensions()));
        change(changes, "dimension_mappings", mappings(existing.getDimensionMappings()),
            mappings(target.getDimensionMappings()));
        if (existing.getFirstPassDedup() != null) {
            changes.add(new Change("first_pass_dedup", JsonUtils.toJson(existing.getFirstPassDedup()), null));
        }
        return List.copyOf(changes);
    }

    private static void change(List<Change> changes, String field, String before, String after) {
        if (after == null) return;
        String stored = before == null || before.isBlank() ? null : before;
        String next = after.isBlank() ? null : after;
        if (!Objects.equals(stored, next)) changes.add(new Change(field, stored, next));
    }

    private static String joined(List<String> values) {
        return values == null ? "" : String.join(", ", values);
    }

    private static String mappings(List<MetricDimension> values) {
        if (values == null) return "";
        return values.stream().map(mapping -> mapping.getName() + " → " + Stream.of(mapping.getSchema(),
                mapping.getTableName(), mapping.getColumn()).filter(part -> part != null && !part.isBlank())
                .collect(Collectors.joining("."))
                + (mapping.getDescription() == null || mapping.getDescription().isBlank()
                    ? "" : " (" + mapping.getDescription() + ")"))
            .collect(Collectors.joining("; "));
    }

    private static Binding binding(String field, TableInfoPO table, String column) {
        return new Binding(field, table.getId(), table.getSchema(), table.getName(), column);
    }

    private static Issue issue(String code, String reference, String reason) {
        return new Issue(code, reference, reason);
    }

    private static boolean identifier(String value) {
        return IDENTIFIER.matcher(value).matches();
    }

    private static String text(Map<?, ?> map, String key) {
        return map.get(key) instanceof String value ? value.strip() : "";
    }

    private static String label(Map<?, ?> map) {
        String label = text(map, "label");
        return label.isBlank() ? text(map, "name") : label;
    }

    private record Model(String name, TableInfoPO table, String timeDimension, List<Field> dimensions, List<Field> measures,
                         List<Field> entities, List<Binding> bindings, List<Issue> baseIssues, List<Issue> issues) {}
    private record Field(String name, String type, String column, String grain, String timeDimension,
                         boolean countRows, List<Issue> issues) {}
    private record Component(Model model, Field measure) {}
}
