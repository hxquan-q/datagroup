package com.dati.mcp.domain.service;

import java.util.Set;

public record SnapshotPublishedEvent(String serviceId, String previousVersionId, int version,
                                     Set<String> subjectIds) {
    public SnapshotPublishedEvent {
        subjectIds = Set.copyOf(subjectIds);
    }
}
