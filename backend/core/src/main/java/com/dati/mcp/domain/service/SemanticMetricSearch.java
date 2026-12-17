package com.dati.mcp.domain.service;

import com.dati.mcp.domain.model.McpServiceSnapshot.MetricDraft;
import com.dati.semantic.domain.model.OntologyGraph;
import com.dati.semantic.domain.model.OntologyGraph.ConceptMatch;
import com.dati.semantic.domain.model.OntologyGraph.Match;
import com.dati.mcp.domain.model.ToolError;
import com.dati.mcp.domain.model.param.QueryMetricArgs;
import com.dati.mcp.server.pojo.SemanticCatalog;
import com.dati.semantic.domain.model.MetricParameter;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.dati.mcp.domain.service.StructuredMetricSqlBuilder.END_TIME;
import static com.dati.mcp.domain.service.StructuredMetricSqlBuilder.START_TIME;

public final class SemanticMetricSearch {

    private SemanticMetricSearch() {
    }

    private static final int WINDOW = 50;
    private static final Comparator<MetricDraft> IDENTITY = Comparator.comparing(MetricDraft::code)
        .thenComparing(MetricDraft::subjectId).thenComparing(MetricDraft::metricId);

    public record MetricPage(List<SemanticCatalog.SemanticMetric> metrics, int total, boolean hasMore) {
    }

    public static List<SemanticCatalog.SemanticMetric> search(List<MetricDraft> metrics, List<String> keywords, int limit) {
        return search(metrics, OntologyGraph.EMPTY, keywords, limit, true);
    }

    public static List<SemanticCatalog.SemanticMetric> search(List<MetricDraft> metrics, OntologyGraph graph,
                                                              List<String> rawKeywords, int limit, boolean queryAvailable) {
        return searchPage(metrics, graph, rawKeywords, 0, limit, queryAvailable).metrics();
    }

    public static MetricPage searchPage(List<MetricDraft> metrics, OntologyGraph graph,
                                        List<String> rawKeywords, int offset, int limit, boolean queryAvailable) {
        List<String> keywords = rawKeywords == null ? List.of() : rawKeywords.stream()
            .map(keyword -> keyword == null ? "" : keyword.toLowerCase(Locale.ROOT).strip())
            .filter(keyword -> !keyword.isEmpty()).distinct().toList();
        if (keywords.isEmpty()) {
            List<MetricDraft> ordered = metrics.stream().sorted(Comparator.comparing(MetricDraft::code)).toList();
            int total = ordered.size();
            int from = Math.min(Math.max(offset, 0), total);
            int to = from + Math.min(Math.max(limit, 0), total - from);
            List<SemanticCatalog.SemanticMetric> page = ordered.subList(from, to).stream()
                .map(metric -> toSemanticMetric(metric, queryAvailable, null)).toList();
            return new MetricPage(page, total, to < total);
        }
        List<RankedMetric> ordered = rank(metrics, graph, keywords);
        int total = ordered.size();
        int from = Math.min(Math.max(offset, 0), total);
        int to = from + Math.min(Math.max(limit, 0), total - from);
        List<SemanticCatalog.SemanticMetric> page = ordered.subList(from, to).stream()
            .map(hit -> toSemanticMetric(hit.metric(), queryAvailable, hit.reasons())).toList();
        return new MetricPage(page, total, to < total);
    }

    private record Key(String subjectId, String id) {}
    private enum Field { CODE, NAME, ALIAS, DESCRIPTION }
    private record TextHit(Match level, Field field, int length, int coverage, int priority) {
        static final Comparator<TextHit> ORDER = Comparator.comparingInt(TextHit::priority)
            .thenComparing(hit -> hit.field() == Field.DESCRIPTION)
            .thenComparing(TextHit::level)
            .thenComparingInt(hit -> hit.level() == Match.PHRASE ? -hit.length() : 0)
            .thenComparingInt(hit -> hit.priority() < 2 ? 0 : hit.field().ordinal())
            .thenComparingInt(hit -> hit.priority() < 2 ? 0 : -hit.coverage());

        static TextHit better(TextHit current, Field field, String value, String keyword, boolean codeExists) {
            var level = OntologyGraph.matchText(value, keyword);
            if (level == Match.CONTEXT && field == Field.CODE && keyword.length() > 1 && keyword.endsWith("_")
                    && value.toLowerCase(Locale.ROOT).strip().startsWith(keyword)) level = Match.PARTIAL;
            if (level == Match.CONTEXT) return current;
            int priority = 2;
            if (level == Match.EXACT && field != Field.DESCRIPTION) {
                // Independent exact references share a group. Only a competing code shadows a name or alias.
                priority = field != Field.CODE && codeExists ? 1 : 0;
            }
            var hit = new TextHit(level, field, value.length(), 1, priority);
            return current == null || ORDER.compare(hit, current) < 0 ? hit : current;
        }
    }

    private record Candidate(MetricDraft metric, TextHit text, ConceptMatch concept) {
        int priority() {
            if (text != null) return text.priority();
            return concept.level() == Match.DEFINITION ? 3 : 2;
        }
    }

    /** {@code strength} is the strongest match level among the branches that ranked the metric. */
    record RankedMetric(MetricDraft metric, int priority, int textRank, int conceptRank, Match strength,
                        List<String> reasons) {
        private static double contribution(int rank) {
            return rank == 0 ? 0 : 1.0 / (60 + rank);
        }

        double score() {
            return contribution(textRank) + contribution(conceptRank);
        }

        int bestRank() {
            if (textRank == 0) return conceptRank == 0 ? Integer.MAX_VALUE : conceptRank;
            return conceptRank == 0 ? textRank : Math.min(textRank, conceptRank);
        }
    }

    static List<RankedMetric> rank(List<MetricDraft> metrics, OntologyGraph graph, List<String> keywords) {
        var concepts = conceptMatches(graph, keywords);
        var codes = metrics.stream().map(metric -> metric.code().strip().toLowerCase(Locale.ROOT))
            .filter(keywords::contains).collect(Collectors.toSet());
        var candidates = new HashMap<Key, Candidate>();
        for (var metric : metrics) {
            var key = new Key(metric.subjectId(), metric.metricId());
            var text = textMatch(metric, keywords, codes);
            var concept = concepts.get(key);
            // Definition evidence only fills gaps. It never boosts a text match or displaces a stronger candidate.
            if (text != null && concept != null && concept.level() == Match.DEFINITION) concept = null;
            if (text != null || concept != null) candidates.putIfAbsent(key, new Candidate(metric, text, concept));
        }
        var textOrder = candidates.values().stream().filter(c -> c.text() != null)
            .sorted(Comparator.comparing(Candidate::text, TextHit.ORDER).thenComparing(Candidate::metric, IDENTITY))
            .limit(WINDOW).toList();
        var conceptOrder = candidates.values().stream().filter(c -> c.concept() != null)
            .sorted(Comparator.comparing((Candidate c) -> c.concept().level()).thenComparing(Candidate::metric, IDENTITY))
            .limit(WINDOW).toList();
        var textRanks = ranks(textOrder);
        var conceptRanks = ranks(conceptOrder);
        var ranked = new ArrayList<RankedMetric>();
        for (var hit : candidates.values()) {
            int textRank = textRanks.getOrDefault(hit, 0);
            int conceptRank = conceptRanks.getOrDefault(hit, 0);
            if (hit.priority() >= 2 && textRank == 0 && conceptRank == 0) continue;
            var reasons = new ArrayList<String>(2);
            var strength = Match.CONTEXT;
            if (textRank > 0 || hit.priority() < 2) {
                reasons.add(hit.text().field() + "_" + hit.text().level());
                strength = hit.text().level();
            }
            if (conceptRank > 0) {
                reasons.add(hit.concept().reason());
                if (hit.concept().level().compareTo(strength) < 0) strength = hit.concept().level();
            }
            ranked.add(new RankedMetric(hit.metric(), hit.priority(), textRank, conceptRank, strength,
                List.copyOf(reasons)));
        }
        ranked.sort(Comparator.comparingInt(RankedMetric::priority)
            .thenComparing(Comparator.comparingDouble(RankedMetric::score).reversed())
            .thenComparingInt(RankedMetric::bestRank).thenComparing(RankedMetric::strength)
            .thenComparing(RankedMetric::metric, IDENTITY));
        return ranked;
    }

    private static Map<Candidate, Integer> ranks(List<Candidate> branch) {
        var ranks = new IdentityHashMap<Candidate, Integer>();
        for (int i = 0; i < branch.size(); i++) ranks.put(branch.get(i), i + 1);
        return ranks;
    }

    private static Map<Key, ConceptMatch> conceptMatches(OntologyGraph graph, List<String> keywords) {
        if (graph.metricTags().isEmpty()) return Map.of();
        var nodes = new HashMap<Key, ConceptMatch>();
        for (var node : graph.concepts()) {
            var match = OntologyGraph.match(node, keywords);
            if (match.level() != Match.CONTEXT) nodes.put(new Key(node.subjectId(), node.id()), match);
        }
        var tagged = new HashMap<Key, ConceptMatch>();
        for (var tag : graph.metricTags()) {
            var match = nodes.get(new Key(tag.subjectId(), tag.conceptId()));
            if (match != null) tagged.merge(new Key(tag.subjectId(), tag.metricId()), match,
                (a, b) -> a.level().compareTo(b.level()) <= 0 ? a : b);
        }
        return tagged;
    }

    private static TextHit textMatch(MetricDraft metric, List<String> keywords, Set<String> codes) {
        TextHit best = null;
        int coverage = 0;
        for (String keyword : keywords) {
            boolean codeExists = codes.contains(keyword);
            var hit = TextHit.better(null, Field.CODE, metric.code(), keyword, codeExists);
            hit = TextHit.better(hit, Field.NAME, metric.name(), keyword, codeExists);
            for (String alias : metric.aliases()) {
                hit = TextHit.better(hit, Field.ALIAS, alias, keyword, codeExists);
            }
            if (hit == null) {
                hit = TextHit.better(null, Field.DESCRIPTION, metric.description(), keyword, codeExists);
            }
            if (hit == null) continue;
            coverage++;
            if (best == null || TextHit.ORDER.compare(hit, best) < 0) best = hit;
        }
        return best == null ? null : new TextHit(best.level(), best.field(), best.length(), coverage, best.priority());
    }

    private static SemanticCatalog.SemanticMetric toSemanticMetric(MetricDraft metric, boolean queryAvailable,
                                                                    List<String> reasons) {
        return new SemanticCatalog.SemanticMetric(
            metric.metricId(), metric.subjectId(), metric.code(), metric.name(), metric.description(),
            metric.aliases(), metric.owner(), metric.grain(), metric.timeField(), metric.timeZone(),
            metric.allowedDimensions(), metric.parameters(), metric.revision(), queryAvailable ? callExample(metric) : null,
            reasons);
    }

    private static SemanticCatalog.MetricCallExample callExample(MetricDraft metric) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (MetricParameter parameter : metric.parameters()) {
            if (parameter != null && parameter.isRequired()) {
                if (!supportsCopyableExample(parameter)) {
                    return null;
                }
                arguments.put(parameter.getName(), exampleValue(parameter));
            }
        }
        return completeExampleWindow(metric, arguments)
            ? new SemanticCatalog.MetricCallExample(metric.metricId(), arguments, List.of()) : null;
    }

    /** Keeps a copyable date window, accounting for defaults without making them explicit arguments. */
    static boolean completeExampleWindow(MetricDraft metric, Map<String, Object> arguments) {
        if (!StructuredMetricSqlBuilder.isStructured(metric)) return true;
        var effective = new LinkedHashMap<>(arguments);
        for (MetricParameter parameter : metric.parameters()) {
            String name = parameter.getName();
            if ((START_TIME.equals(name) || END_TIME.equals(name)) && !name.equals(metric.permissionDimension())
                && !parameter.isRequired() && parameter.getDefaultValue() != null
                && StructuredMetricSqlBuilder.hasImplicitTimeBound(metric, name)) {
                effective.putIfAbsent(name, parameter.getDefaultValue());
            }
        }
        if (!StructuredMetricSqlBuilder.hasTimeWindow(metric, effective)
            || effective.get(START_TIME) == null || effective.get(END_TIME) == null
            || validExampleWindow(metric, effective)) {
            return true;
        }
        boolean hasStart = hasSuggestedValue(metric, START_TIME);
        boolean hasEnd = hasSuggestedValue(metric, END_TIME);
        String generatedBound = hasStart ? END_TIME : START_TIME;
        if (hasStart == hasEnd || !arguments.containsKey(generatedBound)
            || !(effective.get(hasStart ? START_TIME : END_TIME) instanceof String anchor)) {
            return false;
        }
        try {
            String adjacentDate = LocalDate.parse(anchor.strip()).plusDays(hasStart ? 1 : -1).toString();
            effective.put(generatedBound, adjacentDate);
            if (!validExampleWindow(metric, effective)) return false;
            arguments.put(generatedBound, adjacentDate);
            return true;
        } catch (DateTimeException invalidCalendarDate) {
            return false;
        }
    }

    private static boolean hasSuggestedValue(MetricDraft metric, String bound) {
        return metric.parameters().stream().anyMatch(parameter -> parameter != null && bound.equals(parameter.getName())
            && parameter.getDefaultValue() != null && !parameter.getDefaultValue().isBlank());
    }

    private static boolean validExampleWindow(MetricDraft metric, Map<String, Object> arguments) {
        try {
            var query = new QueryMetricArgs(metric.metricId(), arguments, List.of());
            StructuredMetricSqlBuilder.applyTimeWindow(metric, query, new LinkedHashMap<>(arguments), false);
            return true;
        } catch (ToolExecuteException invalidWindow) {
            if (invalidWindow.getToolError() != ToolError.PARAM_INVALID) throw invalidWindow;
            return false;
        }
    }

    private static boolean supportsCopyableExample(MetricParameter parameter) {
        String type = parameter.getType() == null ? "String" : parameter.getType().toLowerCase(Locale.ROOT);
        return type.equals("string") || type.equals("number") || type.equals("integer")
            || type.equals("boolean") || type.equals("datetime");
    }

    /**
     * Example value shared by search_semantics and inspect_metric: the parameter default, else a typed sample.
     * Date-like parameters (by type, or a start/end/begin/date/time word in the name) get the bounds of a
     * half-open window, so "end" samples are exclusive.
     */
    static Object exampleValue(MetricParameter parameter) {
        if (parameter.getDefaultValue() != null && !parameter.getDefaultValue().isBlank()) {
            return parameter.getDefaultValue();
        }
        String type = parameter.getType() == null ? "" : parameter.getType().toLowerCase(Locale.ROOT);
        List<String> words = parameter.getName() == null ? List.of() : List.of(parameter.getName()
            .replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT).split("[^a-z0-9]+"));
        if (type.contains("bool")) return true;
        if (type.contains("int") || type.contains("number") || type.contains("decimal") || type.contains("double")) return 1;
        if (type.contains("date") || type.contains("time")
            || words.stream().anyMatch(List.of("start", "begin", "end", "date", "time")::contains)) {
            return words.contains("end") ? "2026-02-01" : "2026-01-01";
        }
        return "value";
    }
}
