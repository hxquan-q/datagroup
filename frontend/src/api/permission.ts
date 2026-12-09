import { del, get, http, post } from "./http";
import type { AclEntry, GrantRequest, IdResponse } from "./types";

export function listAcl(resourceType: string, resourceId: string): Promise<AclEntry[]> {
  return get<AclEntry[]>(`/v1/acls/${resourceType}/${encodeURIComponent(resourceId)}`);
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
  principalType = "USER",
): Promise<IdResponse> {
  return del<IdResponse>(
    `/v1/acls/${resourceType}/${encodeURIComponent(resourceId)}/${principalType}/${encodeURIComponent(principalId)}`,
  );
}

/** Checks the EDIT-gated ACL route without downloading a subject's grant list. */
export function canManageSubject(id: string, signal: AbortSignal): Promise<boolean> {
  return http.head<unknown, boolean>(`/v1/acls/SUBJECT/${encodeURIComponent(id)}`, {
    signal,
    transformResponse: (_body, headers, status) =>
      status === 200 && /^application\/json(?:\s*;|$)/i.test(String(headers.get("content-type"))),
  });
}
