package com.dati;

import com.dati.common.JsonUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "springdoc.api-docs.enabled=true",
    "spring.datasource.url=jdbc:h2:mem:openapi-contract;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpenApiContractTest {

    @Test
    void documentedApiMatchesTheApplication(@Autowired MockMvc mvc) throws Exception {
        byte[] document = mvc.perform(get("http://localhost:8085/v3/api-docs"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsByteArray();
        Path generated = Files.write(Path.of("target/openapi.json"), document);
        Path reference = Path.of("../../docs/api/openapi.json");
        Path skill = Path.of("../../skills/dati-ops/openapi.json");
        JsonNode actual = JsonUtils.parseJson(Files.readString(generated));
        JsonNode expected = JsonUtils.parseJson(Files.readString(reference));
        assertTrue(expected.equals(actual),
                "API drift: review backend/app/target/openapi.json and run " +
                "bash scripts/fetch-openapi.sh backend/app/target/openapi.json for approved changes");
        assertEquals(-1L, Files.mismatch(reference, skill),
                "The dati-ops snapshot must match docs/api/openapi.json byte for byte");
    }
}
