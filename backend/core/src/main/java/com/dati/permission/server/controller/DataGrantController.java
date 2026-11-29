package com.dati.permission.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.pojo.IdResponse;
import com.dati.mcp.domain.service.ToolResultCache;
import com.dati.permission.domain.service.PermissionService;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.permission.repository.po.UserDataGrantPO;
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

    private final UserDataGrantDAO userDataGrantDAO;
    private final PermissionService permissionService;
    private final ToolResultCache toolResultCache;

    public DataGrantController(UserDataGrantDAO userDataGrantDAO, PermissionService permissionService,
                               ToolResultCache toolResultCache) {
        this.userDataGrantDAO = userDataGrantDAO;
        this.permissionService = permissionService;
        this.toolResultCache = toolResultCache;
    }

    public record CreateDataGrantRequest(
        @NotBlank @Size(max = 64) String userId,
        @NotBlank @Size(max = 128) String grantKey,
        @NotBlank @Size(max = 256) String grantValue) {
    }

    public record DataGrantVO(String id, String userId, String grantKey, String grantValue) {
    }

    @GetMapping
    public List<DataGrantVO> list(@RequestParam(name = "user_id", required = false) String userId,
                                  @RequestParam(name = "grant_key", required = false) String grantKey) {
        requireAdmin();
        List<UserDataGrantPO> pos = userId != null && grantKey != null
            ? userDataGrantDAO.findByUserIdAndGrantKey(userId, grantKey)
            : userDataGrantDAO.findAll();
        return pos.stream()
            .filter(po -> userId == null || userId.equals(po.getUserId()))
            .filter(po -> grantKey == null || grantKey.equals(po.getGrantKey()))
            .map(po -> new DataGrantVO(po.getId(), po.getUserId(), po.getGrantKey(), po.getGrantValue()))
            .toList();
    }

    @PostMapping
    public IdResponse create(@Valid @RequestBody CreateDataGrantRequest request) {
        requireAdmin();
        boolean exists = userDataGrantDAO.findByUserIdAndGrantKey(request.userId(), request.grantKey()).stream()
            .anyMatch(po -> po.getGrantValue().equals(request.grantValue()));
        if (exists) {
            UserDataGrantPO existing = userDataGrantDAO.findByUserIdAndGrantKey(request.userId(), request.grantKey())
                .stream().filter(po -> po.getGrantValue().equals(request.grantValue())).findFirst().orElseThrow();
            return new IdResponse(existing.getId());
        }
        UserDataGrantPO po = new UserDataGrantPO();
        po.setUserId(request.userId());
        po.setGrantKey(request.grantKey());
        po.setGrantValue(request.grantValue());
        IdResponse response = new IdResponse(userDataGrantDAO.save(po).getId());
        toolResultCache.evictMetricResults();
        return response;
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable String id) {
        requireAdmin();
        userDataGrantDAO.deleteById(id);
        toolResultCache.evictMetricResults();
    }

    private void requireAdmin() {
        User current = RequestContext.getUser();
        if (current == null || !permissionService.isAdmin(current.getName())) {
            throw new DatiException(ErrorCode.PERMISSION_DENIED);
        }
    }
}
