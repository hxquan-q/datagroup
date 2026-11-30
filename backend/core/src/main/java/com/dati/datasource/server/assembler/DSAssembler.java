package com.dati.datasource.server.assembler;

import com.dati.base.BaseAssembler;
import com.dati.base.pojo.PageResponse;
import com.dati.datasource.domain.model.DataSource;
import com.dati.datasource.repository.dao.TableInfoDAO;
import com.dati.datasource.server.pojo.DatasourceVO;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class DSAssembler extends BaseAssembler {

    private final TableInfoDAO tableInfoDAO;

    public DSAssembler(TableInfoDAO tableInfoDAO) {
        this.tableInfoDAO = tableInfoDAO;
    }

    public DatasourceVO toDatasourceVO(DataSource dataSource) {
        DatasourceVO vo = mapFields(dataSource);
        fillTableCount(List.of(vo));
        super.fillUserInfo(List.of(vo));
        return vo;
    }

    public PageResponse<DatasourceVO> toPageResponse(Page<DataSource> page) {
        List<DatasourceVO> vos = page.getContent().stream()
                .map(this::mapFields)
                .collect(Collectors.toList());
        fillTableCount(vos);
        super.fillUserInfo(vos);
        return PageResponse.of(new PageImpl<>(vos, page.getPageable(), page.getTotalElements()));
    }

    private DatasourceVO mapFields(DataSource dataSource) {
        DatasourceVO vo = new DatasourceVO();
        super.copyBaseInfo(dataSource, vo);
        vo.setJdbcUrl(dataSource.getJdbcUrl());
        vo.setUsername(dataSource.getUsername());
        vo.setType(dataSource.getType());
        vo.setDefaultSchema(dataSource.getDefaultSchema());
        return vo;
    }

    private void fillTableCount(List<DatasourceVO> vos) {
        Set<String> ids = vos.stream()
                .map(DatasourceVO::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Map<String, Long> countMap = new HashMap<>();
        for (Object[] row : tableInfoDAO.countByDataSourceIdIn(ids)) {
            if (row[0] != null && row[1] instanceof Number count) {
                countMap.put(row[0].toString(), count.longValue());
            }
        }
        vos.forEach(vo -> vo.setTableCount(countMap.getOrDefault(vo.getId(), 0L)));
    }

}
