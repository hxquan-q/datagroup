package com.dati.semantic.domain.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;

public record Concept(String id, String subjectId, String code, String name, String definition,
                      List<String> synonyms, String tableId, String primaryKeyColumn, String displayColumn,
                      @JsonIgnore String createdBy, @JsonIgnore String updatedBy) {
    public Concept {
        if (displayColumn != null && displayColumn.isBlank()) {
            displayColumn = null;
        }
    }
}
