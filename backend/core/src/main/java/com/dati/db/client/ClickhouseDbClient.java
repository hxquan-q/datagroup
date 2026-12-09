package com.dati.db.client;

import com.dati.db.DbType;

import java.sql.Connection;
import java.sql.SQLException;

public class ClickhouseDbClient extends AbstractDbClient {

    @Override
    public DbType getDbType() {
        return DbType.CLICKHOUSE;
    }

    @Override
    protected String[] discoverableTableTypes() {
        return new String[]{"TABLE", "VIEW", "MEMORY TABLE", "LOG TABLE", "REMOTE TABLE", "MATERIALIZED VIEW"};
    }

    @Override
    public String getCurrentSchema(Connection connection) throws SQLException {
        return querySingleString(connection, "SELECT currentDatabase()");
    }
}
