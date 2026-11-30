package com.dati.datasource.domain.service;

import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.db.ForeignKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("TableStructureSyncService unit tests")
class TableStructureSyncServiceTest {

    @Mock
    private JdbcMetaService jdbcMetaService;
    @Mock
    private TableForeignKeyDAO tableForeignKeyDAO;

    private TableStructureSyncService tableStructureSyncService;

    @BeforeEach
    void setUp() {
        tableStructureSyncService = new TableStructureSyncService(jdbcMetaService, tableForeignKeyDAO);
    }

    @Test
    @DisplayName("failed foreign key read retains the stored snapshot")
    void failedReadRetainsSnapshot() throws SQLException {
        when(jdbcMetaService.getImportedKeys("ds-1", "public", "orders"))
            .thenThrow(new SQLException("connection refused"));

        Optional<String> error = tableStructureSyncService.syncForeignKeys("ds-1", "table-1", "public", "orders");

        assertThat(error).contains("Could not read foreign key metadata: java.sql.SQLException: connection refused");
        verifyNoInteractions(tableForeignKeyDAO);
    }

    @Test
    @DisplayName("successful read with no foreign keys clears the stored snapshot")
    void emptyReadClearsSnapshot() throws SQLException {
        when(jdbcMetaService.getImportedKeys("ds-1", "public", "orders")).thenReturn(List.of());

        Optional<String> error = tableStructureSyncService.syncForeignKeys("ds-1", "table-1", "public", "orders");

        assertThat(error).isEmpty();
        verify(tableForeignKeyDAO).deleteByTableId("table-1");
        verifyNoMoreInteractions(tableForeignKeyDAO);
    }

    @Test
    @DisplayName("successful read persists the refreshed foreign key snapshot")
    void successfulReadPersistsSnapshot() throws SQLException {
        ForeignKey foreignKey = new ForeignKey("orders_customer_fk", "customer_id", "public", "customers",
            "id", "NO ACTION", "CASCADE", (short) 1);
        when(jdbcMetaService.getImportedKeys("ds-1", "public", "orders")).thenReturn(List.of(foreignKey));

        Optional<String> error = tableStructureSyncService.syncForeignKeys("ds-1", "table-1", "public", "orders");

        assertThat(error).isEmpty();
        verify(tableForeignKeyDAO).deleteByTableId("table-1");
        verify(tableForeignKeyDAO).saveAll(argThat(rows -> {
            List<com.dati.datasource.repository.po.TableForeignKeyPO> savedRows = StreamSupport.stream(rows.spliterator(), false).toList();
            return savedRows.size() == 1
                && savedRows.get(0).getName().equals("orders_customer_fk")
                && savedRows.get(0).getColumnName().equals("customer_id")
                && savedRows.get(0).getRefTable().equals("customers");
        }));
    }
}
