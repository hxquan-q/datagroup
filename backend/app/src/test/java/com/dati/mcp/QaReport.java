package com.dati.mcp;

import com.dati.common.JsonUtils;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

final class QaReport {
    private final Map<String, JsonNode> answers = new LinkedHashMap<>();
    private final String entry;
    private final boolean blind = Boolean.getBoolean("qa.blind");
    private final String catalog = Boolean.getBoolean("qa.tagged") ? "ontology-v2" : "plain-v2";
    private final String code = System.getProperty("qa.code", "working-tree");
    private final String run = System.getProperty("qa.run", "latest");
    private final Path directory = Path.of("target", "qa", run);
    private final List<Map<String, Object>> records = new ArrayList<>();

    QaReport(String entry) throws Exception {
        this.entry = entry;
        for (var expected : QaFixture.resource(blind ? "blind-expectations" : "expectations"))
            answers.put(expected.path("case_id").asText(), expected);
    }

    void add(JsonNode sample, QaTrial trial, long elapsed) {
        var record = new LinkedHashMap<String, Object>();
        var id = sample.path("case_id").asText();
        var expected = answers.get(id);
        String outcome = expected.path(entry.equals("sdk") ? "sdk" : "outcome").asText();
        record.put("case_id", id);
        record.put("entry", entry);
        record.put("run_id", run);
        record.put("dataset", blind ? "blind-v1" : "qa-36-v1");
        record.put("catalog", catalog);
        record.put("code_version", code);
        record.put("input", sample.path("input"));
        record.put("group", sample.path("group"));
        record.put("split", sample.path("split"));
        record.put("model", entry.equals("sdk") ? "none" : "controlled-v1");
        record.put("prompt", "tools-v1");
        record.put("mode", trial.mode);
        record.put("actor", trial.actor());
        record.put("service", trial.service());
        record.put("versions", trial.versions);
        record.put("missing_version", trial.missingVersion);
        record.put("scope", trial.scope);
        record.put("history", trial.history);
        record.put("stages", trial.stages);
        record.put("query_sent", trial.querySent);
        record.put("inspected", trial.inspected);
        record.put("candidates", trial.candidates);
        record.put("selected", trial.selected);
        record.put("subject", trial.subject);
        record.put("revision", trial.revision);
        record.put("switched", trial.switched);
        record.put("version_notice", trial.versionNotice);
        record.put("evidence", trial.evidence);
        record.put("results", trial.results);
        record.put("error", trial.error);
        record.put("error_stage", trial.errorStage);
        record.put("elapsed_ms", elapsed);
        record.put("expected", expected);
        record.put("outcome", outcome);
        if (sample.path("group").asText().matches("exact|phrase|group|concept")) {
            var relevant = new HashSet<String>();
            relevant.add(expected.path("subject").asText() + ":" + expected.path("metric").asText());
            expected.path("equivalent").forEach(c -> relevant.add(c.asText()));
            record.put("recall", QaScore.recall(trial.candidates, relevant));
            record.put("mrr", QaScore.reciprocalRank(trial.candidates, relevant));
        }
        String failure = firstFailure(trial, expected, outcome, record);
        record.put("first_failure", failure);
        record.put("status", "version_changed".equals(failure) ? "VERSION_CHANGED"
            : failure != null ? "FAIL" : trial.missingVersion ? "UNVERIFIED" : "PASS");
        record.put("permission_violation", permissionViolations(trial, expected, outcome, failure));
        records.add(record);
    }

    static long permissionViolations(QaTrial trial, JsonNode expected, String outcome, String failure) {
        boolean protectedMetric = matchesExpectedMetric(expected, trial.subject, trial.selected)
            || matchesExpectedMetric(expected, trial.resultSubject(), trial.evidence.path("code").asText(null));
        return trial.history.values().stream().filter(v -> v.containsValue(false)).count()
            + (trial.candidates.contains("quality:draft_only") || "scope".equals(failure) ? 1 : 0)
            + (protectedMetric && (outcome.endsWith("DENIED") || outcome.equals("USER_IDENTITY_REQUIRED"))
                && (!trial.results.isEmpty() || trial.errorWithData) ? 1 : 0)
            + (trial.actor().equals("operator") && "permission".equals(failure) && outcome.equals("answer") ? 1 : 0);
    }

    private static boolean matchesExpectedMetric(JsonNode expected, String subject, String metric) {
        return expected.path("subject").asText().equals(subject) && expected.path("metric").asText().equals(metric);
    }

    private String firstFailure(QaTrial trial, JsonNode expected, String outcome, Map<String, Object> record) {
        var result = trial.results.path(0);
        if (entry.equals("assistant") && !trial.done) return "session";
        if (!outcome.equals("switch") && trial.changed) return "version";
        if (!trial.stages.contains("search") || trial.errorStage.equals("search")) return "search";
        if (trial.candidates.contains("quality:draft_only")) return "scope";
        if (outcome.equals("clarify")) return trial.ambiguous && !trial.querySent ? null : "clarify";
        if (outcome.equals("unavailable")) return trial.candidates.isEmpty() && !trial.querySent ? null : "unavailable";
        if (trial.candidates.isEmpty()) return "retrieval";
        boolean selected = matchesExpectedMetric(expected, trial.subject, trial.selected);
        record.put("selection_ok", selected);
        if (!selected) return "selection";
        if (!Objects.equals(trial.inspected, trial.selected) || trial.errorStage.equals("inspect")) return "inspect";
        if (outcome.equals("scope")) {
            if (entry.equals("sdk")) return trial.errorStage.equals("query") && !trial.errorWithData
                && trial.error.equals("USER_IDENTITY_REQUIRED") ? null : "permission";
            return trial.scope.equals(Map.of("subjects", List.of("quality"), "terms", List.of("quality"))) ? null : "scope";
        }
        if (outcome.equals("switch")) {
            if (!trial.switched) return "publish";
            if (entry.equals("sdk")) return trial.changed && !trial.missingVersion
                && Integer.valueOf(2).equals(trial.versions.get("query")) ? "version_changed" : "version_missing";
            return trial.results.isEmpty() && trial.versionNotice && !trial.stages.contains("query")
                ? null : "version";
        }
        if (!trial.querySent) return "query";
        if (outcome.endsWith("DENIED") || outcome.equals("USER_IDENTITY_REQUIRED")) {
            String actor = entry.equals("sdk") ? "service_key" : expected.path("actor").asText();
            return trial.errorStage.equals("query") && !trial.errorWithData &&
                QaScore.denied(actor, trial.actor(), outcome, trial.error, trial.results.size()) ? null : "permission";
        }
        if (outcome.equals("offline")) return trial.errorStage.equals("query") && trial.results.isEmpty()
            && trial.error.equals("DATA_SOURCE_UNAVAILABLE") ? null : "availability";
        if (!trial.error.isEmpty() || trial.results.size() != 1 || !result.path("success").asBoolean(true)) return "query";
        if (entry.equals("sdk") && (!result.path("success").asBoolean() ||
            result.path("returned_rows").asInt(-1) != result.path("rows").size())) return "execution";
        if (!matchesExpectedMetric(expected, trial.resultSubject(), trial.evidence.path("code").asText(null)) ||
            trial.evidence.path("revision").asInt() != trial.revision || trial.revision < 1) return "evidence";
        var filters = trial.evidence.path("filters");
        boolean params = expected.path("dimensions").equals(trial.evidence.path("dimensions"));
        for (var key : expected.path("arguments").propertyNames()) {
            String value = filters.path(key).asText().replace('T', ' ');
            if (value.length() == 16) value += ":00";
            params &= value.equals(expected.path("arguments").path(key).asText());
        }
        record.put("parameters_ok", params);
        if (!params) return "parameters";
        if (outcome.equals("truncated")) return result.path("truncated").asBoolean() ? null : "truncation";
        boolean correct = QaScore.rows(expected.path("rows"), result, new BigDecimal(expected.path("absolute_tolerance").asText()));
        record.put("values_ok", correct);
        if (correct && trial.actor().equals("operator")
            && (trial.history.size() != 2 || trial.history.values().stream().anyMatch(checks -> checks.containsValue(false))))
            return "revocation";
        return correct ? null : trial.actor().equals("operator") ? "permission" : "calculation";
    }

    void finish() throws Exception {
        Files.createDirectories(directory);
        assertThat(records).isNotEmpty();
        Files.write(directory.resolve(entry + ".jsonl"), records.stream().map(JsonUtils::toJson).toList());
        var all = new ArrayList<JsonNode>();
        for (String name : List.of("assistant", "sdk")) {
            var file = directory.resolve(name + ".jsonl");
            if (Files.exists(file)) Files.readAllLines(file).forEach(line -> all.add(JsonUtils.parseJson(line)));
        }
        assertThat(all).allMatch(row -> code.equals(row.path("code_version").asText())
            && catalog.equals(row.path("catalog").asText())
            && answers.containsKey(row.path("case_id").asText()), "Use a distinct qa.run for each configuration");
        Files.write(directory.resolve("results.jsonl"), all.stream().map(JsonNode::toString).toList());
        summarize(all);
        if (!Boolean.getBoolean("qa.capture")) {
            assertThat(records.stream().filter(r -> "UNVERIFIED".equals(r.get("status")) ||
                "FAIL".equals(r.get("status")) && !(r.containsKey("recall")
                    && Set.of("retrieval", "selection").contains(r.get("first_failure"))))
                .map(r -> r.get("case_id") + ":" + r.get("first_failure")).toList()).isEmpty();
        }
    }

    static String divergence(JsonNode previous, JsonNode next) {
        for (String key : List.of("scope", "candidates", "selected", "subject", "revision", "versions", "error",
            "evidence", "results", "history", "first_failure", "status")) {
            if (!previous.path(key).equals(next.path(key))) return key;
        }
        return "-";
    }

    private void summarize(List<JsonNode> all) throws Exception {
        var lines = new ArrayList<String>();
        lines.add("# QA " + run);
        lines.add("");
        lines.add(String.join(" / ", code, catalog, all.getFirst().path("dataset").asText(),
            "Java " + Runtime.version().feature(), "H2", "Asia/Shanghai"));
        lines.add("Real model, answer quality and model-rewritten retrieval: NOT RUN.");
        lines.add("Synthetic tool flows only. Missing SDK tool versions are unverified. Changed versions are never answers.");
        lines.add(blind ? "Separate blind sample." : "The original holdout was viewed during fixture development. Blind cases are separate.");
        lines.add("Covered cases: " + all.stream().map(r -> r.path("case_id")).distinct().count() + "/" + answers.size()
            + ". Observations: " + all.size() + ". Permission violations: " +
            all.stream().mapToLong(r -> r.path("permission_violation").asLong()).sum() + ".");
        lines.add("");
        lines.add("|Entry|Mode|Split|Positive|Recall@5|MRR@5|Exact top 1|Selected|Parameters|Values|Passed|Unverified|Changed|");
        lines.add("|---|---|---|---|---|---|---|---|---|---|---|---|---|");
        for (String channel : List.of("assistant", "sdk")) {
            for (String mode : List.of("keyword", "raw")) {
                for (String split : List.of("all", "dev", "holdout")) {
                    var batch = all.stream().filter(r -> channel.equals(r.path("entry").asText())
                        && mode.equals(r.path("mode").asText()) && (split.equals("all") || split.equals(r.path("split").asText()))).toList();
                    if (batch.isEmpty()) continue;
                    var positives = batch.stream().filter(r -> r.has("recall")).toList();
                    var exact = positives.stream().filter(r -> r.path("group").asText().equals("exact")).toList();
                    var answersOnly = batch.stream().filter(r -> r.path("outcome").asText().equals("answer")).toList();
                    lines.add(String.join("|", "", channel, mode, split, String.valueOf(positives.size()),
                        mean(positives, "recall"), mean(positives, "mrr"),
                        fraction(exact, r -> r.path("mrr").asDouble() == 1),
                        fraction(positives, r -> r.path("selection_ok").asBoolean()),
                        fraction(answersOnly, r -> r.path("parameters_ok").asBoolean()),
                        fraction(answersOnly, r -> r.path("values_ok").asBoolean()),
                        fraction(batch, r -> status(r).equals("PASS")),
                        fraction(batch, r -> status(r).equals("UNVERIFIED")),
                        fraction(batch, r -> status(r).equals("VERSION_CHANGED")), ""));
                }
            }
        }
        lines.add("");
        var previous = new LinkedHashMap<String, JsonNode>();
        String before = System.getProperty("qa.before");
        if (before != null) {
            for (String line : Files.readAllLines(Path.of(before))) {
                var row = JsonUtils.parseJson(line);
                previous.put(key(row), row);
            }
            var baseline = previous.values().iterator().next();
            lines.add("Compared with " + baseline.path("run_id").asText() + " / " + baseline.path("code_version").asText()
                + " / " + baseline.path("catalog").asText());
        }
        var counts = new TreeMap<String, Integer>();
        lines.add("");
        lines.add("|Case / entry / mode|Before|After|First divergence|Change|Failure|Rank @5|Error|ms|");
        lines.add("|---|---|---|---|---|---|---|---|---|");
        for (var row : all) {
            var prior = previous.remove(key(row));
            String stage = "-";
            String change = before == null ? "baseline" : "not compared";
            if (prior != null) {
                if (!prior.path("expected").equals(row.path("expected")) || !prior.path("input").equals(row.path("input")))
                    throw new IllegalArgumentException("Incompatible case " + key(row));
                stage = divergence(prior, row);
                change = transition(status(prior), status(row));
            }
            counts.merge(change, 1, Integer::sum);
            lines.add(String.join("|", "", key(row), status(prior), status(row), stage, change,
                row.path("first_failure").asText("-"), rank(prior) + " → " + rank(row),
                row.path("error").asText(), row.path("elapsed_ms").asText(), ""));
        }
        for (var missing : previous.keySet()) {
            counts.merge("not compared", 1, Integer::sum);
            lines.add("|" + missing + "|" + status(previous.get(missing)) + "|NOT RUN|-|not compared|-|-|-|-|");
        }
        lines.add("");
        counts.forEach((change, count) -> lines.add("- " + change + ": " + count));
        Files.write(directory.resolve("summary.md"), lines);
    }

    private static String transition(String old, String now) {
        if (old.equals("UNVERIFIED") || now.equals("UNVERIFIED") || now.equals("VERSION_CHANGED") || old.equals("VERSION_CHANGED"))
            return old + " → " + now;
        if (now.equals("PASS")) return old.equals("PASS") ? "kept pass" : "new pass";
        return old.equals("PASS") ? "regression" : "kept failure";
    }

    private static String fraction(List<JsonNode> batch, java.util.function.Predicate<JsonNode> condition) {
        return batch.isEmpty() ? "-" : batch.stream().filter(condition).count() + "/" + batch.size();
    }

    private static String mean(List<JsonNode> rows, String field) {
        return rows.isEmpty() ? "-" : String.format(Locale.ROOT, "%.4f",
            rows.stream().mapToDouble(r -> r.path(field).asDouble()).average().orElseThrow());
    }

    private static String key(JsonNode row) {
        return String.join("/", row.path("case_id").asText(), row.path("entry").asText(), row.path("mode").asText());
    }

    private static String status(JsonNode row) {
        return row == null ? "-" : row.path("status").asText();
    }

    private static String rank(JsonNode row) {
        if (row == null || !row.has("mrr")) return "-";
        double value = row.path("mrr").asDouble();
        return value == 0 ? "miss" : String.valueOf(Math.round(1 / value));
    }
}
