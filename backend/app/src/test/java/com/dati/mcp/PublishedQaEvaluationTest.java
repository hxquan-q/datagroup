package com.dati.mcp;

import com.dati.base.EncryptionUtils;
import com.dati.common.JsonUtils;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1", "spring.datasource.url=jdbc:h2:mem:qa-sdk;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
class PublishedQaEvaluationTest extends QaFixture {
    @Test
    void evaluatePublishedTools() throws Exception {
        evaluate("sdk", trial -> {
            String code = trial.service();
            String key = EncryptionUtils.decrypt(jdbc.queryForObject(
                "select access_key from mcp_service where code = ?", String.class, code));
            var transport = HttpClientStreamableHttpTransport.builder(origin())
                .endpoint("/" + code + "/mcp").openConnectionOnStartup(false)
                .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + key))
                .connectTimeout(Duration.ofSeconds(5)).build();
            try (var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build()) {
                trial.version("initialize", client.initialize().meta());
                var tools = client.listTools(null);
                trial.version("list", tools.meta());
                assertThat(tools.tools()).extracting(McpSchema.Tool::name)
                    .contains("search_semantics", "inspect_metric", "query_metric");
                var search = client.callTool(new McpSchema.CallToolRequest("search_semantics",
                    Map.of("keywords", List.of(trial.text()))));
                trial.sdk("search", search);
                if (trial.selectedId() == null || trial.stop()) return;
                var inspection = client.callTool(new McpSchema.CallToolRequest("inspect_metric",
                    Map.of("metric", trial.selectedId())));
                trial.sdk("inspect", inspection);
                if (trial.stop()) return;
                beforeQuery(trial);
                var query = client.callTool(new McpSchema.CallToolRequest("query_metric", trial.arguments()));
                trial.sdk("query", query);
            }
        });
    }
}
