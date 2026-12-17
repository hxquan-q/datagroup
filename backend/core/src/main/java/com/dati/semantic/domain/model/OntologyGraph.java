package com.dati.semantic.domain.model;

import java.util.List;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public record OntologyGraph(List<Node> concepts, List<Edge> relations, List<MetricTag> metricTags) {
    public static final OntologyGraph EMPTY = new OntologyGraph(List.of(), List.of(), List.of());
    public static final int TOOL_LIMIT = 50;

    public record Node(String subjectId, String id, String code, String name, String definition,
                       List<String> synonyms, String tableId, String primaryKeyColumn, String displayColumn) {}
    public record Edge(String subjectId, String id, String fromConceptId, String toConceptId,
                       String name, ConceptRelation.Cardinality cardinality, String definition, String tableRelationId) {}
    public record MetricTag(String subjectId, String metricId, String conceptId) {}
    public record MetricKey(String subjectId, String metricId) {}

    public OntologyGraph {
        concepts = List.copyOf(concepts);
        relations = List.copyOf(relations);
        metricTags = List.copyOf(metricTags);
    }

    public OntologyGraph select(Predicate<String> includeSubject, int limit) {
        return select(concepts.stream().filter(node -> includeSubject.test(node.subjectId())), metricTags.stream(), limit);
    }

    public OntologyGraph forMetric(String subjectId, String metricId, int limit) {
        var tag = metricTags.stream()
            .filter(item -> subjectId.equals(item.subjectId()) && metricId.equals(item.metricId()))
            .findFirst();
        if (tag.isEmpty()) return select(subjectId::equals, limit);
        var owningTag = tag.get();
        var nodes = concepts.stream().filter(node -> subjectId.equals(node.subjectId()))
            .sorted(Comparator.comparing(node -> !owningTag.conceptId().equals(node.id())));
        var tags = Stream.concat(Stream.of(owningTag), metricTags.stream().filter(item -> !owningTag.equals(item)));
        return select(nodes, tags, limit);
    }

    public OntologyGraph search(List<String> keywords, Predicate<String> includeContext, int limit) {
        if (keywords.isEmpty()) return select(includeContext, limit);
        record Hit(Node node, Match match) {}
        var nodes = concepts.stream().map(node -> new Hit(node, match(node, keywords).level()))
            .filter(hit -> hit.match() != Match.CONTEXT || includeContext.test(hit.node().subjectId()))
            .sorted(Comparator.comparing(Hit::match)).map(Hit::node);
        return select(nodes, metricTags.stream(), limit);
    }

    public OntologyGraph searchForMetrics(List<String> keywords, Set<MetricKey> visibleMetrics,
                                          Predicate<String> includeContext, int limit) {
        List<MetricTag> visibleTags = visibleMetrics == null || visibleMetrics.isEmpty()
            ? List.of()
            : metricTags.stream()
                .filter(tag -> visibleMetrics.contains(new MetricKey(tag.subjectId(), tag.metricId())))
                .toList();
        record ConceptKey(String subjectId, String conceptId) {}
        Set<ConceptKey> taggedConcepts = visibleTags.stream()
            .map(tag -> new ConceptKey(tag.subjectId(), tag.conceptId()))
            .collect(Collectors.toSet());
        if (keywords == null || keywords.isEmpty()) {
            var nodes = concepts.stream()
                .filter(node -> includeContext.test(node.subjectId()))
                .sorted(Comparator.comparing(node -> !taggedConcepts.contains(new ConceptKey(node.subjectId(), node.id()))));
            return select(nodes, visibleTags.stream(), limit);
        }
        record Hit(Node node, Match match) {}
        var nodes = concepts.stream()
            .map(node -> new Hit(node, match(node, keywords).level()))
            .filter(hit -> hit.match() != Match.CONTEXT
                || taggedConcepts.contains(new ConceptKey(hit.node().subjectId(), hit.node().id())))
            .sorted(Comparator.comparing(Hit::match))
            .map(Hit::node);
        return select(nodes, visibleTags.stream(), limit);
    }

    public enum Match { EXACT, PHRASE, PARTIAL, FRAGMENT, DEFINITION, CONTEXT }

    private static final Pattern CLAUSE = Pattern.compile("[，,。；;！？!?]");
    private static final Pattern EXCLUSION = Pattern.compile("不包含|不包括|不计入|不需要|不含|不用|无需|无须|排除");
    private static final Pattern NEGATION = Pattern.compile("[不未无非免]|排除|除外|剔除");
    private static final Pattern LIST_ITEM = Pattern.compile("[、和或及]");
    private static final Pattern HAN_TERM = Pattern.compile("[\\p{IsHan}]{3,}");

    public record ConceptMatch(Match level, String reason) {}

    /** Keywords are normalized by the caller. A context node does not contribute retrieval evidence. */
    public static ConceptMatch match(Node node, List<String> keywords) {
        var best = new ConceptMatch(Match.CONTEXT, null);
        for (String keyword : keywords) {
            var code = matchText(node.code(), keyword);
            if (code.compareTo(best.level()) < 0) best = new ConceptMatch(code, "CONCEPT_CODE");
            var name = matchText(node.name(), keyword);
            if (name.compareTo(best.level()) < 0) best = new ConceptMatch(name, "CONCEPT_NAME");
            for (String synonym : node.synonyms()) {
                var level = matchText(synonym, keyword);
                if (level.compareTo(best.level()) < 0) best = new ConceptMatch(level, "CONCEPT_SYNONYM");
            }
        }
        if (best.level() == Match.CONTEXT && node.definition() != null && matchesDefinition(node.definition(), keywords)) {
            return new ConceptMatch(Match.DEFINITION, "CONCEPT_DEFINITION");
        }
        return best;
    }

    /** Positive evidence requires a complete term. Exclusions require the same whole item with explicit negative scope. */
    private static boolean matchesDefinition(String definition, List<String> keywords) {
        for (String keyword : keywords) {
            var marker = EXCLUSION.matcher(keyword);
            if (marker.find()) {
                if (NEGATION.matcher(keyword).region(0, marker.start()).find()) continue;
                if (matchesExclusion(definition, keyword, marker.end())) return true;
            } else if (definition.contains(keyword) && HAN_TERM.matcher(keyword).matches()) {
                for (String clause : CLAUSE.split(definition)) {
                    if (clause.contains(keyword) && !NEGATION.matcher(clause).find()) return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesExclusion(String definition, String keyword, int start) {
        // Every excluded item has at least two characters. Skip unrelated definitions before splitting lists.
        if (keyword.length() < start + 2 || !definition.contains(keyword.substring(start, start + 2))) return false;
        for (String clause : CLAUSE.split(definition)) {
            String text = clause.strip();
            var exclusion = EXCLUSION.matcher(text);
            if (!exclusion.lookingAt()) continue;
            for (String item : LIST_ITEM.split(text.substring(exclusion.end()))) {
                String term = item.strip();
                if (term.length() < 2 || !keyword.startsWith(term, start) || NEGATION.matcher(term).find()) continue;
                int end = start + term.length();
                if (end == keyword.length() || "的就即也，。！？ ".indexOf(keyword.charAt(end)) >= 0) return true;
            }
        }
        return false;
    }

    public static Match matchText(String value, String keyword) {
        if (value == null || value.isBlank()) return Match.CONTEXT;
        String field = value.toLowerCase(Locale.ROOT).strip();
        if (field.equals(keyword)) return Match.EXACT;
        if (field.length() > 1 && containsPhrase(keyword, field)) return Match.PHRASE;
        if (keyword.length() > 1 && containsPhrase(field, keyword)) return Match.PARTIAL;
        return sharesHanPhrase(field, keyword) ? Match.FRAGMENT : Match.CONTEXT;
    }

    /** A Han fragment needs three consecutive query characters. Short labels may omit one internal character. */
    private static boolean sharesHanPhrase(String field, String keyword) {
        if (field.length() < 3 || keyword.length() < 3) return false;
        int run = 0;
        for (int i = 0; i < field.length(); i++) {
            char c = field.charAt(i);
            run = c >= 0x3400 && Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN ? run + 1 : 0;
            if (run >= 3 && keyword.contains(field.substring(i - 2, i + 1))) return true;
            if (run >= 4 && field.length() <= 6
                && (keyword.contains(field.substring(i - 3, i - 1) + c)
                    || keyword.contains(field.charAt(i - 3) + field.substring(i - 1, i + 1)))) return true;
        }
        return false;
    }

    private static boolean containsPhrase(String text, String phrase) {
        for (int start = text.indexOf(phrase); start >= 0; start = text.indexOf(phrase, start + 1)) {
            int end = start + phrase.length();
            if (start > 0 && identifier(text.charAt(start - 1)) && identifier(text.charAt(start))) continue;
            if (end < text.length() && identifier(text.charAt(end - 1)) && identifier(text.charAt(end))) continue;
            return true;
        }
        return false;
    }

    private static boolean identifier(char c) {
        return c == '_' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9';
    }

    private OntologyGraph select(Stream<Node> candidates, Stream<MetricTag> candidateTags, int limit) {
        var nodes = candidates.limit(limit).toList();
        var included = nodes.stream().collect(Collectors.groupingBy(Node::subjectId,
            Collectors.mapping(Node::id, Collectors.toSet())));
        var edges = relations.stream().filter(edge -> {
            var ids = included.get(edge.subjectId());
            return ids != null && ids.contains(edge.fromConceptId()) && ids.contains(edge.toConceptId());
        }).limit(limit).toList();
        var tags = candidateTags.filter(tag -> {
            var ids = included.get(tag.subjectId());
            return ids != null && ids.contains(tag.conceptId());
        }).limit(limit).toList();
        return new OntologyGraph(nodes, edges, tags);
    }
}
