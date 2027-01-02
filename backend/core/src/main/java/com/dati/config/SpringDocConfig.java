package com.dati.config;

import com.dati.base.PlatformVersion;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Configuration
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true", matchIfMissing = true)
public class SpringDocConfig {

    @Bean
    public OpenAPI datiOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("XIAOAI API")
                        .version(PlatformVersion.CURRENT));
    }

    @Bean
    public OpenApiCustomizer nullableReferencesCustomizer() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
                return;
            }
            openApi.getComponents().getSchemas().values().forEach(this::normalizeNullableReferences);
        };
    }

    private void normalizeNullableReferences(Schema<?> schema) {
        String reference = schema.get$ref();
        if (reference != null && Set.of("null").equals(schema.getTypes())) {
            schema.set$ref(null);
            schema.setTypes(null);
            schema.setAnyOf(List.of(new Schema<>().$ref(reference), new Schema<>().types(Set.of("null"))));
        }
        if (schema.getProperties() != null) {
            schema.getProperties().values().forEach(this::normalizeNullableReferences);
        }
    }

    /**
     * Converts all schema property names from camelCase to snake_case, but only when
     * spring.jackson.property-naming-strategy is explicitly set to SNAKE_CASE.
     */
    @Bean
    @ConditionalOnProperty(name = "spring.jackson.property-naming-strategy", havingValue = "SNAKE_CASE")
    public OpenApiCustomizer snakeCaseSchemaCustomizer() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) return;
            openApi.getComponents().getSchemas().forEach((schemaName, schema) -> renameProperties(schema));
        };
    }

    private <T> void renameProperties(Schema<T> schema) {
        if (schema == null) return;

        // OpenAPI 3.1 checks enum and type together. Annotation-backed choices can be immutable.
        if (schema.getTypes() != null && schema.getTypes().contains("null") && schema.getEnum() != null) {
            var choices = new ArrayList<>(schema.getEnum());
            if (!choices.contains(null)) {
                choices.add(null);
                schema.setEnum(choices);
            }
        }

        if (schema.getProperties() != null) {
            Map<String, Schema> newProps = new LinkedHashMap<>();
            schema.getProperties().forEach((propName, propSchema) -> {
                String snakeName = camelToSnake(propName);
                renameProperties(propSchema);
                newProps.put(snakeName, propSchema);
            });
            schema.setProperties(newProps);
        }

        if (schema.getRequired() != null) {
            List<String> newRequired = schema.getRequired().stream()
                    .map(SpringDocConfig::camelToSnake)
                    .toList();
            schema.setRequired(newRequired);
        }
    }

    private static String camelToSnake(String name) {
        if (name == null || name.isEmpty()) return name;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) sb.append('_');
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
