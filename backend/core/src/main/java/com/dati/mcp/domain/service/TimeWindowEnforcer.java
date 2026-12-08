package com.dati.mcp.domain.service;

import net.sf.jsqlparser.expression.DateValue;
import net.sf.jsqlparser.expression.DoubleValue;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.JdbcParameter;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.StringValue;
import net.sf.jsqlparser.expression.TimestampValue;
import net.sf.jsqlparser.expression.operators.relational.Between;
import net.sf.jsqlparser.expression.operators.relational.ComparisonOperator;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.ParenthesedFromItem;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Time-window enforcement for large tables: a SELECT touching a rule-marked table must
 * filter its configured time column with a bounded range in the same statement's WHERE clause.
 */
public final class TimeWindowEnforcer {

    private static final BigDecimal MAX_UNIX_TIMESTAMP = BigDecimal.valueOf(32_536_771_199L);
    private static final int WALL = 2;
    private static final int EPOCH = 4;
    private static final int[] BASES = {WALL, EPOCH};

    public record Rule(String tableName, String timeColumn, Integer maxRangeDays) {
    }

    public record Violation(String table, String timeColumn, String detail) {
    }

    private TimeWindowEnforcer() {
    }

    /** Returns violations for each rule-marked table whose query lacks a bounded time filter. */
    public static List<Violation> check(String sql, Map<String, Rule> rulesByTable) {
        if (rulesByTable == null || rulesByTable.isEmpty()) {
            return List.of();
        }
        try {
            return check(CCJSqlParserUtil.parseStatements(sql).getStatements(), List.of(), rulesByTable);
        } catch (Exception e) {
            return List.of();
        }
    }

    static List<Violation> check(List<Statement> statements, List<?> params, Map<String, Rule> rulesByTable) {
        if (statements.isEmpty() || rulesByTable.isEmpty()) {
            return List.of();
        }
        List<Expression> wheres = new ArrayList<>();
        statements.forEach(statement -> collectWheres(statement, wheres));
        List<Violation> violations = new ArrayList<>();
        for (Rule rule : rulesByTable.values()) {
            if (!hasBoundedFilter(wheres, rule, params)) {
                String detail = rule.maxRangeDays() != null
                    ? "a bounded range of at most " + rule.maxRangeDays() + " days"
                    : "a bounded range (both lower and upper bounds)";
                violations.add(new Violation(rule.tableName(), rule.timeColumn(), detail));
            }
        }
        return violations;
    }

    public static List<Violation> checkSelect(Statement statement, List<?> params, Map<String, Rule> rules) {
        if (rules.isEmpty()) return List.of();
        var violations = new ArrayList<Violation>();
        new TablesNamesFinder<Void>() {
            @Override
            public <S> Void visit(PlainSelect select, S context) {
                var sources = new ArrayList<FromItem>();
                addSources(select.getFromItem(), sources);
                if (select.getJoins() != null) {
                    select.getJoins().forEach(join -> addSources(join.getRightItem(), sources));
                }
                for (var source : sources) {
                    if (!(source instanceof Table table)) continue;
                    var name = table.getUnquotedName();
                    if (name == null) continue;
                    var rule = rules.get(name.toLowerCase(java.util.Locale.ROOT));
                    if (rule == null) continue;
                    String qualifier = table.getAlias() == null ? name : table.getAlias().getUnquotedName();
                    var filter = scan(select.getWhere(), expression -> {
                        if (!(expression instanceof Column column) ||
                            !rule.timeColumn().equalsIgnoreCase(column.getUnquotedColumnName())) return false;
                        if (column.getTable() == null) return sources.size() == 1;
                        return qualifier.equalsIgnoreCase(column.getTable().getUnquotedName());
                    }, params);
                    if (!bounded(filter, rule.maxRangeDays(), true)) {
                        String detail = rule.maxRangeDays() == null ? "a bounded range"
                            : "a bounded range of at most " + rule.maxRangeDays() + " days";
                        violations.add(new Violation(rule.tableName(), rule.timeColumn(), detail));
                    }
                }
                return super.visit(select, context);
            }
        }.getTables(statement);
        return violations;
    }

    private static void addSources(FromItem item, List<FromItem> sources) {
        if (item instanceof ParenthesedFromItem group) {
            addSources(group.getFromItem(), sources);
            if (group.getJoins() != null) group.getJoins().forEach(join -> addSources(join.getRightItem(), sources));
        } else if (item != null) {
            sources.add(item);
        }
    }

    private static boolean bounded(long[] filter, Integer maxRangeDays, boolean requireKnownWidth) {
        if (filter[0] != 1 || filter[1] != 1) return false;
        if (maxRangeDays == null) return true;
        Long width = knownWidth(filter);
        if (width == null) return !requireKnownWidth;
        return width <= maxRangeDays * 86_400L;
    }

    /** Narrowest range in seconds among the bases with both bounds known, or null when no basis has both. */
    private static Long knownWidth(long[] filter) {
        Long width = null;
        for (int basis : BASES) {
            if (filter[basis] != Long.MIN_VALUE && filter[basis + 1] != Long.MIN_VALUE) {
                long candidate = filter[basis + 1] - filter[basis];
                width = width == null ? candidate : Math.min(width, candidate);
            }
        }
        return width;
    }

    /** Narrows the known bounds of one basis: the highest lower bound and the lowest upper bound win. */
    private static void tighten(long[] filter, int basis, Long lower, Long upper) {
        if (lower != null) {
            filter[basis] = filter[basis] == Long.MIN_VALUE ? lower : Math.max(filter[basis], lower);
        }
        if (upper != null) {
            filter[basis + 1] = filter[basis + 1] == Long.MIN_VALUE ? upper : Math.min(filter[basis + 1], upper);
        }
    }

    private static Long known(long value) {
        return value == Long.MIN_VALUE ? null : value;
    }

    private static void collectWheres(Statement statement, List<Expression> out) {
        if (statement instanceof net.sf.jsqlparser.statement.update.Update update) {
            if (update.getWhere() != null) {
                out.add(update.getWhere());
            }
            return;
        }
        if (statement instanceof net.sf.jsqlparser.statement.delete.Delete delete) {
            if (delete.getWhere() != null) {
                out.add(delete.getWhere());
            }
            return;
        }
        if (statement instanceof PlainSelect plain) {
            if (plain.getWhere() != null) {
                out.add(plain.getWhere());
            }
            if (plain.getFromItem() instanceof Select sub) {
                collectWheres(sub, out);
            }
            if (plain.getJoins() != null) {
                for (net.sf.jsqlparser.statement.select.Join join : plain.getJoins()) {
                    if (join.getRightItem() instanceof Select sub) {
                        collectWheres(sub, out);
                    }
                }
            }
        } else if (statement instanceof net.sf.jsqlparser.statement.select.ParenthesedSelect parenthesed) {
            collectWheres(parenthesed.getSelect(), out);
        } else if (statement instanceof net.sf.jsqlparser.statement.select.SetOperationList composite) {
            for (Select component : composite.getSelects()) {
                collectWheres(component, out);
            }
        }
        if (statement instanceof Select select && select.getWithItemsList() != null) {
            for (net.sf.jsqlparser.statement.select.WithItem<?> withItem : select.getWithItemsList()) {
                if (withItem.getSelect() != null) {
                    collectWheres(withItem.getSelect(), out);
                }
            }
        }
    }

    private static boolean hasBoundedFilter(List<Expression> wheres, Rule rule, List<?> params) {
        String timeColumn = rule.timeColumn();
        long[] combined = emptyFilter();
        for (Expression where : wheres) {
            long[] found = scan(where, expression -> isTimeColumn(expression, timeColumn), params);
            combined[0] |= found[0];
            combined[1] |= found[1];
            for (int basis : BASES) {
                tighten(combined, basis, known(found[basis]), known(found[basis + 1]));
            }
        }
        return bounded(combined, rule.maxRangeDays(), false);
    }

    /**
     * Scans an expression tree for comparisons on the time column.
     * Returns [hasLower(1/0), hasUpper(1/0), wallLower, wallUpper, epochLower, epochUpper], where the wall
     * basis holds date/datetime values read as UTC, the epoch basis holds UNIX_TIMESTAMP seconds, and
     * Long.MIN_VALUE marks an unknown bound. The two bases are measured separately because a wall-clock
     * literal and an epoch second only line up in a UTC session.
     */
    private static long[] scan(Expression expr, Predicate<Expression> timeColumn, List<?> params) {
        long[] result = emptyFilter();
        scanInto(expr, timeColumn, result, params);
        return result;
    }

    private static long[] emptyFilter() {
        return new long[]{0, 0, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};
    }

    private static void scanInto(Expression expr, Predicate<Expression> timeColumn, long[] result, List<?> params) {
        if (expr == null) {
            return;
        }
        if (expr instanceof ComparisonOperator cmp) {
            Expression epochColumn = unixTimestampArgument(cmp.getLeftExpression());
            if (timeColumn.test(epochColumn != null ? epochColumn : cmp.getLeftExpression())) {
                String op = cmp.getStringExpression();
                boolean lower = ">=".equals(op) || ">".equals(op);
                boolean upper = "<=".equals(op) || "<".equals(op);
                if (lower || upper) {
                    Long bound = epochColumn != null ? epochSeconds(cmp.getRightExpression(), params, upper)
                        : literalEpochSeconds(cmp.getRightExpression(), params);
                    result[lower ? 0 : 1] = 1;
                    tighten(result, epochColumn != null ? EPOCH : WALL, lower ? bound : null, upper ? bound : null);
                }
            }
        } else if (expr instanceof net.sf.jsqlparser.expression.operators.relational.Between between) {
            if (between.isNot()) {
                return;
            }
            Expression epochColumn = unixTimestampArgument(between.getLeftExpression());
            if (timeColumn.test(epochColumn != null ? epochColumn : between.getLeftExpression())) {
                result[0] = 1;
                result[1] = 1;
                Long lo = epochColumn != null ? epochSeconds(between.getBetweenExpressionStart(), params, false)
                    : literalEpochSeconds(between.getBetweenExpressionStart(), params);
                Long hi = epochColumn != null ? epochSeconds(between.getBetweenExpressionEnd(), params, true)
                    : literalEpochSeconds(between.getBetweenExpressionEnd(), params);
                tighten(result, epochColumn != null ? EPOCH : WALL, lo, hi);
            }
        }
        if (expr instanceof net.sf.jsqlparser.expression.operators.relational.ParenthesedExpressionList<?> parens) {
            scanInto(parens.get(0) instanceof Expression e ? e : null, timeColumn, result, params);
            return;
        }
        if (expr instanceof net.sf.jsqlparser.expression.operators.conditional.OrExpression) {
            // bounds under OR do not constrain every row, so they never qualify
            return;
        }
        if (expr instanceof net.sf.jsqlparser.expression.operators.conditional.AndExpression binary) {
            scanInto(binary.getLeftExpression(), timeColumn, result, params);
            scanInto(binary.getRightExpression(), timeColumn, result, params);
        }
    }

    private static boolean isTimeColumn(Expression expr, String timeColumn) {
        if (!(expr instanceof Column column)) {
            return false;
        }
        String name = column.getColumnName();
        return name != null && name.equalsIgnoreCase(timeColumn);
    }

    /** Epoch seconds for a literal date/datetime constant, or null for non-literals. */
    private static Long literalEpochSeconds(Expression expr, List<?> params) {
        String text = null;
        if (expr instanceof StringValue sv) {
            text = sv.getValue();
        } else if (expr instanceof JdbcParameter placeholder) {
            Integer index = placeholder.getIndex();
            if (index != null && index >= 1 && index <= params.size()) {
                Object value = params.get(index - 1);
                Long temporal = temporalEpochSeconds(value);
                if (temporal != null) {
                    return temporal;
                }
                if (value != null && !(value instanceof Number) && !(value instanceof Boolean)) {
                    text = value.toString();
                }
            }
        } else if (expr instanceof DateValue dv) {
            return dv.getValue().toLocalDate().atStartOfDay().toEpochSecond(java.time.ZoneOffset.UTC);
        } else if (expr instanceof TimestampValue tv) {
            return tv.getValue().toLocalDateTime().toEpochSecond(java.time.ZoneOffset.UTC);
        } else if (expr instanceof LongValue) {
            return null;
        }
        if (text == null || text.isBlank()) {
            return null;
        }
        text = text.trim();
        try {
            if (text.length() == 10) {
                return LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE)
                    .atStartOfDay().toEpochSecond(java.time.ZoneOffset.UTC);
            }
            String normalized = text.replace('T', ' ');
            if (normalized.length() >= 19) {
                return LocalDateTime.parse(normalized.substring(0, 19),
                    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                    .toEpochSecond(java.time.ZoneOffset.UTC);
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    /** The argument of a single-argument UNIX_TIMESTAMP call, or null for any other expression. */
    private static Expression unixTimestampArgument(Expression expr) {
        if (expr instanceof Function function && "UNIX_TIMESTAMP".equalsIgnoreCase(function.getName())
            && function.getParameters() != null && function.getParameters().size() == 1) {
            return function.getParameters().get(0);
        }
        return null;
    }

    /**
     * Whole epoch seconds for a numeric constant or numeric bind value inside the range UNIX_TIMESTAMP can
     * return (0 to 32536771199), or null for anything else. Fractions round outward: down for a lower
     * bound, up for an upper bound, so the measured range never undercounts.
     */
    private static Long epochSeconds(Expression expr, List<?> params, boolean upper) {
        String text = null;
        if (expr instanceof LongValue value) {
            text = value.getStringValue();
        } else if (expr instanceof DoubleValue value) {
            text = String.valueOf(value.getValue());
        } else if (expr instanceof JdbcParameter placeholder) {
            Integer index = placeholder.getIndex();
            if (index != null && index >= 1 && index <= params.size() && params.get(index - 1) instanceof Number number) {
                text = number.toString();
            }
        }
        if (text == null) {
            return null;
        }
        try {
            BigDecimal seconds = new BigDecimal(text);
            if (seconds.signum() < 0 || seconds.compareTo(MAX_UNIX_TIMESTAMP) > 0) {
                return null;
            }
            return seconds.setScale(0, upper ? RoundingMode.CEILING : RoundingMode.FLOOR).longValueExact();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Epoch seconds (wall clock read as UTC) for a LocalDateTime bind value, or null for other values. */
    private static Long temporalEpochSeconds(Object value) {
        return value instanceof LocalDateTime dateTime ? dateTime.toEpochSecond(java.time.ZoneOffset.UTC) : null;
    }

    /** Builds the rejection message for violations. */
    public static String rejectionMessage(List<Violation> violations) {
        StringBuilder sb = new StringBuilder("Query rejected by time-window enforcement: ");
        for (int i = 0; i < violations.size(); i++) {
            Violation v = violations.get(i);
            if (i > 0) {
                sb.append("; ");
            }
            sb.append("table ").append(v.table()).append(" requires filtering on ")
                .append(v.timeColumn()).append(" with ").append(v.detail());
        }
        sb.append(". Add a bounded time filter, e.g. WHERE <time_col> >= 'YYYY-MM-DD' AND <time_col> < 'YYYY-MM-DD'.");
        return sb.toString();
    }
}
