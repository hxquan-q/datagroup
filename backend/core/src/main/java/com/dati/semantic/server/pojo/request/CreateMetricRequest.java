package com.dati.semantic.server.pojo.request;

import com.dati.semantic.domain.model.Metric;
import com.dati.semantic.domain.model.MetricDimension;
import com.dati.semantic.domain.model.FirstPassDedup;
import com.dati.semantic.domain.model.MetricParameter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class CreateMetricRequest {
    @NotBlank
    @Size(max = 128)
    private String code;

    @NotBlank
    @Size(max = 64)
    private String name;

    @Size(max = 1024)
    private String description;

    private List<String> aliases;

    @Size(max = 128)
    private String owner;

    @Size(max = 128)
    private String grain;

    @Size(max = 128)
    private String timeField;

    @Size(max = 64)
    private String timeZone;

    private List<String> allowedDimensions;

    private List<MetricDimension> dimensionMappings;

    private String measureExpression;

    /** Ratio metric numerator; when paired with denominatorExpression it overrides measureExpression. */
    private String numeratorExpression;

    /** Ratio metric denominator; NULLIF-guarded against division by zero. */
    private String denominatorExpression;
    private FirstPassDedup firstPassDedup;

    @Size(max = 36)
    private String conceptId;

    /** Dimension name whose values are filtered by the caller's data grants at query time. */
    private String permissionDimension;

    @Size(max = 128)
    private String factSchema;

    @Size(max = 128)
    private String factTableName;

    private String sqlTemplate;

    private List<MetricParameter> parameters;

    @Min(1)
    @Max(300)
    private Integer timeout = 30;

    @Min(1)
    @Max(10000)
    private Integer maxRows = 1000;

    /** The metric this request describes, without subject, datasource or audit fields. */
    public Metric toMetric() {
        Metric metric = new Metric();
        metric.setCode(code);
        metric.setName(name);
        metric.setDescription(description);
        metric.setAliases(aliases);
        metric.setOwner(owner);
        metric.setGrain(grain);
        metric.setTimeField(timeField);
        metric.setTimeZone(timeZone);
        metric.setAllowedDimensions(allowedDimensions);
        metric.setDimensionMappings(dimensionMappings);
        metric.setMeasureExpression(measureExpression);
        metric.setNumeratorExpression(numeratorExpression);
        metric.setDenominatorExpression(denominatorExpression);
        metric.setFirstPassDedup(firstPassDedup);
        metric.setConceptId(conceptId);
        metric.setPermissionDimension(permissionDimension);
        metric.setFactSchema(factSchema);
        metric.setFactTableName(factTableName);
        metric.setSqlTemplate(sqlTemplate);
        metric.setParameters(parameters);
        metric.setTimeout(timeout);
        metric.setMaxRows(maxRows);
        return metric;
    }
}
