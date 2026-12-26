import { del, get, post } from "./http";
import type { AclEntry, GrantRequest, IdResponse } from "./types";

export interface UserGroupVO {
  id: string;
  name: string;
  description?: string;
  member_count?: number;
  built_in?: boolean;
}

export interface UserSubjectSourceVO {
  principal_type: "USER" | "GROUP";
  principal_id: string;
  principal_name?: string;
}

export interface UserSubjectVO {
  subject_id: string;
  subject_name: string;
  sources?: UserSubjectSourceVO[];
}

export function listAcl(
  resourceType: string,
  resourceId: string,
  signal?: AbortSignal,
): Promise<AclEntry[]> {
  return get<AclEntry[]>(
    `/v1/acls/${resourceType}/${encodeURIComponent(resourceId)}`,
    undefined,
    signal,
  );
}

export function grantAcl(
  resourceType: string,
  resourceId: string,
  data: GrantRequest,
): Promise<IdResponse> {
  return post<IdResponse, GrantRequest>(
    `/v1/acls/${resourceType}/${encodeURIComponent(resourceId)}`,
    data,
  );
}

export function revokeAcl(
  resourceType: string,
  resourceId: string,
  principalId: string,
  principalType: "USER" | "GROUP" = "USER",
): Promise<IdResponse> {
  return del<IdResponse>(
    `/v1/acls/${resourceType}/${encodeURIComponent(resourceId)}/${principalType}/${encodeURIComponent(principalId)}`,
  );
}

export function listUserGroups(keyword?: string, signal?: AbortSignal): Promise<UserGroupVO[]> {
  return get<UserGroupVO[]>("/v1/user-groups", keyword ? { keyword } : undefined, signal);
}

export function listUserSubjects(userId: string, signal?: AbortSignal): Promise<UserSubjectVO[]> {
  return get<UserSubjectVO[]>(
    `/v1/users/${encodeURIComponent(userId)}/subjects`,
    undefined,
    signal,
  );
}
