package com.dati.mcp.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.mcp.repository.dao.McpInvocationLogDAO;
import com.dati.mcp.repository.dao.McpServiceDAO;
import com.dati.mcp.repository.dao.McpServiceSnapshotDAO;
import com.dati.mcp.repository.po.McpInvocationLogPO;
import com.dati.mcp.repository.po.McpServicePO;
import com.dati.mcp.repository.po.McpServiceSnapshotPO;
import com.dati.mcp.server.endpoint.McpProtocolHandler;
import com.dati.permission.domain.service.PermissionService;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("McpReplayService guard tests")
class McpReplayServiceTest {

    @Mock
    private McpInvocationLogDAO logDAO;

    @Mock
    private McpServiceDAO serviceDAO;

    @Mock
    private McpServiceSnapshotDAO snapshotDAO;

    @Mock
    private McpProtocolHandler protocolHandler;

    @Mock
    private PermissionService permissionService;

    @InjectMocks
    private McpReplayService replayService;

    @Test
    @DisplayName("accepts plain selects, with-queries, describe, and comment-prefixed reads")
    void acceptsReadOnlyStatements() {
        assertThat(McpReplayService.isReadOnlySql("SELECT 1")).isTrue();
        assertThat(McpReplayService.isReadOnlySql("with x as (select 1) select * from x")).isTrue();
        assertThat(McpReplayService.isReadOnlySql("DESCRIBE t_mes_station")).isTrue();
        assertThat(McpReplayService.isReadOnlySql("-- report query\nSELECT * FROM t")).isTrue();
        assertThat(McpReplayService.isReadOnlySql("/* audit */ SELECT * FROM t")).isTrue();
        assertThat(McpReplayService.isReadOnlySql("SELECT 1; SELECT 2;")).isTrue();
    }

    @Test
    @DisplayName("rejects writes even when hidden behind a leading read or comment")
    void rejectsWrites() {
        assertThat(McpReplayService.isReadOnlySql("DELETE FROM t")).isFalse();
        assertThat(McpReplayService.isReadOnlySql("SELECT 1; DELETE FROM t")).isFalse();
        assertThat(McpReplayService.isReadOnlySql("/* x */ INSERT INTO t VALUES (1)")).isFalse();
        assertThat(McpReplayService.isReadOnlySql("select 1; update t set a = 1")).isFalse();
        assertThat(McpReplayService.isReadOnlySql("WITH x AS (DELETE FROM t) SELECT 1")).isFalse();
        assertThat(McpReplayService.isReadOnlySql("-- c\nwith d as (select 1) delete from t")).isFalse();
        assertThat(McpReplayService.isReadOnlySql("WITH x AS (DELETE/*c*/FROM t) SELECT 1")).isFalse();
        assertThat(McpReplayService.isReadOnlySql("WITH x AS (DELETE--x\nFROM t) SELECT 1")).isFalse();
    }

    @Test
    @DisplayName("write-looking identifiers, literals, and comments do not false-positive")
    void writeLookingColumnNamesPass() {
        assertThat(McpReplayService.isReadOnlySql("SELECT update_time, created_by FROM t")).isTrue();
        assertThat(McpReplayService.isReadOnlySql("SELECT REPLACE(FName, 'a', 'b') FROM t")).isTrue();
        assertThat(McpReplayService.isReadOnlySql("SELECT * FROM t WHERE note = 'delete this row'")).isTrue();
        assertThat(McpReplayService.isReadOnlySql("SELECT * FROM t -- deletes happen here sometimes")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "update_table_metadata", "update_column_metadata", "upsert_business_term", "report_query_session"
    })
    @DisplayName("write tools cannot be replayed")
    void rejectsWriteTools(String toolName) {
        McpInvocationLogPO log = new McpInvocationLogPO();
        log.setId("log-1");
        log.setServiceId("svc-1");
        log.setMethod(McpSchema.METHOD_TOOLS_CALL);
        log.setToolName(toolName);
        log.setRequestParams("{}");
        when(logDAO.findById("log-1")).thenReturn(Optional.of(log));

        McpServicePO service = new McpServicePO();
        service.setId("svc-1");
        service.setActiveVersionId("snap-1");
        when(serviceDAO.findById("svc-1")).thenReturn(Optional.of(service));

        McpServiceSnapshotPO snapshot = new McpServiceSnapshotPO();
        snapshot.setId("snap-1");
        snapshot.setSnapshotContent("{}");
        when(snapshotDAO.findById("snap-1")).thenReturn(Optional.of(snapshot));

        assertThatThrownBy(() -> replayService.replay("svc-1", "log-1"))
            .isInstanceOf(DatiException.class)
            .hasMessageContaining(toolName)
            .satisfies(e -> assertThat(((DatiException) e).getCode()).isEqualTo(ErrorCode.INVALID_PARAMETER));
    }
}
