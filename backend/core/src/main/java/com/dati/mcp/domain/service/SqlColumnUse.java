package com.dati.mcp.domain.service;

import com.dati.db.rewrite.TableKey;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.service.InAppColumnPolicy.Decision;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.RowGetExpression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.parser.SimpleNode;
import net.sf.jsqlparser.parser.Token;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.MultiPartName;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.ParenthesedFromItem;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.Values;
import net.sf.jsqlparser.statement.select.WithItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Resolves every column a SELECT reads against known table columns and refuses sensitive ones. It walks the parse
 * tree instead of the statement visitors, because those skip clauses such as ORDER BY and window definitions, and
 * compares the tree with the token stream so a construct the tree does not describe is refused, not overlooked.
 *
 * <p>Every column is checked where it is read from a table, so an alias, CTE or subquery cannot hide a sensitive
 * source, and a reference to an output of a CTE or subquery is safe once that output is known to exist.
 */
final class SqlColumnUse {
    private static final Set<String> TIME_UNITS = Set.of("microsecond", "millisecond", "second", "minute", "hour",
        "day", "week", "month", "quarter", "year", "isoweek", "doy", "dow", "epoch");
    /** Functions that read tables or server state named in a string argument. */
    private static final Pattern READING_FUNCTIONS = Pattern.compile(
        "dblink.*|.*_to_xml.*|pg_.*|current_setting|dictget.*|joinget.*|file|url|query_to_.*");
    private static final Set<String> BEFORE_WILDCARD = Set.of("select", "distinct", "all", ",", ".", "(");
    private static final Set<String> AFTER_WILDCARD = Set.of(",", ")", "from", ";", "", "except", "exclude", "replace",
        "union", "where", "order", "limit");
    /** Keeps label counts of nested wildcard joins from overflowing. */
    private static final int MAX_LABEL_COUNT = 1_000_000;

    /** A column that the known tables and aliases of the statement do not define. */
    static final class UnknownColumn extends RuntimeException {
        UnknownColumn(String column) {
            super(column);
        }
    }

    /** The rows of a CTE or subquery. {@code names} renames its columns; {@code body} is null when it is no SELECT. */
    private record Rows(Select body, List<String> names) {}

    /** One item of a FROM clause. Both parts are set when a CTE has the name of a known table. */
    private record Source(String alias, TableKey table, List<Rows> derived) {}

    /** Columns of each table: the stored spelling by lower-case name. */
    private final Map<TableKey, Map<String, String>> tables = new HashMap<>();
    private final String defaultSchema;
    /** Every column reference with the SELECT block it belongs to; null outside of any block. */
    private final Map<Column, PlainSelect> columns = new IdentityHashMap<>();
    private final Map<Column, Token> columnTokens = new IdentityHashMap<>();
    private final Map<PlainSelect, SimpleNode> selects = new IdentityHashMap<>();
    private final Map<PlainSelect, PlainSelect> enclosing = new IdentityHashMap<>();
    /** The first branch of a set operation, which names the columns its ORDER BY can use. */
    private final Map<PlainSelect, Select> firstBranch = new IdentityHashMap<>();
    private final Map<PlainSelect, List<Source>> sources = new IdentityHashMap<>();
    private final Map<PlainSelect, Map<String, Integer>> labels = new IdentityHashMap<>();
    private final Set<String> aliases = new HashSet<>();
    private final Map<String, List<Rows>> ctes = new HashMap<>();
    /** Tokens that the tree reports as column references or alias definitions. */
    private final Set<Token> reported = Collections.newSetFromMap(new IdentityHashMap<>());
    /** Table, schema and function names: words that name something other than a column. */
    private final Set<String> otherNames = new HashSet<>();
    private final Map<String, List<TableKey>> tableAliases = new HashMap<>();
    private final Set<String> derivedAliases = new HashSet<>();
    private Select statement;
    private int wildcards;

    private SqlColumnUse(Map<TableKey, List<String>> known, String defaultSchema) {
        known.forEach((table, names) -> {
            var spelling = new HashMap<String, String>();
            names.forEach(name -> spelling.put(lower(name), name));
            tables.put(table, spelling);
        });
        this.defaultSchema = defaultSchema;
    }

    /**
     * Checks one read-only SELECT.
     *
     * @param known columns of every table the statement may read
     * @throws UnknownColumn        when a column cannot be resolved
     * @throws ToolExecuteException when a sensitive column is read or a construct cannot be checked
     */
    static SqlColumnUse check(String sql, Map<TableKey, List<String>> known, String defaultSchema) {
        var use = new SqlColumnUse(known, defaultSchema);
        SimpleNode root;
        try {
            var parser = CCJSqlParserUtil.newParser(sql).withAllowComplexParsing(true);
            parser.Statements();
            root = (SimpleNode) parser.getASTRoot();
        } catch (Exception e) {
            throw unsupported("the statement");
        }
        use.collect(root, null);
        use.resolveSources();
        use.checkColumns();
        use.checkTokens(root.jjtGetFirstToken());
        return use;
    }

    /** How often each lower-case column label is expected in the result, with wildcards expanded from the metadata. */
    Map<String, Integer> labels() {
        return Map.copyOf(labels(statement));
    }

    boolean wildcard() {
        return wildcards > 0;
    }

    private void collect(SimpleNode node, PlainSelect block) {
        Object value = node.jjtGetValue();
        if ("WithItem".equals(node.toString())) {
            for (int i = 0; i < node.jjtGetNumChildren(); i++) {
                var child = (SimpleNode) node.jjtGetChild(i);
                // The column list of a CTE defines names; it does not read them.
                if (child.jjtGetValue() instanceof SelectItem<?> item && item.getExpression() instanceof Column named) {
                    aliases.add(lower(named.getUnquotedColumnName()));
                    report(child, named);
                } else {
                    collect(child, block);
                }
            }
            return;
        }
        switch (value) {
            case Column column -> {
                columns.put(column, block);
                columnTokens.putIfAbsent(column, node.jjtGetFirstToken());
                report(node, column);
            }
            case RowGetExpression row -> throw new UnknownColumn(row.toString());
            case Function function -> {
                String name = lower(function.getName());
                if (READING_FUNCTIONS.matcher(name).matches()) throw unsupported("function " + function.getName());
                otherNames.add(name);
            }
            case SelectItem<?> item when item.getAlias() != null -> {
                String alias = lower(item.getAlias().getUnquotedName());
                aliases.add(alias);
                if (unquoted(node.jjtGetLastToken()).equals(alias)) reported.add(node.jjtGetLastToken());
            }
            case null, default -> { }
        }
        if (value instanceof Select select) {
            if (statement == null) statement = select;
            if (select.getWithItemsList() != null) select.getWithItemsList().forEach(this::cte);
        }
        if (value instanceof SetOperationList union) {
            for (var branch : union.getSelects()) {
                if (branch instanceof PlainSelect plain) firstBranch.put(plain, union.getSelects().getFirst());
            }
        }
        PlainSelect inner = block;
        if (value instanceof PlainSelect select && selects.putIfAbsent(select, node) == null) enclosing.put(select, block);
        if (value instanceof PlainSelect select) inner = select;
        for (int i = 0; i < node.jjtGetNumChildren(); i++) collect((SimpleNode) node.jjtGetChild(i), inner);
    }

    private void report(SimpleNode node, Column column) {
        String name = lower(column.getUnquotedColumnName());
        String qualifier = qualifier(column);
        for (var token = node.jjtGetFirstToken(); token != null; token = token.next) {
            String text = unquoted(token);
            if (text.equals(name) || text.equals(qualifier)) reported.add(token);
            if (token == node.jjtGetLastToken()) return;
        }
    }

    private void cte(WithItem<?> item) {
        var names = item.getWithItemList();
        Select body = item.getParenthesedStatement() instanceof ParenthesedSelect select ? select : null;
        ctes.computeIfAbsent(lower(item.getUnquotedAliasName()), key -> new ArrayList<>()).add(new Rows(body,
            names == null || names.isEmpty() ? null : names.stream().map(SqlColumnUse::label).toList()));
    }

    private void resolveSources() {
        for (var select : selects.keySet()) {
            if (select.getLateralViews() != null && !select.getLateralViews().isEmpty()) throw unsupported("LATERAL VIEW");
            var found = new ArrayList<Source>();
            if (select.getFromItem() != null) source(select.getFromItem(), found);
            joins(select.getJoins(), found);
            sources.put(select, found);
            for (var source : found) {
                if (source.table() != null) {
                    tableAliases.computeIfAbsent(source.alias(), key -> new ArrayList<>()).add(source.table());
                }
                if (source.derived() != null && source.alias() != null) derivedAliases.add(source.alias());
            }
            for (var item : select.getSelectItems()) wildcard(item, found);
        }
    }

    private void wildcard(SelectItem<?> item, List<Source> from) {
        if (!(item.getExpression() instanceof AllColumns)) return;
        var read = wildcardSources(item, from);
        if (read.isEmpty() && item.getExpression() instanceof AllTableColumns all) throw new UnknownColumn(all.toString());
        wildcards++;
        for (var source : read) {
            if (source.table() == null) continue;
            tables.get(source.table()).values().stream()
                .filter(name -> InAppColumnPolicy.blocks(source.table().name(), name)).sorted().findFirst()
                .ifPresent(name -> {
                    throw sensitive(source.table().qualifiedName() + "." + lower(name));
                });
        }
    }

    private static List<Source> wildcardSources(SelectItem<?> item, List<Source> from) {
        if (!(item.getExpression() instanceof AllTableColumns all)) return from;
        String alias = lower(all.getTable().getUnquotedName());
        return from.stream().filter(source -> alias.equals(source.alias())).toList();
    }

    private void joins(List<Join> joins, List<Source> found) {
        if (joins == null) return;
        for (var join : joins) {
            if (join.isNatural()) throw unsupported("NATURAL JOIN");
            source(join.getFromItem(), found);
        }
    }

    private void source(FromItem item, List<Source> found) {
        if (item.getPivot() != null || item.getUnPivot() != null) throw unsupported("PIVOT");
        switch (item) {
            case Table table -> {
                String name = lower(table.getUnquotedName());
                String schema = table.getUnquotedSchemaName();
                String alias = table.getAlias() == null ? name : alias(table.getAlias());
                var key = new TableKey(schema == null ? defaultSchema : schema, table.getUnquotedName());
                otherNames.add(name);
                otherNames.add(alias);
                if (schema != null) otherNames.add(lower(schema));
                boolean known = tables.containsKey(key);
                var cte = schema == null ? ctes.get(name) : null;
                if (!known && cte == null) throw unsupported("table " + key.qualifiedName() + " in this position");
                // Renamed table columns would hide which column is read.
                if (renamed(table.getAlias()) != null) throw unsupported("a column list on a table alias");
                found.add(new Source(alias, known ? key : null, cte));
            }
            case ParenthesedSelect nested -> found.add(derived(nested, nested.getAlias()));
            case Values values -> found.add(derived(null, values.getAlias()));
            case ParenthesedFromItem group when group.getAlias() == null -> {
                source(group.getFromItem(), found);
                joins(group.getJoins(), found);
            }
            default -> throw unsupported(item.getClass().getSimpleName());
        }
    }

    private Source derived(Select body, Alias alias) {
        return new Source(alias == null ? null : alias(alias), null, List.of(new Rows(body, renamed(alias))));
    }

    private static List<String> renamed(Alias alias) {
        return alias == null || alias.getAliasColumns() == null || alias.getAliasColumns().isEmpty() ? null
            : alias.getAliasColumns().stream().map(column -> lower(MultiPartName.unquote(column.name))).toList();
    }

    private String alias(Alias alias) {
        var names = renamed(alias);
        if (names != null) {
            aliases.addAll(names);
            otherNames.addAll(names);
        }
        String name = lower(alias.getUnquotedName());
        otherNames.add(name);
        return name;
    }

    /** The label of a select item, or null when the database makes one up. */
    private static String label(SelectItem<?> item) {
        return item.getAlias() != null ? lower(item.getAlias().getUnquotedName())
            : item.getExpression() instanceof Column column ? lower(column.getUnquotedColumnName()) : null;
    }

    private Map<String, Integer> labels(Select select) {
        return switch (select) {
            case ParenthesedSelect nested -> labels(nested.getSelect());
            case SetOperationList union -> labels(union.getSelects().getFirst());
            case PlainSelect plain when labels.containsKey(plain) -> labels.get(plain);
            case PlainSelect plain -> {
                // A recursive CTE takes its column names from the branch that does not refer to itself.
                labels.put(plain, Map.of());
                var found = new HashMap<String, Integer>();
                for (var item : plain.getSelectItems()) {
                    if (!(item.getExpression() instanceof AllColumns)) {
                        String label = label(item);
                        if (label != null) add(found, label, 1);
                        continue;
                    }
                    for (var source : wildcardSources(item, sources.getOrDefault(plain, List.of()))) {
                        if (source.table() != null) tables.get(source.table()).keySet().forEach(name -> add(found, name, 1));
                        else labels(source.derived()).forEach((name, count) -> add(found, name, count));
                    }
                }
                labels.put(plain, found);
                yield found;
            }
            case null, default -> Map.of();
        };
    }

    /** Labels every candidate defines; a CTE name used twice in one statement has several. */
    private Map<String, Integer> labels(List<Rows> candidates) {
        Map<String, Integer> common = null;
        for (var rows : candidates) {
            Map<String, Integer> own = new HashMap<>();
            if (rows.names() == null) {
                own.putAll(labels(rows.body()));
            } else {
                rows.names().forEach(name -> add(own, name, 1));
            }
            if (common != null) {
                var before = common;
                own.keySet().retainAll(before.keySet());
                own.replaceAll((name, count) -> Math.min(count, before.get(name)));
            }
            common = own;
        }
        return common == null ? Map.of() : common;
    }

    private static void add(Map<String, Integer> labels, String label, int count) {
        labels.merge(label, count, (a, b) -> Math.min(MAX_LABEL_COUNT, a + b));
    }

    private void checkColumns() {
        var physical = new HashSet<String>();
        tables.values().forEach(names -> physical.addAll(names.keySet()));
        for (var column : columns.keySet()) {
            String name = lower(column.getUnquotedColumnName());
            if (InAppColumnPolicy.isProtected(column.getUnquotedColumnName())) throw sensitive(column.getUnquotedColumnName());
            String qualifier = qualifier(column);
            // A bare table alias reads the whole row.
            if (qualifier == null && tableAliases.containsKey(name)) throw new UnknownColumn(column.getFullyQualifiedName());
            if (isName(column.getUnquotedColumnName())) {
                checkName(column, name, qualifier);
                continue;
            }
            boolean known;
            if (qualifier == null) {
                known = physical.contains(name) || aliases.contains(name) || TIME_UNITS.contains(name);
            } else if (derivedAliases.contains(qualifier)) {
                known = physical.contains(name) || aliases.contains(name);
            } else {
                known = tableAliases.getOrDefault(qualifier, List.of()).stream()
                    .anyMatch(table -> tables.get(table).containsKey(name));
            }
            if (!known) throw new UnknownColumn(column.getFullyQualifiedName());
        }
    }

    /** Whether the column needs its source to be decided, in the spelling of the statement or of any table. */
    private boolean isName(String column) {
        return InAppColumnPolicy.classify(column) != Decision.ALLOWED || tables.values().stream()
            .map(names -> names.get(lower(column)))
            .anyMatch(stored -> stored != null && InAppColumnPolicy.classify(stored) != Decision.ALLOWED);
    }

    /**
     * Finds the sources a name can come from, starting at its own SELECT block, and refuses it when any of them
     * blocks it or none is known to have it.
     */
    private void checkName(Column column, String name, String qualifier) {
        var own = columns.get(column);
        // The ORDER BY of a parenthesized statement or union sees nothing but its output columns.
        if (own == null && qualifier == null && labels(statement).containsKey(name)) return;
        for (var block = own; block != null; block = enclosing.get(block)) {
            var candidates = sources.get(block).stream()
                .filter(source -> qualifier == null || qualifier.equals(source.alias())).toList();
            boolean found = false;
            for (var source : candidates) {
                if (source.table() != null && (source.derived() != null || tables.get(source.table()).containsKey(name))) {
                    if (blocks(source.table(), name)) throw sensitive(column.getUnquotedColumnName());
                    found |= tables.get(source.table()).containsKey(name);
                }
                found |= source.derived() != null && labels(source.derived()).containsKey(name);
            }
            if (found || qualifier == null && block == own && usesOutput(column, name, own)) return;
            // Metadata may lack a column of this block that the database would read before an outer one.
            if (qualifier != null && !candidates.isEmpty()
                || candidates.stream().anyMatch(source -> source.table() != null && blocks(source.table(), name))) break;
        }
        if (InAppColumnPolicy.classify(column.getUnquotedColumnName()) == Decision.BY_TABLE) {
            throw new UnknownColumn(column.getFullyQualifiedName());
        }
        throw sensitive(column.getUnquotedColumnName());
    }

    private boolean blocks(TableKey table, String name) {
        return InAppColumnPolicy.blocks(table.name(), tables.get(table).getOrDefault(name, name));
    }

    /** Whether a reference stands in GROUP BY, HAVING or ORDER BY, where it can name an output of its own SELECT. */
    private boolean usesOutput(Column column, String name, PlainSelect select) {
        if (!labels(select).containsKey(name) && !labels(firstBranch.getOrDefault(select, select)).containsKey(name)) {
            return false;
        }
        var target = columnTokens.get(column);
        var node = selects.get(select);
        boolean tail = false;
        int depth = 0;
        for (var token = node.jjtGetFirstToken(); token != null; token = token.next) {
            if (token == target) return tail;
            String text = lower(token.image);
            if ("(".equals(text)) depth++;
            if (")".equals(text)) depth--;
            tail |= depth == 0 && ("having".equals(text) || ("group".equals(text) || "order".equals(text))
                && token.next != null && "by".equalsIgnoreCase(token.next.image));
            if (token == node.jjtGetLastToken()) return false;
        }
        return false;
    }

    /** Catches sensitive names, wildcards and SELECT blocks that the parse tree did not report. */
    private void checkTokens(Token first) {
        if (first == null) throw unsupported("the statement");
        int blocks = 0;
        int stars = 0;
        String beforePrevious = "";
        String previous = "";
        for (var token = first; token != null && token.kind != 0; token = token.next) {
            String text = lower(token.image);
            String next = token.next == null || token.next.kind == 0 ? "" : lower(token.next.image);
            if ("select".equals(text)) blocks++;
            if ("table".equals(text)) throw unsupported("TABLE");
            // Databases disagree on where literals such as q'{...}' end, so one may run SQL hidden inside them.
            if (text.endsWith("'") && !text.startsWith("'")) throw unsupported("a prefixed string literal");
            boolean count = "count".equals(beforePrevious) && "(".equals(previous) && ")".equals(next);
            if ("*".equals(text) && !count && (BEFORE_WILDCARD.contains(previous) || AFTER_WILDCARD.contains(next))) stars++;
            if (!text.endsWith("'")) checkToken(token);
            beforePrevious = previous;
            previous = text;
        }
        if (blocks != selects.size() || stars != wildcards) throw unsupported("a nested wildcard or subquery");
    }

    private void checkToken(Token token) {
        String spelled = MultiPartName.unquote(token.image);
        if (InAppColumnPolicy.classify(spelled) == Decision.ALLOWED) return;
        boolean known = reported.contains(token);
        if (known && !InAppColumnPolicy.isProtected(spelled)) return;
        String name = lower(spelled);
        boolean physical = tables.values().stream().anyMatch(names -> names.containsKey(name));
        if (physical || !known && !otherNames.contains(name) && !ctes.containsKey(name)) throw sensitive(name);
    }

    private static ToolExecuteException sensitive(String column) {
        return new ToolExecuteException(ToolError.SENSITIVE_COLUMN, column);
    }

    private static ToolExecuteException unsupported(String construct) {
        return new ToolExecuteException(ToolError.SQL_POLICY_VIOLATION, construct + " cannot be checked for ad hoc SQL");
    }

    private static String qualifier(Column column) {
        return column.getTable() == null ? null : lower(column.getTable().getUnquotedName());
    }

    private static String unquoted(Token token) {
        return lower(MultiPartName.unquote(token.image));
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }
}
