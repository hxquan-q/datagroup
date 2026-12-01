package com.dati.semantic.domain.model;

import java.util.List;

/** A built-in ontology template: concepts and relations referenced by table and column names. */
public record OntologyTemplate(String key, String name, String description,
                               List<ConceptItem> concepts, List<RelationItem> relations) {
    public record ConceptItem(String code, String name, String definition, List<String> synonyms,
                              String tableName, String primaryKeyColumn, String displayColumn) {}

    /** Relation endpoints reference concept codes; tables is an unordered pair of table names. */
    public record RelationItem(String fromCode, String toCode, String name, ConceptRelation.Cardinality cardinality,
                               String definition, List<String> tables) {}
}
