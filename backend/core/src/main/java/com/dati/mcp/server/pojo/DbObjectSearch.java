package com.dati.mcp.server.pojo;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * One page of the database objects of a kind that match a search in one schema. {@code total} counts every match the
 * service may see, so {@code offset + objects.size() < total} means more pages remain.
 */
public record DbObjectSearch(
    String schema,
    String objectType,
    String detailLevel,
    int total,
    int offset,
    List<DbObject> objects
) implements ToolTestData {

    /**
     * A table, view, stored procedure, function, trigger, or event. Fields beyond schema, name, and type follow the
     * detail level and the kind; {@code error} explains a missing {@code ddl} at the full_ddl level.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DbObject(
        String schema,
        String name,
        String type,
        String comment,
        String parameters,
        String returns,
        String table,
        String timing,
        String schedule,
        String status,
        String ddl,
        String error
    ) {
        public static DbObject named(String schema, String name, String type) {
            return new DbObject(schema, name, type, null, null, null, null, null, null, null, null, null);
        }

        public DbObject withParameters(String value) {
            return new DbObject(schema, name, type, comment, value, returns, table, timing, schedule, status, ddl, error);
        }

        public DbObject withDdl(String value, String failure) {
            return new DbObject(schema, name, type, comment, parameters, returns, table, timing, schedule, status, value,
                failure);
        }
    }
}
