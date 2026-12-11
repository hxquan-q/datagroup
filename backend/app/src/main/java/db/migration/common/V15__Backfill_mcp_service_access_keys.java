package db.migration.common;

import com.dati.base.EncryptionUtils;
import com.dati.mcp.domain.service.McpAccessKey;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/**
 * Gives every MCP service without an access key a newly generated, encrypted one, issued by the service's creator.
 * Timestamps are written in UTC, as Hibernate binds {@link Instant} columns.
 */
public class V15__Backfill_mcp_service_access_keys extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        List<String[]> services = new ArrayList<>();
        try (Statement select = connection.createStatement();
             ResultSet rows = select.executeQuery("select id, created_by from mcp_service where access_key is null")) {
            while (rows.next()) {
                services.add(new String[] {rows.getString(1), rows.getString(2)});
            }
        }
        Timestamp now = Timestamp.from(Instant.now());
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        try (PreparedStatement update = connection.prepareStatement("""
                update mcp_service set access_key = ?, access_key_rotated_at = ?, access_key_rotated_by = ?
                where id = ?""")) {
            for (String[] service : services) {
                update.setString(1, EncryptionUtils.encrypt(McpAccessKey.generate()));
                update.setTimestamp(2, now, utc);
                update.setString(3, service[1]);
                update.setString(4, service[0]);
                update.addBatch();
            }
            update.executeBatch();
        }
    }
}
