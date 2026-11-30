package com.dati.datasource.server.pojo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.dati.base.pojo.BaseResourceVO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class ColumnInfoVO extends BaseResourceVO {

    private String tableId;

    private String columnType;

    private List<String> aliases;

    private Boolean extractValueEnabled;

    private Boolean primaryKey;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean foreignKey;

    private Boolean uniqueKey;

}
