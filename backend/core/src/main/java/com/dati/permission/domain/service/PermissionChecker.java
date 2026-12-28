package com.dati.permission.domain.service;

import com.dati.permission.domain.model.Permission;
import com.dati.permission.domain.model.ResourceType;

/**
 * Checks a single resource grant for a user. {@link PermissionService} delegates subject VIEW
 * checks here, including those for tables and active MCP service snapshots.
 * Subject and MCP service lists query local grants through SubjectDAO independently.
 * An alternative grant provider must also keep those list queries consistent.
 */
public interface PermissionChecker {

    boolean can(String userId, ResourceType resourceType, String resourceId, Permission permission);
}
