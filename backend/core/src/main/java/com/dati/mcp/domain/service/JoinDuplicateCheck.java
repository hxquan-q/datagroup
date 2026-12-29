package com.dati.mcp.domain.service;

import com.dati.db.rewrite.TableKey;
import com.dati.mcp.domain.model.McpServiceSnapshot.TableRelationDraft;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.server.pojo.JoinCheck;
import lombok.extern.slf4j.Slf4j;
import net.sf.jsqlparser.expression.AnalyticExpression;
import net.sf.jsqlparser.expression.AnalyticType;
import net.sf.jsqlparser.expression.CaseExpression;
import net.sf.jsqlparser.expression.CastExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.SignedExpression;
import net.sf.jsqlparser.expression.operators.arithmetic.Addition;
import net.sf.jsqlparser.expression.operators.arithmetic.Division;
import net.sf.jsqlparser.expression.operators.arithmetic.Multiplication;
import net.sf.jsqlparser.expression.operators.arithmetic.Subtraction;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.expression.operators.relational.EqualsTo;
import net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.MultiPartName;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Finds SUM, AVG and COUNT arguments whose values are repeated by a join. The walk starts at the source that owns
 * the aggregated column and follows the equality joins of the same SELECT: crossing a confirmed relation from its
 * one side to its many side repeats the value. CTEs and subqueries that keep their row grain are followed to the
 * tables behind them, and ones that aggregate to the join key count as unique on it.
 *
 * <p>A statement is rejected only when the repetition is proven. Unknown relations, columns without a provable
 * owner, and predicates that could reduce the many side to one row leave the result {@link JoinCheck#unverified}.
 */
@Slf4j
final class JoinDuplicateCheck {
    private static final Set<String> MEASURES = Set.of("sum", "avg", "count");

    private enum State { OK, UNKNOWN, REPEATED }
    /** How many rows of one join side match one value of the other side. */
    private enum Matches { ONE, MANY, UNKNOWN }

    private record TableColumn(TableKey table, String column) {}
    private record Repeat(String owner, String many, String join) {}
    /** An output column: where its value comes from and whether its rows already repeat it. */
    private record Output(TableColumn origin, State state, Repeat repeat) {
        static final Output UNRESOLVED = new Output(null, State.UNKNOWN, null);
    }
    /** State of an expression; {@code hasColumn} is false for literals. */
    private record Value(State state, Repeat repeat, boolean hasColumn) {
        static final Value LITERAL = new Value(State.OK, null, false);
        static final Value UNKNOWN = new Value(State.UNKNOWN, null, true);
    }
    private record Edge(Node left, String leftColumn, Node right, String rightColumn) {
        boolean touches(Node node) {
            return left == node || right == node;
        }

        Node other(Node node) {
            return left == node ? right : left;
        }

        String columnOf(Node node) {
            return left == node ? leftColumn : rightColumn;
        }
    }
    /** {@code opaque} marks a predicate whose columns cannot all be attributed to a source. */
    private record Predicate(Set<Reference> references, boolean opaque) {}
    private record Reference(Node node, String column) {}

    /** The rows a table, CTE or subquery contributes to a FROM clause. */
    private abstract static class Rows {
        /** Columns that identify one row of an aggregated or distinct result; null when unknown. */
        Set<String> key;
        boolean aggregated;
        boolean singleRow;
        /** True when no predicate or limit removed rows, so a declared many side still has many rows. */
        boolean complete;
        /** True when joined rows reached this result without being aggregated. */
        boolean joined;
        /** True when each row stands for one row of some source. */
        boolean grainKnown;
        /** True when the set of column names is known, so a missing name is provably absent. */
        boolean closed;

        abstract Output column(String name);

        boolean defines(String name) {
            return false;
        }

        String label(String alias) {
            return alias;
        }
    }

    private static final class Node {
        final String alias;
        final TableKey table;
        final Rows rows;

        Node(String alias, TableKey table, Rows rows) {
            this.alias = alias;
            this.table = table;
            this.rows = rows;
        }

        String label() {
            return table != null ? table.qualifiedName() : alias;
        }
    }

    private final List<TableRelationDraft> relations;
    private final String defaultSchema;
    private boolean checked;
    private boolean uncertain;

    private JoinDuplicateCheck(List<TableRelationDraft> relations, String dataSourceId, String defaultSchema) {
        this.relations = relations.stream().filter(relation -> Objects.equals(dataSourceId, relation.factDataSourceId())
            && Objects.equals(dataSourceId, relation.dimensionDataSourceId())
            && relation.factTableName() != null && relation.dimensionTableName() != null
            && relation.factColumn() != null && relation.dimensionColumn() != null).toList();
        this.defaultSchema = defaultSchema;
    }

    /**
     * Checks parsed SELECT statements against the confirmed relations visible to the caller.
     *
     * @throws ToolExecuteException {@link ToolError#JOIN_REPEATS_VALUES} when an aggregate provably repeats values
     */
    static JoinCheck check(List<Statement> statements, List<TableRelationDraft> relations, String dataSourceId,
                           String defaultSchema) {
        var check = new JoinDuplicateCheck(relations == null ? List.of() : relations, dataSourceId, defaultSchema);
        try {
            for (var statement : statements) {
                if (statement instanceof Select select) check.select(select, Map.of());
            }
        } catch (ToolExecuteException e) {
            throw e;
        } catch (RuntimeException e) {
            // SQL shapes this check does not understand still run; they are only reported as unchecked.
            log.warn("Join duplicate check could not analyze a statement: {}", e.toString());
            return JoinCheck.unverified;
        }
        return check.uncertain ? JoinCheck.unverified : check.checked ? JoinCheck.verified : JoinCheck.not_needed;
    }

    private Rows select(Select select, Map<String, Rows> outer) {
        var scope = new HashMap<>(outer);
        if (select.getWithItemsList() != null) {
            for (var item : select.getWithItemsList()) {
                String name = lower(item.getUnquotedAliasName());
                if (item.isRecursive()) scope.put(name, new OpaqueRows());
                Rows body = item.getParenthesedStatement() instanceof ParenthesedSelect nested
                    ? select(nested, scope) : new OpaqueRows();
                if (item.isRecursive()) body = new OpaqueRows();
                var columns = item.getWithItemList();
                scope.put(name, columns == null || columns.isEmpty() ? body : new RenamedRows(body, columns.stream()
                    .map(column -> column.getExpression() instanceof Column named
                        ? lower(named.getUnquotedColumnName()) : null).toList()));
            }
        }
        return switch (select) {
            case PlainSelect plain -> new Block(plain, scope).analyze();
            case ParenthesedSelect nested -> {
                Rows rows = select(nested.getSelect(), scope);
                yield limited(nested) ? new LimitedRows(rows, singleRowLimit(nested)) : rows;
            }
            case SetOperationList union -> new UnionRows(union.getSelects().stream()
                .map(branch -> select(branch, scope)).toList());
            default -> new OpaqueRows();
        };
    }

    private static boolean limited(Select select) {
        return select.getLimit() != null || select.getOffset() != null || select.getFetch() != null
            || select.getLimitBy() != null;
    }

    private static boolean singleRowLimit(Select select) {
        return select.getLimit() != null && select.getLimitBy() == null
            && select.getLimit().getRowCount() instanceof LongValue count && count.getValue() <= 1;
    }

    private TableKey table(String schema, String name) {
        return new TableKey(schema == null || schema.isBlank() ? defaultSchema : schema, name);
    }

    /** Rows matching one value of {@code from} on the {@code to} side, as declared by the confirmed relations. */
    private Matches matches(TableColumn from, TableColumn to) {
        if (from == null || to == null) return Matches.UNKNOWN;
        Set<Matches> found = new HashSet<>();
        for (var relation : relations) {
            var fact = new TableColumn(table(relation.factSchema(), relation.factTableName()), lower(relation.factColumn()));
            var dimension = new TableColumn(table(relation.dimensionSchema(), relation.dimensionTableName()),
                lower(relation.dimensionColumn()));
            if (fact.equals(from) && dimension.equals(to)) found.add(dimensionSide(relation));
            if (dimension.equals(from) && fact.equals(to)) found.add(factSide(relation));
        }
        if (found.isEmpty()) {
            // Two columns that refer to the same dimension key, or the same key read twice.
            var shared = from.equals(to) ? declaredSides(from).keySet() : declaredSides(from).keySet().stream()
                .filter(declaredSides(to).keySet()::contains).toList();
            for (var key : shared) found.addAll(declaredSides(to).get(key));
        }
        return found.size() == 1 ? found.iterator().next() : Matches.UNKNOWN;
    }

    /** Declared rows per value of {@code column}, grouped by the column on the other side of each relation. */
    private Map<TableColumn, Set<Matches>> declaredSides(TableColumn column) {
        Map<TableColumn, Set<Matches>> sides = new HashMap<>();
        for (var relation : relations) {
            var fact = new TableColumn(table(relation.factSchema(), relation.factTableName()), lower(relation.factColumn()));
            var dimension = new TableColumn(table(relation.dimensionSchema(), relation.dimensionTableName()),
                lower(relation.dimensionColumn()));
            if (fact.equals(column)) sides.computeIfAbsent(dimension, key -> new HashSet<>()).add(factSide(relation));
            if (dimension.equals(column)) sides.computeIfAbsent(fact, key -> new HashSet<>()).add(dimensionSide(relation));
        }
        return sides;
    }

    /** Cardinality reads from the fact column to the dimension column, as in {@link MetricJoinPlanner}. */
    private static Matches dimensionSide(TableRelationDraft relation) {
        return switch (Objects.toString(relation.cardinality(), "")) {
            case "MANY_TO_ONE", "ONE_TO_ONE" -> Matches.ONE;
            case "ONE_TO_MANY", "MANY_TO_MANY" -> Matches.MANY;
            default -> Matches.UNKNOWN;
        };
    }

    private static Matches factSide(TableRelationDraft relation) {
        return switch (Objects.toString(relation.cardinality(), "")) {
            case "ONE_TO_MANY", "ONE_TO_ONE" -> Matches.ONE;
            case "MANY_TO_ONE", "MANY_TO_MANY" -> Matches.MANY;
            default -> Matches.UNKNOWN;
        };
    }

    private static String lower(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static Expression unwrap(Expression expression) {
        while (expression instanceof ParenthesedExpressionList<?> list && list.size() == 1) {
            expression = list.getFirst();
        }
        return expression;
    }

    private static final class TableRows extends Rows {
        private final TableKey table;

        TableRows(TableKey table, boolean complete) {
            this.table = table;
            this.complete = complete;
            grainKnown = true;
        }

        @Override
        Output column(String name) {
            return new Output(new TableColumn(table, name), State.OK, null);
        }
    }

    private static final class OpaqueRows extends Rows {
        OpaqueRows() {
            joined = true;
        }

        @Override
        Output column(String name) {
            return Output.UNRESOLVED;
        }
    }

    private static final class UnionRows extends Rows {
        private final List<Rows> branches;

        UnionRows(List<Rows> branches) {
            this.branches = branches;
            joined = branches.stream().anyMatch(rows -> rows.joined);
            grainKnown = branches.stream().allMatch(rows -> rows.grainKnown);
        }

        @Override
        Output column(String name) {
            boolean ok = branches.stream().allMatch(rows -> rows.closed && rows.column(name).state() == State.OK);
            return new Output(null, ok ? State.OK : State.UNKNOWN, null);
        }
    }

    private static final class LimitedRows extends Rows {
        private final Rows rows;

        LimitedRows(Rows rows, boolean singleRow) {
            this.rows = rows;
            this.singleRow = singleRow || rows.singleRow;
            key = rows.key;
            aggregated = rows.aggregated;
            joined = rows.joined;
            grainKnown = rows.grainKnown;
            closed = rows.closed;
        }

        @Override
        Output column(String name) {
            var output = rows.column(name);
            return output.state() == State.REPEATED ? new Output(output.origin(), State.UNKNOWN, null) : output;
        }

        @Override
        boolean defines(String name) {
            return rows.defines(name);
        }
    }

    /** A CTE or derived table whose column list renames its output by position. */
    private static final class RenamedRows extends Rows {
        private final Rows rows;
        private final Map<String, String> original = new HashMap<>();

        RenamedRows(Rows rows, List<String> names) {
            this.rows = rows;
            var outputs = rows instanceof SelectRows select ? select.names : List.<String>of();
            for (int i = 0; i < names.size() && outputs.size() == names.size(); i++) {
                if (names.get(i) != null && outputs.get(i) != null) original.put(names.get(i), outputs.get(i));
            }
            singleRow = rows.singleRow;
            aggregated = rows.aggregated;
            complete = rows.complete;
            joined = rows.joined;
            grainKnown = rows.grainKnown;
            closed = true;
            if (rows.key != null) {
                var renamed = new HashSet<String>();
                original.forEach((name, source) -> {
                    if (rows.key.contains(source)) renamed.add(name);
                });
                key = renamed.size() == rows.key.size() ? renamed : null;
            }
        }

        @Override
        Output column(String name) {
            String source = original.get(name);
            return source == null ? Output.UNRESOLVED : rows.column(source);
        }

        @Override
        boolean defines(String name) {
            return original.containsKey(name);
        }
    }

    private static final class SelectRows extends Rows {
        private final Map<String, Output> outputs = new HashMap<>();
        /** Output names by position; empty when a wildcard makes positions unknown. */
        private List<String> names = List.of();
        private final List<Node> wildcards = new ArrayList<>();
        private final Map<Node, Output> wildcardStates = new HashMap<>();

        @Override
        Output column(String name) {
            var output = outputs.get(name);
            if (output != null) return output;
            if (wildcards.size() != 1) return Output.UNRESOLVED;
            var node = wildcards.getFirst();
            return combine(wildcardStates.get(node), node.rows.column(name));
        }

        @Override
        boolean defines(String name) {
            return outputs.containsKey(name);
        }
    }

    /** The state of a source's column once the source's own rows may be repeated by the enclosing join. */
    private static Output combine(Output node, Output column) {
        if (node.state() == State.OK) return column;
        return new Output(column.origin(), node.state(), node.repeat());
    }

    /** One SELECT block: its sources, the equality joins between them and its remaining predicates. */
    private final class Block {
        private final PlainSelect select;
        private final Map<String, Rows> scope;
        private final List<Node> nodes = new ArrayList<>();
        private final List<Edge> edges = new ArrayList<>();
        private final List<Predicate> predicates = new ArrayList<>();
        private final List<Expression> filters = new ArrayList<>();
        private final Map<Node, Output> states = new HashMap<>();
        private final Map<Node, Set<Node>> reached = new HashMap<>();

        Block(PlainSelect select, Map<String, Rows> scope) {
            this.select = select;
            this.scope = scope;
        }

        Rows analyze() {
            if (select.getFromItem() != null) source(select.getFromItem());
            joins(select.getJoins());
            predicate(select.getWhere());
            if (select.getWhere() != null) filters.add(select.getWhere());
            groupFilter(select.getHaving());
            groupFilter(select.getQualify());
            if (select.getLateralViews() != null && !select.getLateralViews().isEmpty()) {
                nodes.add(new Node(null, null, new OpaqueRows()));
            }
            nodes.forEach(node -> states.put(node, walk(node)));

            var outputs = new ArrayList<Expression>();
            select.getSelectItems().forEach(item -> outputs.add(item.getExpression()));
            outputs.add(select.getHaving());
            outputs.add(select.getQualify());
            if (select.getOrderByElements() != null) {
                select.getOrderByElements().forEach(order -> outputs.add(order.getExpression()));
            }
            var aggregates = new boolean[1];
            outputs.stream().filter(Objects::nonNull).forEach(expression -> inspect(expression, aggregates));
            // Filters and join conditions hold no aggregates of this block, only subqueries with their own.
            filters.forEach(expression -> inspect(expression, new boolean[1]));
            return rows(aggregates[0]);
        }

        private void source(FromItem item) {
            switch (item) {
                case Table table -> {
                    String name = table.getUnquotedName();
                    String alias = lower(table.getAlias() == null ? name : table.getAlias().getUnquotedName());
                    var cte = table.getUnquotedSchemaName() == null ? scope.get(lower(name)) : null;
                    var key = cte == null ? table(table.getUnquotedSchemaName(), name) : null;
                    Rows rows = cte != null ? cte : new TableRows(key, table.getSampleClause() == null);
                    boolean reshaped = table.getPivot() != null || table.getUnPivot() != null
                        || table.getAlias() != null && table.getAlias().getAliasColumns() != null;
                    nodes.add(new Node(alias, key, reshaped ? new OpaqueRows() : rows));
                }
                case ParenthesedSelect nested -> {
                    Rows rows = select(nested, scope);
                    var alias = nested.getAlias();
                    if (nested.getPivot() != null || nested.getUnPivot() != null) rows = new OpaqueRows();
                    if (alias != null && alias.getAliasColumns() != null) {
                        rows = new RenamedRows(rows, alias.getAliasColumns().stream()
                            .map(column -> lower(MultiPartName.unquote(column.name))).toList());
                    }
                    nodes.add(new Node(alias == null ? null : lower(alias.getUnquotedName()), null, rows));
                }
                case ParenthesedFromItem group when group.getAlias() == null -> {
                    source(group.getFromItem());
                    joins(group.getJoins());
                }
                default -> nodes.add(new Node(item.getAlias() == null ? null
                    : lower(item.getAlias().getUnquotedName()), null, new OpaqueRows()));
            }
        }

        private void joins(List<Join> joins) {
            if (joins == null) return;
            for (var join : joins) {
                int before = nodes.size();
                source(join.getFromItem());
                if (join.getOnExpressions() != null) {
                    join.getOnExpressions().forEach(this::predicate);
                    filters.addAll(join.getOnExpressions());
                }
                var using = join.getUsingColumns();
                if (join.isNatural() || join.isApply() || join.isWindowJoin() || join.isSemi()) {
                    predicates.add(new Predicate(Set.of(), true));
                } else if (using != null && !using.isEmpty()) {
                    if (before != 1 || nodes.size() != 2) {
                        predicates.add(new Predicate(Set.of(), true));
                    } else {
                        using.forEach(column -> edges.add(new Edge(nodes.get(0), lower(column.getUnquotedColumnName()),
                            nodes.get(1), lower(column.getUnquotedColumnName()))));
                    }
                }
            }
        }

        private void predicate(Expression raw) {
            var expression = unwrap(raw);
            if (expression == null) return;
            if (expression instanceof AndExpression and) {
                predicate(and.getLeftExpression());
                predicate(and.getRightExpression());
                return;
            }
            if (expression instanceof EqualsTo equals && unwrap(equals.getLeftExpression()) instanceof Column left
                && unwrap(equals.getRightExpression()) instanceof Column right) {
                var from = owner(left);
                var to = owner(right);
                if (from != null && to != null && from != to) {
                    var edge = new Edge(from, lower(left.getUnquotedColumnName()), to, lower(right.getUnquotedColumnName()));
                    if (!edges.contains(edge)) edges.add(edge);
                    return;
                }
            }
            var references = references(expression);
            if (references.opaque() || !references.references().isEmpty()) predicates.add(references);
        }

        /** A filter on groups can keep only those with a single match, for example HAVING COUNT(*) = 1. */
        private void groupFilter(Expression expression) {
            if (expression == null) return;
            var read = references(expression);
            var aggregates = measuresOf(expression);
            boolean counts = aggregates.size() > 1 || aggregates.stream().anyMatch(item ->
                item.toString().toLowerCase(Locale.ROOT).startsWith("count"));
            predicates.add(new Predicate(read.references(), read.opaque() || counts));
        }

        /** The source that provably owns a column, or null. */
        private Node owner(Column column) {
            String qualifier = lower(column.getTable() == null ? null : column.getTable().getUnquotedName());
            if (qualifier != null) {
                String schema = column.getTable().getUnquotedSchemaName();
                var matching = nodes.stream().filter(node -> qualifier.equals(node.alias) && (schema == null
                    || node.table != null && schema.equalsIgnoreCase(node.table.schema()))).toList();
                return matching.size() == 1 ? matching.getFirst() : null;
            }
            if (nodes.size() == 1) return nodes.getFirst();
            String name = lower(column.getUnquotedColumnName());
            if (nodes.stream().anyMatch(node -> !node.rows.closed)) return null;
            var matching = nodes.stream().filter(node -> node.rows.defines(name)).toList();
            return matching.size() == 1 ? matching.getFirst() : null;
        }

        private Predicate references(Expression expression) {
            var references = new HashSet<Reference>();
            var opaque = new boolean[1];
            for (var column : columns(expression, false)) {
                var node = owner(column);
                if (node == null) opaque[0] = true;
                else references.add(new Reference(node, lower(column.getUnquotedColumnName())));
            }
            // A subquery can restrict this block only through columns it borrows from it.
            for (var column : columns(expression, true)) {
                if (column.getTable() == null || column.getTable().getUnquotedName() == null) opaque[0] = true;
                else if (owner(column) != null) {
                    references.add(new Reference(owner(column), lower(column.getUnquotedColumnName())));
                }
            }
            return new Predicate(references, opaque[0]);
        }

        /** Follows the joins from one source and decides whether each of its rows appears once in the result. */
        private Output walk(Node start) {
            var set = new LinkedHashSet<Node>();
            set.add(start);
            boolean grown = true;
            while (grown) {
                grown = false;
                for (var node : nodes) {
                    if (!set.contains(node) && step(set, node) == Matches.ONE) {
                        set.add(node);
                        grown = true;
                    }
                }
            }
            reached.put(start, set);
            if (set.size() == nodes.size()) return new Output(null, State.OK, null);
            for (var node : nodes) {
                if (!set.contains(node) && step(set, node) == Matches.MANY && proven(set, node)) {
                    var edge = edges.stream().filter(item -> item.touches(node) && set.contains(item.other(node)))
                        .findFirst().orElseThrow();
                    return new Output(null, State.REPEATED, new Repeat(start.label(), origin(node, edge),
                        name(edge.other(node), edge) + " = " + name(node, edge)));
                }
            }
            return new Output(null, State.UNKNOWN, null);
        }

        private Matches step(Set<Node> set, Node node) {
            if (node.rows.singleRow) return Matches.ONE;
            var joined = new HashMap<String, Set<Matches>>();
            for (var edge : edges) {
                if (!edge.touches(node) || !set.contains(edge.other(node))) continue;
                joined.computeIfAbsent(edge.columnOf(node), key -> new HashSet<>()).add(cross(edge, node));
            }
            if (joined.isEmpty()) return Matches.UNKNOWN;
            if (node.rows.key != null && joined.keySet().containsAll(node.rows.key)) return Matches.ONE;
            if (joined.values().stream().anyMatch(found -> found.contains(Matches.ONE))) return Matches.ONE;
            // Several join columns together may be unique even when each alone is not.
            return joined.size() == 1 && joined.values().iterator().next().contains(Matches.MANY)
                ? Matches.MANY : Matches.UNKNOWN;
        }

        /** Rows of {@code to} per value on the other side of the edge. */
        private Matches cross(Edge edge, Node to) {
            var from = edge.other(to);
            var target = to.rows.column(edge.columnOf(to));
            var found = matches(from.rows.column(edge.columnOf(from)).origin(), target.origin());
            return switch (found) {
                case ONE -> !to.rows.aggregated && target.state() == State.OK ? Matches.ONE : Matches.UNKNOWN;
                case MANY -> !to.rows.aggregated && to.rows.complete ? Matches.MANY : Matches.UNKNOWN;
                case UNKNOWN -> Matches.UNKNOWN;
            };
        }

        /** Whether nothing in this block could reduce the many side to one row per key. */
        private boolean proven(Set<Node> set, Node many) {
            var joinColumn = edges.stream().filter(edge -> edge.touches(many) && set.contains(edge.other(many)))
                .map(edge -> edge.columnOf(many)).findFirst().orElseThrow();
            boolean restricted = predicates.stream().anyMatch(predicate -> predicate.opaque()
                || predicate.references().stream().anyMatch(reference -> !set.contains(reference.node())
                    && !(reference.node() == many && reference.column().equals(joinColumn))));
            return !restricted && edges.stream()
                .filter(edge -> !set.contains(edge.left()) || !set.contains(edge.right())).allMatch(this::plain);
        }

        /** An edge along a declared relation that is the only join between its two sources. */
        private boolean plain(Edge edge) {
            return edges.stream().filter(other -> other.touches(edge.left()) && other.touches(edge.right())).count() == 1
                && (cross(edge, edge.right()) != Matches.UNKNOWN || cross(edge, edge.left()) != Matches.UNKNOWN);
        }

        private String origin(Node node, Edge edge) {
            var origin = node.rows.column(edge.columnOf(node)).origin();
            return origin == null ? node.label() : origin.table().qualifiedName();
        }

        private String name(Node node, Edge edge) {
            var origin = node.rows.column(edge.columnOf(node)).origin();
            return origin == null ? node.label() + "." + edge.columnOf(node)
                : origin.table().qualifiedName() + "." + origin.column();
        }

        /** Checks the measures of one output expression and the subqueries inside this block. */
        private void inspect(Expression root, boolean[] aggregates) {
            root.accept(new ExpressionVisitorAdapter<Void>() {
                @Override
                public <S> Void visit(Function function, S context) {
                    aggregates[0] |= aggregate(function.getName());
                    if (measure(function.getName()) && !function.isDistinct() && !function.isUnique()) {
                        var arguments = function.getParameters();
                        measured(function, arguments == null || arguments.isEmpty() ? null : arguments.getFirst(), null);
                    }
                    return super.visit(function, context);
                }

                @Override
                public <S> Void visit(AnalyticExpression function, S context) {
                    // "SUM(x) FILTER (WHERE ...)" without OVER parses as this node and still aggregates.
                    aggregates[0] |= function.getType() == AnalyticType.FILTER_ONLY && aggregate(function.getName());
                    if (measure(function.getName()) && !function.isDistinct() && !function.isUnique()) {
                        measured(function, function.isAllColumns() ? null : function.getExpression(),
                            function.getFilterExpression());
                    }
                    return super.visit(function, context);
                }

                @Override
                public <S> Void visit(ParenthesedSelect nested, S context) {
                    select(nested, scope);
                    return null;
                }

                @Override
                public <S> Void visit(Select nested, S context) {
                    select(nested, scope);
                    return null;
                }
            }, null);
        }

        private boolean measure(String name) {
            return MEASURES.contains(lower(name));
        }

        private boolean aggregate(String name) {
            String function = Objects.toString(lower(name), "");
            return measure(function) || Set.of("min", "max", "group_concat", "string_agg", "array_agg", "listagg",
                "json_agg", "any_value", "uniq", "uniqexact", "median").contains(function)
                || function.startsWith("std") || function.startsWith("var");
        }

        private void measured(Expression call, Expression argument, Expression filter) {
            if (nodes.size() < 2 && nodes.stream().noneMatch(node -> node.rows.joined)) return;
            checked = true;
            var value = argument == null || argument instanceof AllColumns ? Value.LITERAL : evaluate(argument);
            if (!value.hasColumn()) {
                boolean grain = value.state() == State.OK && nodes.stream().anyMatch(node ->
                    states.get(node).state() == State.OK && node.rows.grainKnown);
                value = new Value(grain ? State.OK : State.UNKNOWN, null, true);
            }
            if (value.state() == State.REPEATED && filter != null && restricts(filter, argument)) value = Value.UNKNOWN;
            if (value.state() == State.REPEATED) {
                var repeat = value.repeat();
                throw new ToolExecuteException(ToolError.JOIN_REPEATS_VALUES, call, repeat.owner(), repeat.many(), repeat.join());
            }
            uncertain |= value.state() == State.UNKNOWN;
        }

        private Value evaluate(Expression raw) {
            var expression = unwrap(raw);
            return switch (expression) {
                case null -> Value.LITERAL;
                case Column column -> value(column);
                case SignedExpression signed -> evaluate(signed.getExpression());
                case CastExpression cast -> evaluate(cast.getLeftExpression());
                case Addition sum -> worst(List.of(evaluate(sum.getLeftExpression()), evaluate(sum.getRightExpression())));
                case Subtraction difference -> worst(List.of(evaluate(difference.getLeftExpression()),
                    evaluate(difference.getRightExpression())));
                case Multiplication product -> {
                    var value = product(evaluate(product.getLeftExpression()), evaluate(product.getRightExpression()));
                    // A factor from an aggregated result may be a share that spreads the value over the joined rows.
                    boolean spread = value.state() == State.REPEATED && columns(product, false).size() > 1
                        && columns(product, false).stream().map(this::owner).anyMatch(node -> node == null || node.rows.aggregated);
                    yield spread ? Value.UNKNOWN : value;
                }
                case Division ratio -> {
                    var value = evaluate(ratio.getLeftExpression());
                    // Dividing by a column may spread the value over the joined rows on purpose.
                    yield !evaluate(ratio.getRightExpression()).hasColumn() || value.hasColumn() && value.state() == State.OK
                        ? value : Value.UNKNOWN;
                }
                case CaseExpression choice -> {
                    var conditions = new ArrayList<Expression>();
                    var results = new ArrayList<Expression>();
                    if (choice.getSwitchExpression() != null) conditions.add(choice.getSwitchExpression());
                    choice.getWhenClauses().forEach(when -> {
                        conditions.add(when.getWhenExpression());
                        results.add(when.getThenExpression());
                    });
                    results.add(choice.getElseExpression());
                    yield choose(conditions, results);
                }
                case Function function when "if".equals(lower(function.getName())) && function.getParameters() != null
                    && function.getParameters().size() == 3 -> choose(List.of(function.getParameters().get(0)),
                        List.of(function.getParameters().get(1), function.getParameters().get(2)));
                default -> {
                    if (!subselects(expression).isEmpty()) yield Value.UNKNOWN;
                    yield same(columns(expression, false).stream().map(this::value).toList());
                }
            };
        }

        private Value value(Column column) {
            var node = owner(column);
            if (node == null) return Value.UNKNOWN;
            var state = states.get(node);
            var output = node.rows.column(lower(column.getUnquotedColumnName()));
            // Rows repeated inside a subquery may have been removed again by this block's predicates.
            if (state.state() == State.OK && output.state() == State.REPEATED && !predicates.isEmpty()) return Value.UNKNOWN;
            var combined = combine(state, output);
            return new Value(combined.state(), combined.repeat(), true);
        }

        private Value choose(List<Expression> conditions, List<Expression> results) {
            var value = worst(results.stream().map(this::evaluate).toList());
            if (!value.hasColumn()) {
                boolean certain = conditions.stream().map(this::evaluate).allMatch(item -> item.state() == State.OK);
                return new Value(certain ? State.OK : State.UNKNOWN, null, false);
            }
            boolean restricted = value.state() == State.REPEATED && conditions.stream().anyMatch(condition ->
                results.stream().filter(Objects::nonNull).anyMatch(result -> restricts(condition, result)));
            return restricted ? Value.UNKNOWN : value;
        }

        /** Whether a condition reads a source whose rows are not fixed by the aggregated source. */
        private boolean restricts(Expression condition, Expression measured) {
            var references = references(condition);
            if (references.opaque()) return true;
            for (var column : columns(measured, false)) {
                var node = owner(column);
                if (node == null) return true;
                if (node.rows.column(lower(column.getUnquotedColumnName())).state() != State.OK
                    && !references.references().isEmpty()) return true;
                if (references.references().stream().anyMatch(item -> !reached.get(node).contains(item.node()))) return true;
            }
            return false;
        }

        private Value worst(List<Value> values) {
            var present = values.stream().filter(Value::hasColumn).toList();
            if (present.isEmpty()) return values.stream().filter(value -> value.state() != State.OK).findFirst().orElse(Value.LITERAL);
            return present.stream().filter(value -> value.state() == State.REPEATED).findFirst()
                .or(() -> present.stream().filter(value -> value.state() == State.UNKNOWN).findFirst())
                .orElse(present.getFirst());
        }

        /** A product stands at the grain of its finest factor, so one unrepeated factor is enough. */
        private Value product(Value left, Value right) {
            if (!left.hasColumn()) return right;
            if (!right.hasColumn()) return left;
            if (left.state() == State.OK) return left;
            return right.state() == State.OK ? right : same(List.of(left, right));
        }

        private Value same(List<Value> values) {
            if (values.isEmpty()) return Value.LITERAL;
            var first = values.getFirst();
            return values.stream().allMatch(value -> value.state() == first.state()) ? first : Value.UNKNOWN;
        }

        private Rows rows(boolean aggregates) {
            var rows = new SelectRows();
            var group = select.getGroupBy();
            boolean distinct = select.getDistinct() != null;
            rows.aggregated = group != null || aggregates || distinct;
            boolean limited = limited(select) || select.getTop() != null || select.getFirst() != null || select.getSkip() != null;
            rows.singleRow = group == null && (aggregates || nodes.isEmpty() || singleRowLimit(select));
            rows.joined = !rows.aggregated && (nodes.size() > 1 || nodes.stream().anyMatch(node -> node.rows.joined));
            rows.grainKnown = rows.aggregated || nodes.isEmpty() || nodes.stream().anyMatch(node ->
                states.get(node).state() == State.OK && node.rows.grainKnown);
            rows.complete = !rows.aggregated && !limited && predicates.isEmpty() && select.getQualify() == null
                && nodes.stream().allMatch(node -> node.rows.complete) && edges.stream().allMatch(this::plain)
                && nodes.stream().allMatch(node -> nodes.size() == 1 || edges.stream().anyMatch(edge -> edge.touches(node)));

            var names = new ArrayList<String>();
            for (SelectItem<?> item : select.getSelectItems()) {
                var expression = unwrap(item.getExpression());
                if (expression instanceof AllTableColumns all) {
                    var owner = nodes.stream().filter(node -> Objects.equals(node.alias,
                        lower(all.getTable().getUnquotedName()))).toList();
                    rows.wildcards.addAll(owner.isEmpty() ? nodes : owner);
                    names.add(null);
                    continue;
                }
                if (expression instanceof AllColumns) {
                    rows.wildcards.addAll(nodes);
                    names.add(null);
                    continue;
                }
                String name = lower(item.getAlias() != null ? item.getAlias().getUnquotedName()
                    : expression instanceof Column column ? column.getUnquotedColumnName() : null);
                names.add(name);
                if (name == null) continue;
                var output = output(expression, rows.aggregated, limited);
                if (rows.outputs.put(name, output) != null) rows.outputs.put(name, Output.UNRESOLVED);
            }
            rows.wildcards.forEach(node -> rows.wildcardStates.put(node, settle(states.get(node), rows.aggregated, limited)));
            rows.names = rows.wildcards.isEmpty() ? names : List.of();
            rows.closed = rows.wildcards.isEmpty();
            if (group != null) rows.key = groupKey(names);
            else if (distinct && rows.wildcards.isEmpty() && !names.contains(null)
                && (select.getDistinct().getOnSelectItems() == null || select.getDistinct().getOnSelectItems().isEmpty())) {
                rows.key = Set.copyOf(names);
            }
            return rows;
        }

        private Output output(Expression expression, boolean aggregated, boolean limited) {
            if (expression instanceof Column column) {
                var node = owner(column);
                if (node == null) return Output.UNRESOLVED;
                var value = value(column);
                return settle(new Output(node.rows.column(lower(column.getUnquotedColumnName())).origin(),
                    value.state(), value.repeat()), aggregated, limited);
            }
            if (aggregated && !measuresOf(expression).isEmpty()) return new Output(null, State.OK, null);
            var value = evaluate(expression);
            return settle(new Output(null, value.state(), value.repeat()), aggregated, limited);
        }

        /** Grouping, DISTINCT and limits may drop repeated rows, so repetition is no longer proven after them. */
        private Output settle(Output output, boolean aggregated, boolean limited) {
            return output.state() == State.REPEATED && (aggregated || limited || select.getQualify() != null)
                ? new Output(output.origin(), State.UNKNOWN, null) : output;
        }

        private List<Expression> measuresOf(Expression expression) {
            var found = new ArrayList<Expression>();
            expression.accept(new ExpressionVisitorAdapter<Void>() {
                @Override
                public <S> Void visit(Function function, S context) {
                    if (aggregate(function.getName())) found.add(function);
                    return super.visit(function, context);
                }

                @Override
                public <S> Void visit(AnalyticExpression function, S context) {
                    if (aggregate(function.getName())) found.add(function);
                    return super.visit(function, context);
                }
            }, null);
            return found;
        }

        /** Output names that identify one group, or null when a grouping expression is not selected. */
        private Set<String> groupKey(List<String> names) {
            var group = select.getGroupBy();
            if (group.isMysqlWithRollup() || group.getGroupingSets() != null && !group.getGroupingSets().isEmpty()
                || group.getGroupByExpressionList() == null) return null;
            var key = new HashSet<String>();
            for (Object raw : group.getGroupByExpressionList()) {
                var expression = unwrap((Expression) raw);
                String name = null;
                if (expression instanceof LongValue position) {
                    int index = (int) position.getValue() - 1;
                    name = index >= 0 && index < names.size() ? names.get(index) : null;
                } else {
                    for (int i = 0; i < names.size() && name == null; i++) {
                        var selected = unwrap(select.getSelectItems().get(i).getExpression());
                        boolean sameText = selected.toString().equalsIgnoreCase(expression.toString());
                        boolean alias = expression instanceof Column column && column.getTable() == null
                            && lower(column.getUnquotedColumnName()).equals(names.get(i));
                        boolean sameColumn = expression instanceof Column a && selected instanceof Column b
                            && a.getUnquotedColumnName().equalsIgnoreCase(b.getUnquotedColumnName())
                            && owner(a) != null && owner(a) == owner(b);
                        if (sameText || alias || sameColumn) name = names.get(i);
                    }
                }
                if (name == null) return null;
                key.add(name);
            }
            return key;
        }
    }

    /** Columns read by an expression: its own, or only those inside its subqueries. */
    private static List<Column> columns(Expression expression, boolean nested) {
        if (expression == null) return List.of();
        var own = new ArrayList<Column>();
        var inner = new ArrayList<Column>();
        expression.accept(new ExpressionVisitorAdapter<Void>() {
            @Override
            public <S> Void visit(Column column, S context) {
                own.add(column);
                return null;
            }

            @Override
            public <S> Void visit(AnalyticExpression function, S context) {
                if (function.getFilterExpression() != null) function.getFilterExpression().accept(this, context);
                if (function.getPartitionExpressionList() != null) {
                    function.getPartitionExpressionList().forEach(item -> item.accept(this, context));
                }
                return super.visit(function, context);
            }

            @Override
            public <S> Void visit(ParenthesedSelect select, S context) {
                collect(select, inner);
                return null;
            }

            @Override
            public <S> Void visit(Select select, S context) {
                collect(select, inner);
                return null;
            }
        }, null);
        return nested ? inner : own;
    }

    private static void collect(Select select, List<Column> found) {
        if (select.getWithItemsList() != null) {
            select.getWithItemsList().forEach(item -> {
                if (item.getParenthesedStatement() instanceof ParenthesedSelect body) collect(body, found);
            });
        }
        switch (select) {
            case ParenthesedSelect nested -> collect(nested.getSelect(), found);
            case SetOperationList union -> union.getSelects().forEach(branch -> collect(branch, found));
            case PlainSelect plain -> {
                var expressions = new ArrayList<Expression>();
                plain.getSelectItems().forEach(item -> expressions.add(item.getExpression()));
                expressions.add(plain.getWhere());
                expressions.add(plain.getHaving());
                expressions.add(plain.getQualify());
                if (plain.getFromItem() instanceof Select from) collect(from, found);
                if (plain.getJoins() != null) {
                    for (var join : plain.getJoins()) {
                        if (join.getFromItem() instanceof Select from) collect(from, found);
                        if (join.getOnExpressions() != null) expressions.addAll(join.getOnExpressions());
                    }
                }
                for (var expression : expressions) {
                    found.addAll(columns(expression, false));
                    found.addAll(columns(expression, true));
                }
            }
            default -> { }
        }
    }

    private static List<Select> subselects(Expression expression) {
        var found = new ArrayList<Select>();
        expression.accept(new ExpressionVisitorAdapter<Void>() {
            @Override
            public <S> Void visit(ParenthesedSelect select, S context) {
                found.add(select);
                return null;
            }

            @Override
            public <S> Void visit(Select select, S context) {
                found.add(select);
                return null;
            }
        }, null);
        return found;
    }
}
