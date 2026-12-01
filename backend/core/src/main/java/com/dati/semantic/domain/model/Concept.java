package com.dati.semantic.domain.model;

import java.util.List;

public record Concept(String id, String subjectId, String code, String name, String definition,
                      List<String> synonyms, String tableId, String primaryKeyColumn, String displayColumn) {
}
