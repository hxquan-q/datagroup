package com.dati.auth;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V19 account, group, login and audit storage on a metadata database that already holds V17 rows.
 */
@DisplayName("Account storage upgrade from V17")
class AccountStorageUpgradeTest {

    private static final String URL = "jdbc:h2:mem:account-storage-upgrade;MODE=MySQL;DB_CLOSE_DELAY=-1";

    @Test
    @DisplayName("legacy users, audit rows and attributes keep their data and gain V19 defaults")
    void legacyRowsSurviveUpgradeToV19() {
        migrate("17");
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(URL, "sa", ""));
        jdbc.update("""
            insert into users (id, name, password, display_name, created_at, updated_at) values
                ('legacy-admin', 'admin', 'hash', 'Legacy Admin', current_timestamp, current_timestamp),
                ('legacy-user', 'operator', 'hash', 'Legacy Operator', current_timestamp, current_timestamp)
            """);
        jdbc.update("""
            insert into row_permission_audit_log (id, created_at, updated_at, created_by, updated_by,
                target_type, target_id, target_key, action, old_value, new_value, operator_id, operator_name)
            values ('audit-1', current_timestamp, current_timestamp, 'creator', 'updater',
                'ROW_POLICY', 'policy-1', 'orders', 'CREATE', 'old', 'new', 'operator-1', 'Operator')
            """);
        jdbc.update("""
            insert into user_attribute_def (id, created_at, updated_at, attribute_key, display_name,
                attribute_type, description)
            values ('existing-dept', current_timestamp, current_timestamp, 'dept', 'Department', 'STRING', 'existing')
            """);

        migrate(null);

        Map<String, Object> user = jdbc.queryForMap("""
            select role, status, credential_version, must_change_password, failed_login_count,
                   locked_until, last_login_at
            from users where id = 'legacy-user'
            """);
        assertThat(user.get("ROLE")).isEqualTo("USER");
        assertThat(user.get("STATUS")).isEqualTo("ACTIVE");
        assertThat(user.get("CREDENTIAL_VERSION")).isEqualTo(0);
        assertThat(user.get("MUST_CHANGE_PASSWORD")).isEqualTo(false);
        assertThat(user.get("FAILED_LOGIN_COUNT")).isEqualTo(0);
        assertThat(user.get("LOCKED_UNTIL")).isNull();
        assertThat(user.get("LAST_LOGIN_AT")).isNull();

        Map<String, Object> audit = jdbc.queryForMap("select * from admin_audit_log where id = 'audit-1'");
        assertThat(audit.get("TARGET_TYPE")).isEqualTo("ROW_POLICY");
        assertThat(audit.get("TARGET_ID")).isEqualTo("policy-1");
        assertThat(audit.get("TARGET_KEY")).isEqualTo("orders");
        assertThat(audit.get("ACTION")).isEqualTo("CREATE");
        assertThat(audit.get("OLD_VALUE")).isEqualTo("old");
        assertThat(audit.get("NEW_VALUE")).isEqualTo("new");
        assertThat(audit.get("OPERATOR_ID")).isEqualTo("operator-1");
        assertThat(audit.get("OPERATOR_NAME")).isEqualTo("Operator");
        assertThat(jdbc.queryForObject("select count(*) from row_permission_audit_log", Long.class)).isEqualTo(1);

        assertThat(jdbc.queryForObject("select count(*) from user_group", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from user_group_member", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from login_log", Long.class)).isZero();

        List<Map<String, Object>> attributes = jdbc.queryForList(
                "select attribute_key, display_name, attribute_type from user_attribute_def order by attribute_key");
        assertThat(attributes).hasSize(2);
        assertThat(attributes.get(0)).containsEntry("ATTRIBUTE_KEY", "dept")
                .containsEntry("DISPLAY_NAME", "Department")
                .containsEntry("ATTRIBUTE_TYPE", "STRING");
        assertThat(attributes.get(1)).containsEntry("ATTRIBUTE_KEY", "org")
                .containsEntry("DISPLAY_NAME", "组织")
                .containsEntry("ATTRIBUTE_TYPE", "STRING");

        assertThat(jdbc.queryForObject("select count(change_summary) from mcp_service_snapshot", Long.class)).isZero();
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
