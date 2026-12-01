package com.dati.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SpringDocConfigTest {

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
