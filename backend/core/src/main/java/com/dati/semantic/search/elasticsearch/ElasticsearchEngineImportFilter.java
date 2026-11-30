package com.dati.semantic.search.elasticsearch;

import com.dati.semantic.search.SearchEngineMode;
import org.springframework.boot.autoconfigure.AutoConfigurationImportFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationMetadata;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import java.util.Arrays;

public class ElasticsearchEngineImportFilter implements AutoConfigurationImportFilter, EnvironmentAware {
    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public boolean[] match(String[] classes, AutoConfigurationMetadata metadata) {
        boolean enabled = SearchEngineMode.ELASTICSEARCH.isSelected(environment);
        boolean[] allowed = new boolean[classes.length];
        if (enabled) {
            Arrays.fill(allowed, true);
            return allowed;
        }
        for (int i = 0; i < classes.length; i++) {
            String name = classes[i];
            allowed[i] = name == null || !(name.startsWith("org.springframework.boot.elasticsearch.autoconfigure.")
                    || name.startsWith("org.springframework.boot.data.elasticsearch.autoconfigure."));
        }
        return allowed;
    }
}
