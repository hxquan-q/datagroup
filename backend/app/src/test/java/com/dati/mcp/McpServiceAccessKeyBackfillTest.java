package com.dati.mcp;

import com.dati.base.EncryptionUtils;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** The access-key backfill migration on a metadata database that already holds MCP services. */
class McpServiceAccessKeyBackfillTest {
    private static final String URL = "jdbc:h2:mem:access-key-backfill;MODE=MySQL;DB_CLOSE_DELAY=-1";

    @Test
    void existingServicesGetEncryptedKeysIssuedByTheirCreators() {
        migrate("14");
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(URL, "sa", ""));
        jdbc.update("""
            insert into mcp_service (id, code, name, status, created_by, created_at, updated_at) values
                ('legacy-a', 'legacy-a', 'Published before keys', 'PUBLISHED', 'owner-a', current_timestamp, current_timestamp),
                ('legacy-b', 'legacy-b', 'Draft before keys', 'DRAFT', 'owner-b', current_timestamp, current_timestamp)
            """);
        String kept = EncryptionUtils.encrypt("mcp_alreadyIssued");
        jdbc.update("""
            insert into mcp_service (id, code, name, status, access_key, access_key_rotated_by, created_by, created_at, updated_at)
            values ('keyed', 'keyed', 'Already keyed', 'PUBLISHED', ?, 'editor', 'owner-c', current_timestamp, current_timestamp)
            """, kept);

        migrate(null);

        var rows = jdbc.queryForList("select id, access_key, access_key_rotated_at, access_key_rotated_by from mcp_service")
            .stream().collect(Collectors.toMap(row -> (String) row.get("ID"), row -> row));
        for (var id : java.util.List.of("legacy-a", "legacy-b")) {
            Map<String, Object> row = rows.get(id);
            assertThat((String) row.get("ACCESS_KEY")).startsWith("enc:v1:");
            assertThat(EncryptionUtils.decrypt((String) row.get("ACCESS_KEY"))).matches("mcp_[A-Za-z0-9_-]{43}");
            assertThat(row.get("ACCESS_KEY_ROTATED_AT")).isNotNull();
        }
        assertThat(rows.get("legacy-a").get("ACCESS_KEY_ROTATED_BY")).isEqualTo("owner-a");
        assertThat(rows.get("legacy-b").get("ACCESS_KEY_ROTATED_BY")).isEqualTo("owner-b");
        assertThat(EncryptionUtils.decrypt((String) rows.get("legacy-a").get("ACCESS_KEY")))
            .isNotEqualTo(EncryptionUtils.decrypt((String) rows.get("legacy-b").get("ACCESS_KEY")));
        assertThat(rows.get("keyed").get("ACCESS_KEY")).isEqualTo(kept);
        assertThat(rows.get("keyed").get("ACCESS_KEY_ROTATED_BY")).isEqualTo("editor");
    }

    private static void migrate(String target) {
        var configuration = Flyway.configure().dataSource(URL, "sa", "")
            .locations("classpath:db/migration/h2", "classpath:db/migration/common");
        if (target != null) {
            configuration.target(target);
        }
        configuration.load().migrate();
    }
}
