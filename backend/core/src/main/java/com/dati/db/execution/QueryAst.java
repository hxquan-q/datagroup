package com.dati.db.execution;

import com.dati.db.analysis.SqlAnalyzer;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.ToolExecuteException;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.OracleHint;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.TableFunction;
import net.sf.jsqlparser.statement.select.WithItem;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.util.Locale;
import java.util.Set;

final class QueryAst extends TablesNamesFinder<Void> {
    private static final Set<String> SYSTEM_SCHEMAS = Set.of(
        "information_schema", "mysql", "pg_catalog", "performance_schema", "sys", "system");
    private static final Set<String> SIDE_EFFECT_FUNCTIONS = Set.of(
        "nextval", "setval", "set_config", "lo_import", "lo_export",
        "pg_read_file", "pg_read_binary_file", "pg_ls_dir", "load_file", "get_lock", "release_lock");

    private QueryAst() {}

    static SqlAnalyzer.ParsedSql parse(String sql) {
        var parsed = SqlAnalyzer.parse(sql);
        if (parsed.statements().isEmpty()) reject("could not parse a read-only SELECT");
        for (int i = 0; i < parsed.statements().size(); i++) {
            var statement = parsed.statements().get(i);
            if (!(statement instanceof PlainSelect || statement instanceof SetOperationList)) {
                reject(parsed.analysis().statements().get(i).type() + " not allowed; the pipeline accepts read-only SELECT");
            }
            new QueryAst().getTables(statement);
        }
        return parsed;
    }

    static void validateDefaultSchema(SqlAnalyzer.ParsedSql parsed, String defaultSchema) {
        if (SYSTEM_SCHEMAS.contains(normalize(defaultSchema))
            && parsed.analysis().referencedTables().stream().anyMatch(table -> table.schema() == null)) {
            reject("cannot query system schema " + defaultSchema);
        }
    }

    @Override
    public <S> Void visit(PlainSelect select, S context) {
        if ((select.getIntoTables() != null && !select.getIntoTables().isEmpty())
            || select.getIntoTempTable() != null || select.getForMode() != null || select.getForClause() != null) {
            reject("SELECT INTO and locking SELECT statements are not allowed");
        }
        select.setOracleHint(null);
        return super.visit(select, context);
    }

    @Override
    public <S> Void visit(WithItem<?> item, S context) {
        if (!(item.getParenthesedStatement() instanceof ParenthesedSelect)) {
            reject("common table expressions must be read-only");
        }
        return super.visit(item, context);
    }

    @Override
    public <S> Void visit(Table table, S context) {
        if (SYSTEM_SCHEMAS.contains(normalize(table.getSchemaName()))) {
            reject("cannot query system schema " + table.getSchemaName());
        }
        return super.visit(table, context);
    }

    @Override
    public <S> Void visit(TableFunction function, S context) {
        throw new ToolExecuteException(ToolError.SQL_POLICY_VIOLATION, "table functions are not allowed");
    }

    @Override
    public <S> Void visit(Function function, S context) {
        if (SIDE_EFFECT_FUNCTIONS.contains(normalize(function.getName()))) {
            reject("function is not allowed: " + function.getName());
        }
        return super.visit(function, context);
    }

    static void capRows(Select select, int probeRows) {
        if (select.getFetch() != null) return;
        var limit = select.getLimit();
        if (limit == null) {
            limit = new Limit();
            limit.setRowCount(new LongValue(probeRows));
            select.setLimit(limit);
        } else if (limit.getRowCount() instanceof LongValue value && value.getValue() > probeRows) {
            limit.setRowCount(new LongValue(probeRows));
        }
    }

    static void applyMysqlTimeout(Select select, int seconds) {
        switch (select) {
            case PlainSelect plain -> {
                var hint = new OracleHint();
                hint.setValue("MAX_EXECUTION_TIME(" + seconds * 1000L + ")");
                plain.setOracleHint(hint);
            }
            case SetOperationList set -> applyMysqlTimeout(set.getSelect(0), seconds);
            case ParenthesedSelect nested -> applyMysqlTimeout(nested.getSelect(), seconds);
            default -> { }
        }
    }

    private static String normalize(String identifier) {
        return identifier == null ? "" : identifier.replace("\"", "").replace("`", "").toLowerCase(Locale.ROOT);
    }

    private static void reject(String detail) {
        throw new ToolExecuteException(ToolError.SQL_POLICY_VIOLATION, detail);
    }
}
