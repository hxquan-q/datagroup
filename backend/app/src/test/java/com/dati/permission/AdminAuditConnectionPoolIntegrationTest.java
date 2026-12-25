package com.dati.permission;

import com.dati.auth.authentication.User;
import com.dati.auth.domain.model.UserRole;
import com.dati.base.RequestContext;
import com.dati.permission.domain.model.AuditAction;
import com.dati.permission.domain.model.AuditTargetType;
import com.dati.permission.repository.dao.AdminAuditLogDAO;
import com.dati.permission.repository.po.AdminAuditLogPO;
import com.dati.semantic.domain.service.SemanticPackageExportService;
import com.dati.semantic.domain.service.SemanticWorkbookExportService;
import com.dati.semantic.domain.service.SemanticWorkbookSigningKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:admin-audit-pool;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
    "spring.flyway.url=jdbc:h2:mem:admin-audit-pool;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
    "spring.flyway.user=sa",
    "spring.flyway.password=",
    "spring.datasource.hikari.maximum-pool-size=1",
    "spring.datasource.hikari.connection-timeout=3000",
    "dati.metadata.sync-cron=0 0 0 1 1 ?",
    "dati.mcp.stats.enabled=false"
})
@ActiveProfiles("test")
@DisplayName("Admin audit connection pool integration tests")
class AdminAuditConnectionPoolIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SemanticPackageExportService semanticPackageExports;

    @Autowired
    private SemanticWorkbookExportService semanticWorkbookExports;

    @Autowired
    private SemanticWorkbookSigningKey workbookSigningKey;

    @Autowired
    private AdminAuditLogDAO auditLogDAO;

    @BeforeEach
    void prepareAdmin() {
        jdbc.update("delete from admin_audit_log");
        RequestContext.clear();
        User admin = new User();
        admin.setId("pool-admin");
        admin.setName("pool-admin");
        admin.setRole(UserRole.ADMIN);
        RequestContext.setUser(admin);
    }

    @AfterEach
    void clearRequestContext() {
        RequestContext.clear();
    }

    @Test
    @DisplayName("Semantic package and workbook exports succeed with a one-connection pool and record both audit rows")
    void exportsSucceedWithSingleConnectionPool() {
        String sourceId = "pool-ds-" + shortId();
        String subjectId = "pool-sub-" + shortId();
        jdbc.update("""
            insert into data_source (id, created_at, updated_at, name, description, jdbc_url, type,
                user_name, default_schema, deleted)
            values (?, current_timestamp, current_timestamp, ?, ?, ?, 'MYSQL', ?, ?, false)
            """, sourceId, "Pool Export Source", "description",
            "jdbc:mysql://" + sourceId + ".example:3306/app", "pool-reader", "public");
        jdbc.update("""
            insert into subject (id, created_at, updated_at, datasource_id, name, description, deleted)
            values (?, current_timestamp, current_timestamp, ?, ?, ?, false)
            """, subjectId, sourceId, "Pool Export Subject", "description");

        assertThat(semanticPackageExports.export(sourceId)).isNotNull();
        assertThat(semanticWorkbookExports.export(subjectId, workbookSigningKey.get())).isNotEmpty();

        List<AdminAuditLogPO> rows = auditLogDAO.findAll();
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(AdminAuditLogPO::getTargetType)
            .containsExactlyInAnyOrder(AuditTargetType.DATA_SOURCE, AuditTargetType.SUBJECT);
        assertThat(rows).extracting(AdminAuditLogPO::getTargetId)
            .containsExactlyInAnyOrder(sourceId, subjectId);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.getAction()).isEqualTo(AuditAction.EXPORT);
            assertThat(row.getOperatorId()).isEqualTo("pool-admin");
        });
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
