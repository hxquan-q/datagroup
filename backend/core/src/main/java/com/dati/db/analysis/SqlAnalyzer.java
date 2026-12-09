package com.dati.db.analysis;

import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.parser.TokenMgrException;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Commit;
import net.sf.jsqlparser.statement.DescribeStatement;
import net.sf.jsqlparser.statement.ExplainStatement;
import net.sf.jsqlparser.statement.RollbackStatement;
import net.sf.jsqlparser.statement.SetStatement;
import net.sf.jsqlparser.statement.ShowColumnsStatement;
import net.sf.jsqlparser.statement.ShowStatement;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.alter.Alter;
import net.sf.jsqlparser.statement.create.index.CreateIndex;
import net.sf.jsqlparser.statement.create.table.CreateTable;
import net.sf.jsqlparser.statement.create.view.CreateView;
import net.sf.jsqlparser.statement.delete.Delete;
import net.sf.jsqlparser.statement.drop.Drop;
import net.sf.jsqlparser.statement.insert.Insert;
import net.sf.jsqlparser.statement.merge.Merge;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.WithItem;
import net.sf.jsqlparser.statement.show.ShowIndexStatement;
import net.sf.jsqlparser.statement.show.ShowTablesStatement;
import net.sf.jsqlparser.statement.truncate.Truncate;
import net.sf.jsqlparser.statement.update.Update;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class SqlAnalyzer {

    /** Matches BEGIN / START TRANSACTION — statements that JSqlParser 5.1 cannot parse. */
    private static final Pattern BEGIN_OR_START_PATTERN =
            Pattern.compile("^\\s*(BEGIN|START\\s+TRANSACTION)", Pattern.CASE_INSENSITIVE);

    private SqlAnalyzer() {}

    /**
     * Analyzes a rendered SQL string (with ? placeholders) and returns one
     * {@link SqlAnalysisResult.StatementAnalysis} per statement, including
     * referenced and created tables.
     *
     * @param sql the SQL to analyze; may be null
     * @return analysis result; empty statements and type=OTHER on blank input or parse failure
     */
    public static SqlAnalysisResult analyze(String sql) {
        return parse(sql).analysis();
    }

    public record ParsedSql(SqlAnalysisResult analysis, List<Statement> statements) {}

    public static ParsedSql parse(String sql) {
        if (sql == null || sql.isBlank()) {
            return new ParsedSql(emptyResult(), List.of());
        }

        try {
            Statements stmts = CCJSqlParserUtil.parseStatements(sql);
            return new ParsedSql(analyzeStatements(stmts), stmts.stream().filter(Objects::nonNull).toList());
        } catch (JSQLParserException | TokenMgrException e) {
            try {
                Statement stmt = CCJSqlParserUtil.parse(sql);
                return new ParsedSql(analyzeSingleStatement(stmt), List.of());
            } catch (JSQLParserException | TokenMgrException ex) {
                if (containsBeginOrStart(sql)) {
                    return new ParsedSql(transactionPreScan(sql), List.of());
                }
                return new ParsedSql(emptyResult(), List.of());
            }
        }
    }

    private static boolean containsBeginOrStart(String sql) {
        return BEGIN_OR_START_PATTERN.matcher(sql).find();
    }

    /**
     * Handles SQL containing BEGIN / START TRANSACTION that JSqlParser cannot parse.
     * Splits by semicolon and analyzes each segment individually.
     * <p>
     * Note: {@code split(";")} is a naive split that cannot distinguish semicolons
     * inside string literals (e.g. {@code 'hello;world'}). This is an acceptable
     * limitation because this code path only activates when JSqlParser fails on both
     * {@code parseStatements()} and {@code parse()}, which is rare in practice.
     * regex-detected transaction statements → TRANSACTION,
     * parseable segments → normal type detection + table extraction.
     */
    private static SqlAnalysisResult transactionPreScan(String sql) {
        String[] parts = sql.split(";");
        List<SqlAnalysisResult.StatementAnalysis> statements = new ArrayList<>();

        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;

            if (BEGIN_OR_START_PATTERN.matcher(trimmed).find()) {
                statements.add(new SqlAnalysisResult.StatementAnalysis(
                        SqlOperationType.TRANSACTION, Set.of(), Set.of()));
                continue;
            }

            try {
                Statement stmt = CCJSqlParserUtil.parse(trimmed);
                statements.add(analyzeStatement(stmt));
            } catch (JSQLParserException | TokenMgrException e) {
                statements.add(unanalyzable());
            }
        }

        return new SqlAnalysisResult(statements);
    }

    private static SqlAnalysisResult analyzeStatements(Statements stmts) {
        List<SqlAnalysisResult.StatementAnalysis> statements = stmts.stream()
                .filter(Objects::nonNull)
                .map(SqlAnalyzer::analyzeStatement)
                .toList();
        return new SqlAnalysisResult(statements);
    }

    private static SqlAnalysisResult analyzeSingleStatement(Statement stmt) {
        return new SqlAnalysisResult(List.of(analyzeStatement(stmt)));
    }

    private static SqlAnalysisResult.StatementAnalysis analyzeStatement(Statement stmt) {
        if (hasDataModifyingCte(stmt)) {
            return unanalyzable();
        }

        SqlOperationType type = detectOperationType(stmt);

        SchemaAwareTableFinder finder = new SchemaAwareTableFinder();
        if (!finder.extract(stmt)) {
            return unanalyzable();
        }

        Set<TableRef> referenced = new LinkedHashSet<>(finder.getTableRefs());
        Set<TableRef> created = new LinkedHashSet<>();

        if (stmt instanceof DescribeStatement describe) {
            TableRef target = toTableRef(describe.getTable());
            if (target != null) {
                referenced.add(target);
            }
        }
        if (stmt instanceof ExplainStatement explain) {
            TableRef target = toTableRef(explain.getTable());
            if (target != null) {
                referenced.add(target);
            }
        }

        if (stmt instanceof CreateTable createTable) {
            TableRef target = toTableRef(createTable.getTable());
            if (target != null) {
                created.add(target);
                referenced.remove(target);
            }
            TableRef likeTable = toTableRef(createTable.getLikeTable());
            if (likeTable != null) {
                referenced.add(likeTable);
            }
        }

        return new SqlAnalysisResult.StatementAnalysis(type, referenced, created);
    }

    private static TableRef toTableRef(Table table) {
        if (table == null) {
            return null;
        }
        String name = table.getUnquotedName();
        if (name == null || name.isBlank()) {
            return null;
        }
        return new TableRef(table.getUnquotedSchemaName(), name);
    }

    private static SqlAnalysisResult emptyResult() {
        return new SqlAnalysisResult(List.of());
    }

    /** A statement whose table references cannot be enumerated is denied downstream. */
    private static SqlAnalysisResult.StatementAnalysis unanalyzable() {
        return new SqlAnalysisResult.StatementAnalysis(SqlOperationType.OTHER, Set.of(), Set.of());
    }

    /** CTEs whose body is not a SELECT write data while the outer statement looks like a SELECT. */
    private static boolean hasDataModifyingCte(Statement stmt) {
        if (!(stmt instanceof Select select) || select.getWithItemsList() == null) {
            return false;
        }
        for (WithItem<?> item : select.getWithItemsList()) {
            if (!(item.getParenthesedStatement() instanceof ParenthesedSelect)) {
                return true;
            }
        }
        return false;
    }

    private static SqlOperationType detectOperationType(Statement stmt) {
        if (stmt instanceof Select)             return SqlOperationType.SELECT;
        if (stmt instanceof Insert)             return SqlOperationType.INSERT;
        if (stmt instanceof Update)             return SqlOperationType.UPDATE;
        if (stmt instanceof Delete)             return SqlOperationType.DELETE;
        if (stmt instanceof Merge)              return SqlOperationType.MERGE;
        if (isDDLStatement(stmt))               return SqlOperationType.DDL;
        if (isMetadataStatement(stmt))           return SqlOperationType.METADATA;
        if (stmt instanceof Commit)             return SqlOperationType.TRANSACTION;
        if (stmt instanceof RollbackStatement)  return SqlOperationType.TRANSACTION;
        if (stmt instanceof SetStatement)       return SqlOperationType.SET;
        return SqlOperationType.OTHER;
    }

    private static boolean isMetadataStatement(Statement stmt) {
        return stmt instanceof ShowStatement
                || stmt instanceof ShowTablesStatement
                || stmt instanceof ShowColumnsStatement
                || stmt instanceof ShowIndexStatement
                || stmt instanceof DescribeStatement
                || stmt instanceof ExplainStatement;
    }

    private static boolean isDDLStatement(Statement stmt) {
        return stmt instanceof CreateTable
                || stmt instanceof Alter
                || stmt instanceof Drop
                || stmt instanceof Truncate
                || stmt instanceof CreateIndex
                || stmt instanceof CreateView;
    }

    /**
     * Extends TablesNamesFinder to capture TableRef (schema + name) instead of plain strings.
     */
    private static class SchemaAwareTableFinder extends TablesNamesFinder<Void> {

        private final Set<TableRef> refs = new LinkedHashSet<>();
        private List<WithItem<?>> withItems = List.of();
        private boolean recursiveWith;
        private Set<String> cteNames = Set.of();

        /**
         * Returns false when TablesNamesFinder cannot walk a SELECT; the caller then
         * treats the statement as unanalyzable instead of trusting partial refs.
         * Non-SELECT statements legitimately have no table references to enumerate.
         */
        boolean extract(Statement stmt) {
            refs.clear();
            withItems = topLevelWithItems(stmt);
            recursiveWith = withItems.stream().anyMatch(WithItem::isRecursive);
            cteNames = cteNames(withItems);
            try {
                getTables(stmt);
                return true;
            } catch (UnsupportedOperationException e) {
                return !(stmt instanceof Select);
            } catch (ClassCastException e) {
                return false;
            }
        }

        /**
         * Inside the body of a top-level CTE only the CTEs declared before it, plus itself under
         * RECURSIVE, are in scope; a name matching a later CTE refers to a real table.
         */
        @Override
        public <S> Void visit(WithItem<?> item, S context) {
            int position = indexOf(item);
            if (position < 0) {
                return super.visit(item, context);
            }
            Set<String> enclosing = cteNames;
            cteNames = cteNames(withItems.subList(0, recursiveWith ? position + 1 : position));
            try {
                return super.visit(item, context);
            } finally {
                cteNames = enclosing;
            }
        }

        @Override
        public <S> Void visit(Table table, S context) {
            String name = table.getUnquotedName();
            String schema = table.getUnquotedSchemaName();
            if (name != null && (schema != null || !cteNames.contains(name))) {
                refs.add(new TableRef(schema, name));
            }
            return null;
        }

        Set<TableRef> getTableRefs() {
            return Set.copyOf(refs);
        }

        private int indexOf(WithItem<?> item) {
            for (int i = 0; i < withItems.size(); i++) {
                if (withItems.get(i) == item) {
                    return i;
                }
            }
            return -1;
        }

        private static List<WithItem<?>> topLevelWithItems(Statement stmt) {
            if (stmt instanceof Select sel && sel.getWithItemsList() != null) {
                return List.copyOf(sel.getWithItemsList());
            }
            return List.of();
        }

        private static Set<String> cteNames(List<WithItem<?>> items) {
            Set<String> names = new LinkedHashSet<>();
            for (WithItem<?> item : items) {
                if (item.getAliasName() != null) {
                    names.add(item.getAliasName());
                }
            }
            return names;
        }
    }
}
