package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.ToolError;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;
import jakarta.annotation.PreDestroy;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.hibernate.validator.messageinterpolation.ResourceBundleMessageInterpolator;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Deserializes tool arguments into the parameter record and validates them.
 * All failures map to ToolExecuteException(PARAM_INVALID); dynamic tools
 * (PARAMETERIZED_SQL) have no record contract and pass through (returns null).
 * The validator is pinned to English so protocol-level error messages are
 * deterministic for LLM clients regardless of the server locale.
 */
@Component
public class ToolParameterBinder {

    private static final ObjectMapper MAPPER = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        .build();

    private final ValidatorFactory validatorFactory;
    private final Validator validator;

    public ToolParameterBinder() {
        this.validatorFactory = Validation.byDefaultProvider()
            .configure()
            .messageInterpolator(new ResourceBundleMessageInterpolator(
                Set.of(Locale.ENGLISH), Locale.ENGLISH,
                context -> Locale.ENGLISH, false))
            .buildValidatorFactory();
        this.validator = validatorFactory.getValidator();
    }

    /** Closes the validator factory on application shutdown (Spring-managed lifecycle). */
    @PreDestroy
    public void close() {
        validatorFactory.close();
    }

    /**
     * Converts raw arguments into the tool's expected shape: parameter record for
     * prebuilt tools, raw map for dynamic tools (PARAMETERIZED_SQL, no contract).
     * Prebuilt failures map to ToolExecuteException(PARAM_INVALID).
     */
    public Object bind(Class<?> type, Map<String, Object> arguments) {
        if (type == null) {
            return arguments == null ? Map.of() : arguments;
        }
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        Object record;
        try {
            record = MAPPER.readValue(MAPPER.writeValueAsString(args), type);
        } catch (JacksonException e) {
            throw new ToolExecuteException(ToolError.PARAM_INVALID, conversionMessage(e));
        }
        Set<ConstraintViolation<Object>> violations = validator.validate(record);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                .map(v -> toApiPropertyPath(v) + ": " + v.getMessage())
                .sorted()
                .collect(Collectors.joining("; "));
            throw new ToolExecuteException(ToolError.PARAM_INVALID, message);
        }
        return record;
    }

    /** Bean Validation exposes Java component names (dataSourceId); API clients send snake_case. */
    private static String toApiPropertyPath(ConstraintViolation<?> violation) {
        return snakeCase(violation.getPropertyPath().toString());
    }

    private static String snakeCase(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    /** Names the failing argument path and the shape it must have, e.g. "tables[0]: expected object with fields ...". */
    private static String conversionMessage(JacksonException e) {
        var path = new StringBuilder();
        for (var reference : e.getPath()) {
            if (reference.getPropertyName() != null) {
                path.append(path.isEmpty() ? "" : ".").append(reference.getPropertyName());
            } else if (reference.getIndex() >= 0) {
                path.append('[').append(reference.getIndex()).append(']');
            }
        }
        String at = path.isEmpty() ? "arguments" : path.toString();
        if (e instanceof UnrecognizedPropertyException unknown) {
            var known = unknown.getKnownPropertyIds() == null ? List.<String>of()
                : unknown.getKnownPropertyIds().stream().map(String::valueOf).sorted().toList();
            return at + ": unknown field; allowed fields: " + String.join(", ", known);
        }
        if (e instanceof MismatchedInputException mismatch && mismatch.getTargetType() != null) {
            return at + ": expected " + shape(mismatch.getTargetType());
        }
        return at + ": invalid value";
    }

    private static String shape(Class<?> type) {
        if (type.isRecord()) {
            return "object with fields " + Arrays.stream(type.getRecordComponents())
                .map(component -> snakeCase(component.getName())).collect(Collectors.joining(", "));
        }
        if (Collection.class.isAssignableFrom(type) || type.isArray()) return "array";
        if (Map.class.isAssignableFrom(type)) return "object";
        if (CharSequence.class.isAssignableFrom(type)) return "string";
        if (type == Boolean.class || type == boolean.class) return "boolean";
        if (Number.class.isAssignableFrom(type) || type.isPrimitive()) return "number";
        return type.getSimpleName();
    }
}
