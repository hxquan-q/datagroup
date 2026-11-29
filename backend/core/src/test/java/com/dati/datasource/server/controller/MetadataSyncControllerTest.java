package com.dati.datasource.server.controller;

import com.dati.base.pojo.PageReq;
import com.dati.base.pojo.PageResponse;
import com.dati.datasource.domain.service.MetadataSyncService;
import com.dati.datasource.server.pojo.MetadataSyncLogVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(MetadataSyncController.class)
@ActiveProfiles("test")
@AutoConfigureMockMvc(addFilters = false)
@DisplayName("MetadataSyncController integration tests")
class MetadataSyncControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MetadataSyncService metadataSyncService;

    @Test
    @DisplayName("Paged query sync logs - success")
    void getLogs_shouldReturnPagedResults() throws Exception {
        MetadataSyncLogVO vo = new MetadataSyncLogVO("log-1", "ds-1", "CHANGED", 2,
            List.of(Map.of("table_name", "production_order", "change_type", "COLUMN_ADDED", "detail", "new_col VARCHAR")),
            null, 1200L, Instant.parse("2026-01-01T00:00:00Z"));
        PageResponse<MetadataSyncLogVO> page = new PageResponse<>();
        page.setData(List.of(vo));
        page.setTotal(1);
        page.setPage(1);
        page.setSize(10);
        when(metadataSyncService.getLogs(eq("ds-1"), any(PageReq.class))).thenReturn(page);

        mockMvc.perform(get("/v1/data-sources/ds-1/metadata-sync-logs"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.data[0].status").value("CHANGED"))
            .andExpect(jsonPath("$.data[0].change_count").value(2))
            .andExpect(jsonPath("$.data[0].changes[0].table_name").exists());
    }

    @Test
    @DisplayName("Manual sync trigger returns the run log")
    void triggerSync_shouldReturnLog() throws Exception {
        com.dati.datasource.repository.po.MetadataSyncLogPO po = new com.dati.datasource.repository.po.MetadataSyncLogPO();
        po.setStatus("UNCHANGED");
        po.setChangeCount(0);
        po.setDurationMs(800L);
        when(metadataSyncService.syncDataSourceManually("ds-1")).thenReturn(po);

        mockMvc.perform(post("/v1/data-sources/ds-1/metadata-sync"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UNCHANGED"));
    }

    @Test
    @DisplayName("Page size above 100 is rejected")
    void getLogs_rejectsOversizedPage() throws Exception {
        mockMvc.perform(get("/v1/data-sources/ds-1/metadata-sync-logs").param("size", "101"))
            .andExpect(status().isBadRequest());
    }
}
