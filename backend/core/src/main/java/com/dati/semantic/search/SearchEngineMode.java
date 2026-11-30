package com.dati.semantic.search;

import org.springframework.core.env.Environment;

public enum SearchEngineMode {
    EMBEDDED,
    ELASTICSEARCH;

    public boolean isSelected(Environment environment) {
        return name().equalsIgnoreCase(environment.getProperty("xiaoai.search.engine", EMBEDDED.name()));
    }
}
