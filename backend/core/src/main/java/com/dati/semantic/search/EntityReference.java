package com.dati.semantic.search;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EntityReference {
    private String subjectId;
    private String datasourceId;
    private String tableId;
    private String tableName;
    private String field;
}
