package com.dati.datasource.repository.po;

import com.dati.base.pojo.BasePO;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.ArrayList;
import java.util.List;

/**
 * Persisted column value entry. The relational database is the source of truth;
 * Elasticsearch only holds a derived search index rebuilt from these rows.
 */
@Getter
@Setter
@Entity
@Table(name = "column_value", indexes = {
    @Index(name = "idx_column_value_column", columnList = "column_id")
})
public class ColumnValuePO extends BasePO {

    @Column(name = "data_source_id", nullable = false, length = 36)
    private String dataSourceId;

    @Column(name = "table_id", nullable = false, length = 36)
    private String tableId;

    @Column(name = "column_id", nullable = false, length = 36)
    private String columnId;

    @Column(name = "value_text", nullable = false, length = 1024)
    private String value;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "synonyms")
    private List<String> synonyms = new ArrayList<>();
}
