package com.dati.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SpringDocConfigTest {

    @Test
    void nullableStringEnumsAcceptNullOnceWithoutMutatingTheDeclaredChoices() {
        for (var choices : List.of(Arrays.asList("day", "week", "month"), List.of("day", "week", "month"))) {
            var grain = new Schema<String>();
            grain.setTypes(Set.of("string", "null"));
            grain.setEnum(choices);
            var openApi = new OpenAPI().components(new Components()
                .addSchemas("MetricEvidence", new ObjectSchema().addProperty("timeGrain", grain)));
            var customize = new SpringDocConfig().snakeCaseSchemaCustomizer();
            customize.customise(openApi);
            customize.customise(openApi);
            assertThat(grain.getEnum()).containsExactly("day", "week", "month", null);
            assertThat(choices).containsExactly("day", "week", "month");
        }
    }

    @Test
    void usesAUnionForNullableReferences() {
        String reference = "#/components/schemas/FirstPassDedup";
        Schema<?> rule = new Schema<>().$ref(reference).description("Null clears the rule.");
        rule.setTypes(Set.of("null"));
        var openApi = new OpenAPI().components(new Components()
                .addSchemas("UpdateMetricRequest", new ObjectSchema().addProperty("firstPassDedup", rule)));

        new SpringDocConfig().nullableReferencesCustomizer().customise(openApi);

        assertThat(rule.get$ref()).isNull();
        assertThat(rule.getTypes()).isNull();
        assertThat(rule.getDescription()).isEqualTo("Null clears the rule.");
        assertThat(rule.getAnyOf()).hasSize(2);
        assertThat(rule.getAnyOf().get(0).get$ref()).isEqualTo(reference);
        assertThat(rule.getAnyOf().get(1).getTypes()).containsExactly("null");
    }
}
