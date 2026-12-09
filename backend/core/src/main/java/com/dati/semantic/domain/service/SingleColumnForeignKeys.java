package com.dati.semantic.domain.service;

import com.dati.datasource.repository.po.TableForeignKeyPO;
import com.dati.datasource.repository.po.TableInfoPO;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Physical constraints whose column pair can be used as a complete join. */
final class SingleColumnForeignKeys {
    private record Constraint(String tableId, String schema, String target, String name) {
        Constraint unnamed() {
            return new Constraint(tableId, schema, target, null);
        }
    }

    private SingleColumnForeignKeys() {}

    static List<TableForeignKeyPO> select(List<TableForeignKeyPO> rows, Collection<TableInfoPO> tables) {
        Map<String, String> tableNames = new HashMap<>();
        tables.forEach(table -> tableNames.put(table.getId(), table.getName()));
        Set<Constraint> excluded = new HashSet<>();
        Set<Constraint> seen = new HashSet<>();
        for (var row : rows) {
            var key = constraint(row);
            if (key.name() != null && !seen.add(key)) excluded.add(key);
            if (row.getKeySeq() == null || row.getKeySeq() != 1) {
                excluded.add(key);
                if (hasGeneratedName(row, tableNames)) excluded.add(key.unnamed());
            }
        }
        return rows.stream().filter(row -> {
            var key = constraint(row);
            return !excluded.contains(key)
                && !(hasGeneratedName(row, tableNames) && excluded.contains(key.unnamed()));
        }).toList();
    }

    private static Constraint constraint(TableForeignKeyPO row) {
        return new Constraint(row.getTableId(), row.getRefSchema(), row.getRefTable(), row.getName());
    }

    // A per-column label assigned during metadata sync cannot identify all parts of an unnamed constraint.
    private static boolean hasGeneratedName(TableForeignKeyPO row, Map<String, String> tables) {
        return row.getName() == null || row.getName().isBlank()
            || row.getName().equals(tables.get(row.getTableId()) + "_" + row.getColumnName() + "_fk");
    }
}
