package com.dati.semantic.domain.service;

import com.dati.datasource.domain.service.JdbcMetaService;
import com.dati.datasource.domain.service.TableStructureSyncService;
import com.dati.datasource.repository.dao.TableForeignKeyDAO;
import com.dati.datasource.repository.po.TableForeignKeyPO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.db.ForeignKey;
import com.dati.db.client.PostgresqlDbClient;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.sql.DriverManager;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest
@ActiveProfiles("test")
class SingleColumnForeignKeysTest {
    @Autowired private TableForeignKeyDAO foreignKeys;
    @Autowired private EntityManager entityManager;

    @Test
    void independentConstraintSurvivesCompositeForeignKeyToTheSameTable() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:station_keys");
             var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE station (id INT PRIMARY KEY, tenant INT, UNIQUE(tenant,id))");
            sql.execute("""
                CREATE TABLE event_log (
                    station_id INT, tenant INT,
                    CONSTRAINT station_fk FOREIGN KEY(station_id) REFERENCES station(id),
                    CONSTRAINT tenant_station_fk FOREIGN KEY(tenant,station_id) REFERENCES station(tenant,id))
                """);
            var metadata = mock(JdbcMetaService.class);
            when(metadata.getImportedKeys("db", "PUBLIC", "EVENT_LOG"))
                .thenReturn(new PostgresqlDbClient().getImportedKeys(connection, "PUBLIC", "EVENT_LOG"));
            var sync = new TableStructureSyncService(metadata, foreignKeys);
            assertThat(sync.syncForeignKeys("db", "events", "PUBLIC", "EVENT_LOG")).isEmpty();
            foreignKeys.flush();
            entityManager.clear();
            var rows = foreignKeys.findByTableIdIn(List.of("events"));
            assertThat(rows).hasSize(3);
            var table = new TableInfoPO();
            table.setId("events");
            table.setName("EVENT_LOG");
            assertThat(SingleColumnForeignKeys.select(rows, List.of(table))).extracting(TableForeignKeyPO::getName)
                .containsExactly("STATION_FK");

            rows.stream().filter(key -> key.getName().equals("TENANT_STATION_FK"))
                .forEach(key -> key.setName("EVENT_LOG_" + key.getColumnName() + "_fk"));
            assertThat(SingleColumnForeignKeys.select(rows, List.of(table))).extracting(TableForeignKeyPO::getName)
                .containsExactly("STATION_FK");
        }
    }

    @Test
    void unnamedConstraintsRetainTheirOrdinalWithoutInventingAName() throws Exception {
        var metadata = mock(JdbcMetaService.class);
        var source = new TableInfoPO();
        source.setName("transaction_lines");
        source.setId("transactions");
        when(metadata.getImportedKeys("db", "public", source.getName())).thenReturn(List.of(
            new ForeignKey(null, "shop", "public", "registers", "shop", null, null, (short) 1),
            new ForeignKey(null, "register", "public", "registers", "id", null, null, (short) 2),
            new ForeignKey(null, "product", "public", "products", "id", null, null, (short) 1)));
        var sync = new TableStructureSyncService(metadata, foreignKeys);
        assertThat(sync.syncForeignKeys("db", source.getId(), "public", source.getName())).isEmpty();
        foreignKeys.flush();
        entityManager.clear();
        var rows = foreignKeys.findByTableId(source.getId());
        assertThat(rows).hasSize(3).allMatch(row -> row.getName() == null);
        assertThat(SingleColumnForeignKeys.select(rows, List.of(source))).extracting(TableForeignKeyPO::getColumnName)
            .containsExactly("product");
    }
}
