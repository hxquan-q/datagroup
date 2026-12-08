package com.dati.mcp;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.service.ApiKeyService;
import com.dati.auth.repository.dao.UserRepository;
import com.dati.auth.repository.mapper.UserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Runs the shipped client against the real HTTP route and API-key provider on a synthetic H2 fixture. */
@EnabledIfEnvironmentVariable(named = "DATAGROUP_TEST_PYTHON", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"server.address=127.0.0.1", "spring.datasource.url=jdbc:h2:mem:published-verifier;MODE=MySQL;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class PublishedMcpVerifierTest {
    @Value("${local.server.port}") private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private ApiKeyService keys;

    @Test
    void externalIdentityDiscoversOnlyItsPublishedServiceAndVersion() throws Exception {
        String owner = user("verifier-owner");
        String observer = user("verifier-observer");
        String ownerKey = keys.create(owner, "owner", null).plaintext();
        String observerKey = keys.create(observer, "observer", null).plaintext();
        String code = "qa-quality";
        jdbc.update("""
            insert into mcp_service (id, code, name, status, active_version_id, active_version_number,
                created_by, created_at, updated_at) values ('qa-service', ?, 'Draft name', 'PUBLISHED',
                'qa-snapshot', 3, ?, current_timestamp, current_timestamp)
            """, code, owner);
        jdbc.update("""
            insert into mcp_service_snapshot (id, service_id, version_number, snapshot_content, created_at, updated_at)
                values ('qa-snapshot', 'qa-service', 3, ?, current_timestamp, current_timestamp)
            """, """
            {"service_info":{"id":"qa-service","code":"qa-quality","name":"Released quality"},
             "prebuilt_tools":[{"tool_type":"INSPECT_METRIC","enabled":true,"config":{}}]}
            """);
        assertVerifier(code, 3, ownerKey, 0, "Semantic tool names present: inspect_metric");
        assertVerifier(code, 2, ownerKey, 1, "Service or published version differs");
        assertVerifier(code, 3, observerKey, 1, "HTTP 403");
    }

    private String user(String prefix) {
        var user = new User();
        user.setName(prefix + "-" + UUID.randomUUID().toString().substring(0, 8));
        user.setDisplayName(prefix);
        return users.save(UserMapper.toUserPO(user, "unused-password-hash")).getId();
    }

    private void assertVerifier(String code, int version, String key, int expectedExit, String evidence)
            throws Exception {
        Path script = Path.of("..", "..", "frontend", "public", "datagroup-verify.py").toAbsolutePath().normalize();
        var processBuilder = new ProcessBuilder(System.getenv("DATAGROUP_TEST_PYTHON"), script.toString(),
            "--endpoint", "http://127.0.0.1:" + port + "/" + code + "/mcp", "--service", code,
            "--version", Integer.toString(version), "--require-tool", "inspect_metric");
        processBuilder.environment().put("DATAGROUP_MCP_API_KEY", key);
        var process = processBuilder.redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Verifier timed out");
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertFalse(output.contains(key), "Verifier printed credentials");
            assertEquals(expectedExit, process.exitValue(), output);
            assertTrue(output.contains(evidence), output);
        } finally {
            process.destroyForcibly();
        }
    }
}
