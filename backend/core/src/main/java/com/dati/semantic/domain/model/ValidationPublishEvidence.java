package com.dati.semantic.domain.model;

import java.util.Map;

/** Validation metadata used to compare executable evidence with a publication candidate. */
public interface ValidationPublishEvidence {
    String getId();
    String getSubjectId();
    String getMetricId();
    String getBaselineMetricId();
    String getName();
    String getAssertionType();
    String getLastStatus();
    Integer getLastMetricRevision();
    Integer getLastBaselineMetricRevision();
    Map<String, Object> getLastEvidence();
}
