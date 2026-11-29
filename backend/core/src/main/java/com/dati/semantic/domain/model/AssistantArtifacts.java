package com.dati.semantic.domain.model;

import java.util.List;

public record AssistantArtifacts(List<Source> sources, List<QueryResult> results) {
    public static final AssistantArtifacts EMPTY = new AssistantArtifacts(List.of(), List.of());

    public record Source(String kind, String id, String label, String subjectId) {}
    public record QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated) {}
}
