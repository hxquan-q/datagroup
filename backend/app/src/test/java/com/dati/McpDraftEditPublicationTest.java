package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.mcp.domain.model.McpService;
import com.dati.mcp.domain.model.McpServiceSnapshot;
import com.dati.mcp.domain.model.McpServiceStatus;
import com.dati.mcp.domain.service.McpServicePublishService;
import com.dati.mcp.domain.service.McpServiceService;
import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.service.PermissionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:mcp-edit-publish;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class McpDraftEditPublicationTest {
    private static final String SERVICE = "draft-and-publish";
    private static final String OWNER = "draft-publish-owner";
    private static final String ORIGINAL = "Original draft";
    private static final String RENAME = "Renamed draft";

    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private McpServicePublishService publisher;
    @Autowired private McpServiceService services;
    @MockitoSpyBean private PermissionService permissions;

    @Test
    void draftRenameRemainsPendingWhenFirstPublicationCommitsDuringTheEdit() {
        createFixture();
        var user = new User();
        user.setId(OWNER);
        user.setName(OWNER);
        user.setRole(com.dati.auth.domain.model.UserRole.ADMIN);
        RequestContext.setUser(user);
        try {
            var otherTransaction = new TransactionTemplate(transactions);
            otherTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            var release = new AtomicReference<McpServiceSnapshot>();
            var releasePending = new AtomicBoolean(true);
            doAnswer(invocation -> {
                invocation.callRealMethod();
                if (releasePending.getAndSet(false)) {
                    release.set(otherTransaction.execute(tx -> publisher.publish(SERVICE, "First published release")));
                }
                return null;
            }).when(permissions).requireMcpService(any(com.dati.mcp.repository.po.McpServicePO.class), eq(Permission.EDIT));

            var changes = new McpService();
            changes.setName(RENAME);
            changes.setUpdatedBy(OWNER);
            services.updateMcpService(SERVICE, changes);

            assertThat(release.get()).isNotNull();
            var current = services.getMcpService(SERVICE);
            assertThat(current.getName()).isEqualTo(RENAME);
            assertThat(current.getDescription()).isEqualTo("Draft description");
            assertThat(current.getStatus()).isEqualTo(McpServiceStatus.PUBLISHED);
            assertThat(current.getActiveVersionNumber()).isEqualTo(1);
            assertThat(current.getActiveVersionId()).isEqualTo(release.get().getId());
            assertThat(publisher.getSnapshots(SERVICE)).singleElement().satisfies(snapshot -> {
                assertThat(snapshot.getId()).isEqualTo(release.get().getId());
                assertThat(snapshot.getContent().getServiceInfo().getName()).isEqualTo(ORIGINAL);
            });
            var diff = publisher.getDiff(SERVICE);
            assertThat(diff.getActiveVersionNumber()).isEqualTo(1);
            assertThat(diff.getChanges()).anySatisfy(change -> {
                assertThat(change.getObjectType()).isEqualTo(com.dati.mcp.domain.model.McpChangeObjectType.BASIC_INFO);
                assertThat(change.getAction()).isEqualTo(com.dati.mcp.domain.model.McpChangeAction.MODIFIED);
                assertThat(change.getObjectName()).isEqualTo(RENAME);
            });
        } finally {
            RequestContext.clear();
        }
    }

    private void createFixture() {
        jdbc.update("""
            insert into subject (id, datasource_id, name, created_by, created_at, updated_at)
            values ('draft-publish-subject', 'draft-publish-source', 'Synthetic subject', ?, current_timestamp, current_timestamp)
            """, OWNER);
        jdbc.update("""
            insert into mcp_service (id, code, name, description, status, created_by, created_at, updated_at)
            values (?, ?, ?, 'Draft description', 'DRAFT', ?, current_timestamp, current_timestamp)
            """, SERVICE, SERVICE, ORIGINAL, OWNER);
        jdbc.update("""
            insert into mcp_service_data_scope (id, service_id, scope_type, reference_id, created_at, updated_at)
            values ('draft-publish-scope', ?, 'SUBJECT', 'draft-publish-subject', current_timestamp, current_timestamp)
            """, SERVICE);
    }
}
