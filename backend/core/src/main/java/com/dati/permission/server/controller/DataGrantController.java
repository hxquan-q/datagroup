package com.dati.permission.server.controller;

import com.dati.base.pojo.IdResponse;
import com.dati.permission.domain.service.DataGrantService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Admin-only management of row-level data grants consumed by metric permission dimensions. */
@RestController
@RequestMapping("/v1/data-grants")
public class DataGrantController {

    private final DataGrantService dataGrantService;

    public DataGrantController(DataGrantService dataGrantService) {
        this.dataGrantService = dataGrantService;
    }

    public record CreateDataGrantRequest(
        @NotBlank @Size(max = 64) String userId,
        @NotBlank @Size(max = 64) String dataSourceId,
        @NotBlank @Size(max = 128) String grantKey,
        @NotBlank @Size(max = 256) String grantValue) {
    }

    public record DataGrantVO(String id, String userId, String dataSourceId, String grantKey, String grantValue) {
    }

    @GetMapping
    public List<DataGrantVO> list(@RequestParam(name = "user_id", required = false) String userId,
                                  @RequestParam(name = "grant_key", required = false) String grantKey) {
        return dataGrantService.list(userId, grantKey).stream()
            .map(grant -> new DataGrantVO(grant.id(), grant.userId(), grant.dataSourceId(),
                grant.grantKey(), grant.grantValue()))
            .toList();
    }

    @PostMapping
    public IdResponse create(@Valid @RequestBody CreateDataGrantRequest request) {
        return new IdResponse(dataGrantService.create(request.userId(), request.dataSourceId(),
            request.grantKey(), request.grantValue()));
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable String id) {
        dataGrantService.delete(id);
    }
}
