package com.dati.datasource.domain.service;

import com.dati.base.pojo.PageReq;
import com.dati.config.ColumnValueConfig;
import com.dati.datasource.repository.dao.ColumnInfoDAO;
import com.dati.datasource.repository.dao.ColumnValueDAO;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.repository.po.ColumnInfoPO;
import com.dati.datasource.repository.po.ColumnValuePO;
import com.dati.datasource.repository.po.TableInfoPO;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.domain.service.RowPolicyService;
import com.dati.semantic.search.SemanticSearchEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest
@ActiveProfiles("test")
@DisplayName("Column value keyword search tests")
class ColumnValueKeywordSearchTest {

    @Autowired
    private ColumnValueDAO columnValueDAO;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    @DisplayName("getValues treats LIKE wildcards in the keyword literally")
    void getValuesTreatsLikeWildcardsLiterally() {
        columnValueDAO.saveAll(List.of(value("100%"), value("1000"), value("a_b"), value("axb"),
            value("wow!"), value("wow")));
        ColumnInfoDAO columnInfoDAO = mock(ColumnInfoDAO.class);
        TableInfoDAO tableInfoDAO = mock(TableInfoDAO.class);
        ColumnInfoPO column = new ColumnInfoPO();
        column.setId("col1");
        column.setTableId("table1");
        column.setName("line");
        TableInfoPO table = new TableInfoPO();
        table.setId("table1");
        table.setDataSourceId("ds1");
        table.setSchema("public");
        table.setName("orders");
        when(columnInfoDAO.findById("col1")).thenReturn(Optional.of(column));
        when(tableInfoDAO.findById("table1")).thenReturn(Optional.of(table));
        ColumnValueService service = new ColumnValueService(columnInfoDAO, tableInfoDAO, columnValueDAO,
            mock(JdbcMetaService.class),
            new ColumnValueIndex(columnInfoDAO, columnValueDAO, mock(SemanticSearchEngine.class)),
            new ColumnValueConfig(), mock(PermissionService.class), mock(RowPolicyService.class), transactions);

        assertThat(values(service, "%")).containsExactly("100%");
        assertThat(values(service, "_")).containsExactly("a_b");
        assertThat(values(service, "!")).containsExactly("wow!");
    }

    private static List<String> values(ColumnValueService service, String keyword) {
        return service.getValues("ds1", "table1", "col1", new PageReq(), keyword)
            .getContent().stream().map(ColumnValueService.ValueItem::getValue).toList();
    }

    private static ColumnValuePO value(String text) {
        ColumnValuePO po = new ColumnValuePO();
        po.setDataSourceId("ds1");
        po.setTableId("table1");
        po.setColumnId("col1");
        po.setValue(text);
        return po;
    }
}
