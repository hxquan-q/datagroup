package com.dati;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.common.JsonUtils;
import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.DataSourceDAO;
import com.dati.datasource.repository.dao.MetadataSyncLogDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.DataSourcePO;
import com.dati.datasource.repository.po.MetadataSyncLogPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.Column;
import com.dati.db.DbType;
import com.dati.db.Table;
import com.dati.semantic.domain.service.AssistantChatService.Proposal;
import com.dati.semantic.domain.service.AssistantProposalRegistry;
import com.dati.semantic.domain.service.AssistantProposalService;
import com.dati.semantic.repository.dao.AssistantProposalDAO;
import com.dati.semantic.repository.po.AssistantProposalPO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

/** Confirming platform assistant proposals against the real metadata database and its transactions. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:assistant-apply;MODE=MySQL;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class AssistantProposalApplyTransactionTest {
    private static final String OWNER = "apply-owner";

    @MockitoBean private JdbcMetaService remote;
    @Autowired private AssistantProposalRegistry registry;
    @Autowired private AssistantProposalService proposals;
    @Autowired private AssistantProposalDAO proposalDAO;
    @Autowired private DataSourceDAO dataSources;
    @Autowired private TableInfoDAO tables;
    @Autowired private ColumnInfoDAO columns;
    @Autowired private MetadataSyncLogDAO syncLogs;

    @BeforeEach
    void signIn() {
        var user = new User();
        user.setId(OWNER);
        user.setName(OWNER);
        RequestContext.setUser(user);
    }

    @AfterEach
    void signOut() {
        RequestContext.clear();
    }

    @Test
    void aFailedImportRollsBackItsTablesAndRecordsTheErrorUntilARetrySucceeds() throws SQLException {
        String sourceId = source();
        when(remote.getTables(sourceId, "mes")).thenReturn(List.of(new Table("orders", "订单"), new Table("broken", "")));
        when(remote.getColumns(sourceId, "mes", "orders")).thenReturn(List.of(new Column("id", "BIGINT", "order id")));
        when(remote.getColumns(sourceId, "mes", "broken")).thenThrow(new SQLException("permission denied for table broken"));
        var draft = registry.propose("tables_import", sourceId,
            JsonUtils.parseJson("{\"schema\":\"mes\",\"tables\":[\"orders\",\"broken\"]}"), "import orders");
        String proposalId = store(draft);

        assertThatThrownBy(() -> proposals.decide(OWNER, proposalId, true, null))
            .isInstanceOfSatisfying(DatiException.class, error -> assertThat(error.getCode()).isEqualTo(ErrorCode.DS_SYNC_FAILED));

        assertThat(tables.findByDataSourceId(sourceId)).isEmpty();
        var failed = proposalDAO.findById(proposalId).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(AssistantProposalPO.Status.PENDING);
        assertThat(failed.getLastError()).startsWith("DS_SYNC_FAILED: ").contains("broken");

        doReturn(List.of(new Column("id", "BIGINT", ""))).when(remote).getColumns(sourceId, "mes", "broken");
        assertThat(proposals.decide(OWNER, proposalId, true, null).lastError()).isNull();

        assertThat(tables.findByDataSourceId(sourceId)).extracting(TableInfoPO::getName)
            .containsExactlyInAnyOrder("orders", "broken");
        var applied = proposalDAO.findById(proposalId).orElseThrow();
        assertThat(applied.getStatus()).isEqualTo(AssistantProposalPO.Status.APPLIED);
        assertThat(applied.getLastError()).isNull();
    }

    @Test
    void confirmedSyncKeepsTheTablesThatSyncedWhenAnotherTableFails() throws SQLException {
        String sourceId = source();
        String orders = table(sourceId, "orders");
        table(sourceId, "broken");
        when(remote.getColumns(sourceId, "mes", "orders")).thenReturn(List.of(new Column("id", "BIGINT", "order id")));
        when(remote.getColumns(sourceId, "mes", "broken")).thenThrow(new IllegalStateException("driver failure"));
        String proposalId = store(new Proposal("metadata_sync", sourceId, "MES", "sync", "", "MES", "refresh", "new"));

        proposals.decide(OWNER, proposalId, true, null);

        assertThat(proposalDAO.findById(proposalId).orElseThrow().getStatus()).isEqualTo(AssistantProposalPO.Status.APPLIED);
        assertThat(columns.findByTableId(orders)).extracting(ColumnInfoPO::getName).containsExactly("id");
        assertThat(syncLogs.findByDatasourceIdOrderByCreatedAtDesc(sourceId, PageRequest.of(0, 5)).getContent())
            .singleElement().extracting(MetadataSyncLogPO::getStatus).isEqualTo("PARTIAL");
    }

    private String source() {
        var source = new DataSourcePO();
        source.setName("MES");
        source.setType(DbType.MYSQL);
        source.setJdbcUrl("jdbc:mysql://db.example:3306/mes");
        source.setUserName("reader");
        source.setDefaultSchema("mes");
        source.setCreatedBy(OWNER);
        return dataSources.save(source).getId();
    }

    private String table(String sourceId, String name) {
        var table = new TableInfoPO();
        table.setDataSourceId(sourceId);
        table.setSchema("mes");
        table.setName(name);
        table.setCreatedBy(OWNER);
        return tables.save(table).getId();
    }

    private String store(Proposal draft) {
        var stored = new AssistantProposalPO();
        stored.setConversationId(UUID.randomUUID().toString());
        stored.setTurnId(UUID.randomUUID().toString());
        stored.setStatus(AssistantProposalPO.Status.PENDING);
        stored.setCreatedBy(OWNER);
        stored.setDraft(JsonUtils.toJson(draft));
        return proposalDAO.save(stored).getId();
    }
}
