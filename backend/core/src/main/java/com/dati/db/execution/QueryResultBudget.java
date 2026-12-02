package com.dati.db.execution;

import com.dati.common.JsonUtils;
import com.dati.mcp.server.pojo.StatementResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

final class QueryResultBudget {
    private int remaining;

    QueryResultBudget(int bytes) {
        this.remaining = bytes;
    }

    StatementResult.SelectResult collect(ResultSet result, int maxRows) throws SQLException {
        var meta = result.getMetaData();
        int count = meta.getColumnCount();
        List<String> columns = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) columns.add(meta.getColumnLabel(i));
        int headerBytes = jsonBytes(columns) + 2;
        if (headerBytes > remaining) {
            remaining = 0;
            return StatementResult.select(List.of(), List.of(), true);
        }
        remaining -= headerBytes;
        List<List<Object>> rows = new ArrayList<>();
        boolean truncated = remaining < 0;
        readRows:
        while (!truncated && result.next()) {
            if (rows.size() >= maxRows) {
                truncated = true;
                break;
            }
            int bytes = rows.isEmpty() ? 2 : 3;
            List<Object> row = new ArrayList<>(count);
            for (int i = 1; i <= count; i++) {
                Object value = readCell(result, meta.getColumnType(i), i, remaining - bytes);
                if (value == TooLarge.VALUE) {
                    truncated = true;
                    break readRows;
                }
                bytes += jsonBytes(value) + (i == 1 ? 0 : 1);
                if (bytes > remaining) {
                    truncated = true;
                    break readRows;
                }
                row.add(value);
            }
            remaining -= bytes;
            rows.add(row);
        }
        return StatementResult.select(columns, rows, truncated);
    }

    private static Object readCell(ResultSet result, int type, int column, int bytes) throws SQLException {
        if (bytes < 1) return TooLarge.VALUE;
        try {
            switch (type) {
                case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR,
                     Types.LONGNVARCHAR, Types.CLOB, Types.NCLOB -> {
                    try (var reader = result.getCharacterStream(column)) {
                        if (reader == null) return null;
                        var text = new StringBuilder();
                        var buffer = new char[Math.min(4096, bytes)];
                        for (int read; (read = reader.read(buffer)) != -1;) {
                            if (read > bytes - text.length()) return TooLarge.VALUE;
                            text.append(buffer, 0, read);
                        }
                        return text.toString();
                    }
                }
                case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> {
                    try (var stream = result.getBinaryStream(column)) {
                        if (stream == null) return null;
                        int maxRawBytes = (bytes / 4) * 3;
                        byte[] value = stream.readNBytes(maxRawBytes + 1);
                        return value.length > maxRawBytes ? TooLarge.VALUE : value;
                    }
                }
                default -> {
                    return localTemporal(result.getObject(column));
                }
            }
        } catch (IOException e) {
            throw new SQLException("Could not read query result", e);
        }
    }

    // java.sql.Date/Timestamp extend java.util.Date, which JSON serializes as a UTC instant and shifts
    // the wall-clock value by the JVM offset; database DATE/DATETIME values carry no zone.
    private static Object localTemporal(Object value) {
        if (value instanceof java.sql.Date date) return date.toLocalDate();
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toLocalDateTime();
        return value;
    }

    private static int jsonBytes(Object value) {
        return JsonUtils.toJson(value).getBytes(StandardCharsets.UTF_8).length;
    }

    private enum TooLarge { VALUE }
}
