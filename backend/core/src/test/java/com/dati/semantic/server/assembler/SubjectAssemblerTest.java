package com.dati.semantic.server.assembler;

import com.dati.auth.domain.service.UserService;
import com.dati.base.pojo.PageResponse;
import com.dati.datasource.domain.service.DataSourceService;
import com.dati.semantic.domain.model.Subject;
import com.dati.semantic.repository.dao.SubjectTableDAO;
import com.dati.semantic.server.pojo.vo.SubjectVO;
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
@DisplayName("SubjectAssembler Unit Tests")
class SubjectAssemblerTest {

    @Mock
    private DataSourceService dataSourceService;

    @Mock
    private SubjectTableDAO subjectTableDAO;

    @Mock
    private UserService userService;

    private SubjectAssembler assembler;

    @BeforeEach
    void setUp() {
        assembler = new SubjectAssembler(dataSourceService, subjectTableDAO);
        assembler.setUserService(userService);
    }

    @Test
    @DisplayName("Should batch-populate associated table counts for page response and default missing counts to zero")
    void shouldPopulateTableCountsForPageResponse() {
        Subject s1 = subject("sub-1", "Orders", "ds-1");
        Subject s2 = subject("sub-2", "Empty Subject", "ds-1");
        Page<Subject> page = new PageImpl<>(List.of(s1, s2), PageRequest.of(0, 10), 2);

        when(userService.getUserMap(anySet())).thenReturn(Map.of());
        when(dataSourceService.getDataSourceNameMap(Set.of("ds-1"))).thenReturn(Map.of("ds-1", "Main DB"));
        when(subjectTableDAO.countBySubjectIdIn(Set.of("sub-1", "sub-2")))
                .thenReturn(List.<Object[]>of(new Object[]{"sub-1", 4L}));

        PageResponse<SubjectVO> response = assembler.toPageResponse(page);

        assertThat(response.getData()).hasSize(2);
        assertThat(response.getData().get(0).getTableCount()).isEqualTo(4L);
        assertThat(response.getData().get(1).getTableCount()).isEqualTo(0L);
    }

    @Test
    @DisplayName("Should populate associated table count for single subject VO")
    void shouldPopulateTableCountForSingleVO() {
        Subject s1 = subject("sub-1", "Orders", "ds-1");

        when(userService.getUserMap(anySet())).thenReturn(Map.of());
        when(dataSourceService.getDataSourceNameMap(Set.of("ds-1"))).thenReturn(Map.of("ds-1", "Main DB"));
        when(subjectTableDAO.countBySubjectIdIn(Set.of("sub-1")))
                .thenReturn(List.<Object[]>of(new Object[]{"sub-1", 7L}));

        SubjectVO vo = assembler.toVO(s1);

        assertThat(vo.getTableCount()).isEqualTo(7L);
    }

    @Test
    @DisplayName("Should skip table count query when page is empty")
    void shouldSkipTableCountQueryForEmptyPage() {
        Page<Subject> page = new PageImpl<>(List.of(), PageRequest.of(0, 10), 0);

        when(userService.getUserMap(anySet())).thenReturn(Map.of());

        PageResponse<SubjectVO> response = assembler.toPageResponse(page);

        assertThat(response.getData()).isEmpty();
        verify(subjectTableDAO, never()).countBySubjectIdIn(anySet());
    }

    private Subject subject(String id, String name, String datasourceId) {
        Subject s = new Subject();
        s.setId(id);
        s.setName(name);
        s.setDatasourceId(datasourceId);
        return s;
    }
}
