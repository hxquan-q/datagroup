package com.dati.datasource.server.assembler;

import com.dati.auth.domain.service.UserService;
import com.dati.base.pojo.PageResponse;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.server.pojo.DatasourceVO;
import com.dati.db.DbType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("DSAssembler Unit Tests")
class DSAssemblerTest {

    @Mock
    private TableInfoDAO tableInfoDAO;

    @Mock
    private UserService userService;

    private DSAssembler assembler;

    @BeforeEach
    void setUp() {
        assembler = new DSAssembler(tableInfoDAO);
        assembler.setUserService(userService);
    }

    @Test
    @DisplayName("Should batch-populate synced table counts for page response and default missing counts to zero")
    void shouldPopulateTableCountsForPageResponse() {
        DataSource ds1 = dataSource("ds-1", "Orders DB");
        DataSource ds2 = dataSource("ds-2", "Empty DB");
        Page<DataSource> page = new PageImpl<>(List.of(ds1, ds2), PageRequest.of(0, 10), 2);

        when(userService.getUserMap(anySet())).thenReturn(Map.of());
        when(tableInfoDAO.countByDataSourceIdIn(Set.of("ds-1", "ds-2")))
                .thenReturn(List.<Object[]>of(new Object[]{"ds-1", 12L}));

        PageResponse<DatasourceVO> response = assembler.toPageResponse(page);

        assertThat(response.getData()).hasSize(2);
        assertThat(response.getData().get(0).getTableCount()).isEqualTo(12L);
        assertThat(response.getData().get(1).getTableCount()).isEqualTo(0L);
    }

    @Test
    @DisplayName("Should populate synced table count for single datasource VO")
    void shouldPopulateTableCountForSingleVO() {
        DataSource ds1 = dataSource("ds-1", "Orders DB");

        when(userService.getUserMap(anySet())).thenReturn(Map.of());
        when(tableInfoDAO.countByDataSourceIdIn(Set.of("ds-1")))
                .thenReturn(List.<Object[]>of(new Object[]{"ds-1", 5L}));

        DatasourceVO vo = assembler.toDatasourceVO(ds1);

        assertThat(vo.getTableCount()).isEqualTo(5L);
    }

    @Test
    @DisplayName("Should skip table count query when page is empty")
    void shouldSkipTableCountQueryForEmptyPage() {
        Page<DataSource> page = new PageImpl<>(List.of(), PageRequest.of(0, 10), 0);

        when(userService.getUserMap(anySet())).thenReturn(Map.of());

        PageResponse<DatasourceVO> response = assembler.toPageResponse(page);

        assertThat(response.getData()).isEmpty();
        verify(tableInfoDAO, never()).countByDataSourceIdIn(anySet());
    }

    private DataSource dataSource(String id, String name) {
        DataSource ds = new DataSource();
        ds.setId(id);
        ds.setName(name);
        ds.setType(DbType.MYSQL);
        ds.setJdbcUrl("jdbc:mysql://localhost:3306/app");
        ds.setUsername("root");
        return ds;
    }
}
