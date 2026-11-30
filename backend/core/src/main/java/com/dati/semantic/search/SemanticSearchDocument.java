package com.dati.semantic.search;

import com.dati.semantic.domain.SemanticEntityType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SemanticSearchDocument {
    private String id;
    private List<String> keywords;
    private String description;
    private SemanticEntityType type;
    private EntityReference entity;
    private LocalDateTime createdTime;
    private LocalDateTime updatedTime;
}
