package com.dati.permission.domain.service;

import com.dati.mcp.domain.service.ToolResultCache;
import com.dati.permission.repository.dao.UserDataGrantDAO;
import com.dati.permission.repository.po.UserDataGrantPO;
import org.springframework.stereotype.Service;

import java.util.List;

/** Manages data grants for metric permission dimensions, scoped to a user and data source. */
@Service
public class DataGrantService {

    private final PermissionService permissionService;
    private final UserDataGrantDAO userDataGrantDAO;
    private final ToolResultCache toolResultCache;

    public DataGrantService(PermissionService permissionService, UserDataGrantDAO userDataGrantDAO,
                            ToolResultCache toolResultCache) {
        this.permissionService = permissionService;
        this.userDataGrantDAO = userDataGrantDAO;
        this.toolResultCache = toolResultCache;
    }

    public record DataGrant(String id, String userId, String dataSourceId, String grantKey, String grantValue) {
    }

    public List<DataGrant> list(String userId, String grantKey) {
        permissionService.requireAdmin();
        List<UserDataGrantPO> pos = userId != null && grantKey != null
                ? userDataGrantDAO.findByUserIdAndGrantKey(userId, grantKey)
                : userDataGrantDAO.findAll();
        return pos.stream()
                .filter(po -> userId == null || userId.equals(po.getUserId()))
                .filter(po -> grantKey == null || grantKey.equals(po.getGrantKey()))
                .map(po -> new DataGrant(po.getId(), po.getUserId(), po.getDataSourceId(),
                        po.getGrantKey(), po.getGrantValue()))
                .toList();
    }

    public String create(String userId, String dataSourceId, String grantKey, String grantValue) {
        permissionService.requireAdmin();
        var existing = userDataGrantDAO.findByUserIdAndGrantKeyAndDataSourceId(userId, grantKey, dataSourceId)
                .stream().filter(po -> po.getGrantValue().equals(grantValue)).findFirst();
        if (existing.isPresent()) {
            return existing.get().getId();
        }
        UserDataGrantPO po = new UserDataGrantPO();
        po.setUserId(userId);
        po.setDataSourceId(dataSourceId);
        po.setGrantKey(grantKey);
        po.setGrantValue(grantValue);
        String id = userDataGrantDAO.save(po).getId();
        toolResultCache.evictMetricResults();
        return id;
    }

    public void delete(String id) {
        permissionService.requireAdmin();
        userDataGrantDAO.deleteById(id);
        toolResultCache.evictMetricResults();
    }
}
