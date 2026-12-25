package com.dati.semantic.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.domain.service.AdminAuditService;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.MetricParameter;
import com.dati.semantic.domain.model.Term;
import com.dati.semantic.repository.dao.TermDAO;
import com.dati.semantic.domain.model.TableRelation;
import com.dati.semantic.repository.dao.SubjectDAO;
import com.dati.semantic.repository.dao.TableRelationDAO;
import com.dati.semantic.repository.po.TableRelationPO;
import com.dati.semantic.repository.po.SubjectPO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.semantic.repository.dao.MetricDAO;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Round-trips metric definitions of a subject as a YAML document so they can be
 * version-controlled, reviewed and applied through Git workflows. Import upserts by
 * metric code inside the subject: existing codes are updated, new codes are created.
 * Import uses merge semantics: keys absent from the YAML keep their stored values;
 * clearing a field deliberately is a console operation. All entries flow through
 * MetricService so validation and permission checks apply.
 */
@Service
@RequiredArgsConstructor
public class MetricGitopsService {

    private final MetricService metricService;
    private final MetricDAO metricDAO;
    private final TermService termService;
    private final TermDAO termDAO;
    private final TableRelationService tableRelationService;
    private final TableInfoDAO tableInfoDAO;
    private final SubjectDAO subjectDAO;
    private final TableRelationDAO tableRelationDAO;
    private final com.dati.permission.domain.service.PermissionService permissionService;
    private final AdminAuditService adminAuditService;

    public record ImportResult(int created, int updated, List<String> codes) {
    }

    public String exportYaml(String subjectId) {
        List<Metric> metrics = metricService.getMetrics(subjectId, null, Pageable.unpaged()).getContent();
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("version", 1);
        doc.put("subject", subjectId);
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Metric metric : metrics) {
            entries.add(toYamlEntry(metric));
        }
        doc.put("metrics", entries);
        List<Map<String, Object>> termEntries = new ArrayList<>();
        for (Term term : termService.getTermsBySubject(subjectId, null, Pageable.unpaged()).getContent()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            put(entry, "name", term.getName());
            put(entry, "description", term.getDescription());
            entry.put("aliases", term.getAliases() == null ? List.of() : term.getAliases());
            termEntries.add(entry);
        }
        doc.put("terms", termEntries);
        List<Map<String, Object>> relationEntries = new ArrayList<>();
        for (TableRelation relation : tableRelationService.getRelations(subjectId, Pageable.unpaged()).getContent()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            putTableReference(entry, "fact", relation.getFactTableId());
            put(entry, "fact_column", relation.getFactColumn());
            putTableReference(entry, "dimension", relation.getDimensionTableId());
            put(entry, "dimension_column", relation.getDimensionColumn());
            put(entry, "cardinality", relation.getCardinality());
            put(entry, "owner", relation.getOwner());
            put(entry, "description", relation.getDescription());
            relationEntries.add(entry);
        }
        doc.put("relations", relationEntries);
        String yaml = YAMLMapper.shared().writeValueAsString(doc);
        String subjectName = subjectDAO.findById(subjectId).map(SubjectPO::getName).orElse(null);
        adminAuditService.recordInNewTransaction(AuditTargetType.SUBJECT, subjectId, subjectName,
            AuditAction.EXPORT, null, Map.of("format", "metric-yaml"));
        return yaml;
    }

    @Transactional
    public ImportResult importYaml(String subjectId, String yaml) {
        SubjectPO importSubject = subjectDAO.findById(subjectId)
            .orElseThrow(() -> new DatiException(ErrorCode.SM_SUBJECT_NOT_FOUND, subjectId));
        permissionService.requireCurrentUser(com.dati.permission.domain.model.ResourceType.SUBJECT,
            subjectId, com.dati.permission.domain.model.Permission.EDIT, importSubject.getCreatedBy());
        Object parsed;
        try {
            parsed = YAMLMapper.shared().readValue(yaml, Object.class);
        } catch (JacksonException e) {
            throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
        }
        if (!(parsed instanceof Map<?, ?> doc)
            || !(doc.containsKey("metrics") || doc.containsKey("terms") || doc.containsKey("relations"))) {
            throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
        }
        List<?> metrics = section(doc, "metrics");
        List<?> terms = section(doc, "terms");
        List<?> relations = section(doc, "relations");
        int created = 0;
        int updated = 0;
        List<String> codes = new ArrayList<>();
        for (Object entry : terms) {
            if (!(entry instanceof Map<?, ?> item) || item.get("name") == null) {
                throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
            }
            Term term = new Term();
            term.setName(str(item.get("name")));
            term.setDescription(str(item.get("description")));
            term.setAliases(item.containsKey("aliases") ? strList(item.get("aliases")) : null);
            codes.add("term:" + term.getName());
            var matches = termDAO.findTop2BySubjectIdAndName(subjectId, term.getName());
            if (matches.size() > 1) {
                throw new DatiException(ErrorCode.SM_GITOPS_AMBIGUOUS_KEY, term.getName());
            }
            if (!matches.isEmpty()) {
                termService.updateTerm(matches.getFirst().getId(), term);
                updated++;
            } else {
                term.setSubjectId(subjectId);
                termService.createTerm(term);
                created++;
            }
        }
        if (!relations.isEmpty()) {
            List<TableInfoPO> tables = tableInfoDAO.findByDataSourceId(importSubject.getDatasourceId());
            List<TableRelationPO> existingRelations = tableRelationDAO.findBySubjectId(subjectId);
            for (Object entry : relations) {
                if (!(entry instanceof Map<?, ?> item)) {
                    throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
                }
                TableRelation relation = new TableRelation();
                relation.setFactTableId(tableIdOf(tables, item, "fact"));
                relation.setFactColumn(str(item.get("fact_column")));
                relation.setDimensionTableId(tableIdOf(tables, item, "dimension"));
                relation.setDimensionColumn(str(item.get("dimension_column")));
                relation.setCardinality(str(item.get("cardinality")));
                relation.setOwner(str(item.get("owner")));
                relation.setDescription(str(item.get("description")));
                codes.add("relation:" + item.get("fact_table") + "." + relation.getFactColumn()
                    + "->" + item.get("dimension_table") + "." + relation.getDimensionColumn());
                TableRelationPO existingRelation = existingRelations.stream()
                    .filter(candidate -> relation.getFactTableId().equals(candidate.getFactTableId())
                        && relation.getDimensionTableId().equals(candidate.getDimensionTableId())
                        && java.util.Objects.equals(relation.getFactColumn(), candidate.getFactColumn())
                        && java.util.Objects.equals(relation.getDimensionColumn(), candidate.getDimensionColumn()))
                    .findFirst().orElse(null);
                if (existingRelation != null) {
                    tableRelationService.updateRelation(existingRelation.getId(), relation);
                    updated++;
                } else {
                    tableRelationService.createRelation(subjectId, relation);
                    created++;
                }
            }
        }
        for (Object entry : metrics) {
            if (!(entry instanceof Map<?, ?> item)) {
                throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
            }
            Metric metric = fromYamlEntry(item);
            if (metric.getCode() == null || metric.getCode().isBlank()) {
                throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
            }
            codes.add(metric.getCode());
            var existing = metricDAO.findBySubjectIdAndCode(subjectId, metric.getCode());
            if (existing.isPresent()) {
                metricService.updateMetric(existing.get().getId(), metric);
                updated++;
            } else {
                if (metric.getTimeout() == null) {
                    metric.setTimeout(30);
                }
                if (metric.getMaxRows() == null) {
                    metric.setMaxRows(1000);
                }
                metricService.createMetric(subjectId, metric);
                created++;
            }
        }
        return new ImportResult(created, updated, codes);
    }

    private static List<?> section(Map<?, ?> document, String key) {
        if (!document.containsKey(key)) return List.of();
        if (document.get(key) instanceof List<?> entries) return entries;
        throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
    }

    private Map<String, Object> toYamlEntry(Metric metric) {
        Map<String, Object> entry = new LinkedHashMap<>();
        put(entry, "code", metric.getCode());
        put(entry, "name", metric.getName());
        put(entry, "description", metric.getDescription());
        entry.put("aliases", metric.getAliases() == null ? List.of() : metric.getAliases());
        put(entry, "owner", metric.getOwner());
        put(entry, "grain", metric.getGrain());
        put(entry, "time_field", metric.getTimeField());
        put(entry, "time_zone", metric.getTimeZone());
        entry.put("allowed_dimensions",
            metric.getAllowedDimensions() == null ? List.of() : metric.getAllowedDimensions());
        {
            List<Map<String, Object>> dims = new ArrayList<>();
            for (MetricDimension dim : metric.getDimensionMappings() == null ? List.<MetricDimension>of() : metric.getDimensionMappings()) {
                Map<String, Object> d = new LinkedHashMap<>();
                put(d, "name", dim.getName());
                put(d, "schema", dim.getSchema());
                put(d, "table_name", dim.getTableName());
                put(d, "column", dim.getColumn());
                put(d, "description", dim.getDescription());
                dims.add(d);
            }
            entry.put("dimensions", dims);
        }
        put(entry, "measure_expression", metric.getMeasureExpression());
        put(entry, "numerator_expression", metric.getNumeratorExpression());
        put(entry, "denominator_expression", metric.getDenominatorExpression());
        if (metric.getFirstPassDedup() != null) {
            entry.put("first_pass_dedup", JsonUtils.fromJson(JsonUtils.toJson(metric.getFirstPassDedup()), Map.class));
        }
        put(entry, "permission_dimension", metric.getPermissionDimension());
        put(entry, "fact_schema", metric.getFactSchema());
        put(entry, "fact_table_name", metric.getFactTableName());
        put(entry, "sql_template", metric.getSqlTemplate());
        {
            List<Map<String, Object>> params = new ArrayList<>();
            for (MetricParameter param : metric.getParameters() == null ? List.<MetricParameter>of() : metric.getParameters()) {
                Map<String, Object> prm = new LinkedHashMap<>();
                put(prm, "name", param.getName());
                put(prm, "type", param.getType());
                prm.put("required", param.isRequired());
                put(prm, "default_value", param.getDefaultValue());
                put(prm, "description", param.getDescription());
                params.add(prm);
            }
            entry.put("parameters", params);
        }
        entry.put("timeout", metric.getTimeout());
        entry.put("max_rows", metric.getMaxRows());
        return entry;
    }

    @SuppressWarnings("unchecked")
    private Metric fromYamlEntry(Map<?, ?> item) {
        Metric metric = new Metric();
        metric.setCode(str(item.get("code")));
        metric.setName(str(item.get("name")));
        metric.setDescription(str(item.get("description")));
        metric.setAliases(item.containsKey("aliases") ? strList(item.get("aliases")) : null);
        metric.setOwner(str(item.get("owner")));
        metric.setGrain(str(item.get("grain")));
        metric.setTimeField(str(item.get("time_field")));
        metric.setTimeZone(str(item.get("time_zone")));
        metric.setAllowedDimensions(item.containsKey("allowed_dimensions") ? strList(item.get("allowed_dimensions")) : null);
        if (!item.containsKey("dimensions")) {
            metric.setDimensionMappings(null);
        }
        if (item.get("dimensions") instanceof List<?> dims) {
            List<MetricDimension> mappings = new ArrayList<>();
            for (Object dim : dims) {
                if (dim instanceof Map<?, ?> d) {
                    MetricDimension mapping = new MetricDimension();
                    mapping.setName(str(d.get("name")));
                    mapping.setSchema(str(d.get("schema")));
                    mapping.setTableName(str(d.get("table_name")));
                    mapping.setColumn(str(d.get("column")));
                    mapping.setDescription(str(d.get("description")));
                    mappings.add(mapping);
                }
            }
            metric.setDimensionMappings(mappings);
        }
        metric.setMeasureExpression(str(item.get("measure_expression")));
        metric.setNumeratorExpression(str(item.get("numerator_expression")));
        metric.setDenominatorExpression(str(item.get("denominator_expression")));
        if (item.get("first_pass_dedup") != null) {
            metric.setFirstPassDedup(JsonUtils.fromJson(JsonUtils.toJson(item.get("first_pass_dedup")), FirstPassDedup.class));
        }
        metric.setPermissionDimension(str(item.get("permission_dimension")));
        metric.setFactSchema(str(item.get("fact_schema")));
        metric.setFactTableName(str(item.get("fact_table_name")));
        metric.setSqlTemplate(str(item.get("sql_template")));
        if (!item.containsKey("parameters")) {
            metric.setParameters(null);
        }
        if (item.get("parameters") instanceof List<?> params) {
            List<MetricParameter> parameters = new ArrayList<>();
            for (Object param : params) {
                if (param instanceof Map<?, ?> prm) {
                    MetricParameter parameter = new MetricParameter();
                    parameter.setName(str(prm.get("name")));
                    parameter.setType(str(prm.get("type")));
                    parameter.setRequired(Boolean.TRUE.equals(prm.get("required")));
                    parameter.setDefaultValue(str(prm.get("default_value")));
                    parameter.setDescription(str(prm.get("description")));
                    parameters.add(parameter);
                }
            }
            metric.setParameters(parameters);
        }
        metric.setTimeout(optionalInteger(item, "timeout"));
        metric.setMaxRows(optionalInteger(item, "max_rows"));
        return metric;
    }

    private void putTableReference(Map<String, Object> entry, String role, String tableId) {
        TableInfoPO table = tableId == null ? null : tableInfoDAO.findById(tableId).orElse(null);
        entry.put(role + "_table", table == null ? tableId : qualifiedTableName(table));
        if (table != null) entry.put(role + "_schema", table.getSchema());
    }

    private static String qualifiedTableName(TableInfoPO table) {
        String schema = table.getSchema();
        return schema == null || schema.isBlank() ? table.getName() : schema + "." + table.getName();
    }

    private static String tableIdOf(List<TableInfoPO> tables, Map<?, ?> entry, String role) {
        String reference = str(entry.get(role + "_table"));
        if (reference == null) throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
        String schemaKey = role + "_schema";
        boolean explicitSchema = entry.containsKey(schemaKey);
        boolean allowBareName = !explicitSchema || reference.indexOf('.') < 0;
        List<TableInfoPO> matches = tables.stream()
            .filter(table -> !explicitSchema || java.util.Objects.equals(entry.get(schemaKey), table.getSchema()))
            .filter(table -> reference.equals(qualifiedTableName(table))
                || (allowBareName && reference.equals(table.getName())))
            .limit(2)
            .toList();
        if (matches.size() == 1) return matches.getFirst().getId();
        throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
    }

    private static void put(Map<String, Object> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }

    private static Integer optionalInteger(Map<?, ?> item, String field) {
        Object value = item.get(field);
        if (value == null) return null;
        try {
            return Integer.valueOf(value.toString().trim());
        } catch (NumberFormatException e) {
            throw new DatiException(ErrorCode.INVALID_PARAMETER, field + " must be an integer");
        }
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static List<String> strList(Object value) {
        if (!(value instanceof List<?> list)) {
            if (value == null) {
                return new ArrayList<>();
            }
            throw new DatiException(ErrorCode.SM_GITOPS_INVALID_DOCUMENT);
        }
        List<String> result = new ArrayList<>();
        for (Object item : list) {
            if (item != null) {
                result.add(String.valueOf(item));
            }
        }
        return result;
    }
}
