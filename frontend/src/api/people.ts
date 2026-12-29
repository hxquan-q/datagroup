import { normalizeError } from "./error";
import { del, get, getBlob, post, put } from "./http";
import type { AclEntry, GrantRequest, IdResponse, PageResponse, UserBrief } from "./types";

export type UserRole = "ADMIN" | "USER";
export type UserStatus = "ACTIVE" | "DISABLED";
export type PrincipalType = "USER" | "GROUP";
export type LoginResult = "SUCCESS" | "BAD_PASSWORD" | "UNKNOWN_USER" | "LOCKED" | "DISABLED";
export type AuditAction =
  | "CREATE"
  | "UPDATE"
  | "DELETE"
  | "ENABLE"
  | "DISABLE"
  | "TEST_CONNECTION"
  | "EXPORT"
  | "ROTATE_ACCESS_KEY"
  | "RESET_PASSWORD"
  | "CHANGE_PASSWORD";
export type AuditTargetType =
  | "ATTRIBUTE_DEF"
  | "ATTRIBUTE_VALUE"
  | "ROW_POLICY"
  | "DATA_SOURCE"
  | "SUBJECT"
  | "MCP_SERVICE"
  | "USER_GROUP"
  | "USER_GROUP_MEMBER"
  | "SUBJECT_GRANT"
  | "USER";

export const ALL_USERS_GROUP_ID = "ALL_USERS";

export interface UserGroupBriefVO {
  id: string;
  name: string;
}

export interface UserAccountVO {
  id: string;
  name: string;
  display_name?: string | null;
  role: UserRole;
  status: UserStatus;
  locked_until?: string | null;
  last_login_at?: string | null;
  org?: string | null;
  dept?: string | null;
  groups?: UserGroupBriefVO[] | null;
}

export interface UserListQuery {
  page: number;
  size: number;
  keyword?: string;
  role?: UserRole;
  status?: UserStatus;
  group_id?: string;
  org?: string;
  dept?: string;
  unassigned_org?: boolean;
  unassigned_dept?: boolean;
}

export interface UserDepartmentCountVO {
  org?: string | null;
  dept?: string | null;
  user_count: number;
}

export interface BatchGrantSubjectsRequest {
  resource_type: "SUBJECT";
  principal_type: PrincipalType;
  principal_id: string;
  grant_subject_ids: string[];
  revoke_subject_ids: string[];
}

export interface BatchGrantSubjectsResponse {
  granted: number;
  revoked: number;
}

export interface CreateUserRequest {
  name: string;
  display_name?: string;
  password: string;
  role?: UserRole;
  org?: string;
  dept?: string;
  group_ids?: string[];
}

export interface UpdateUserRequest {
  display_name?: string;
  role?: UserRole;
  org?: string;
  dept?: string;
  group_ids?: string[];
}

export interface UserGroupVO {
  id: string;
  name: string;
  description?: string | null;
  member_count: number;
  built_in: boolean;
}

export interface CreateUserGroupRequest {
  name: string;
  description?: string;
}

export interface UpdateUserGroupRequest {
  name?: string;
  description?: string;
}

export interface PrincipalAclVO {
  id: string;
  resource_id: string;
  resource_name?: string | null;
  permission: string;
  created_by?: string | null;
  created_by_name?: string | null;
  created_at?: string | null;
}

export interface UserSubjectSourceVO {
  principal_type: "USER" | "GROUP";
  principal_id: string;
  principal_name?: string | null;
}

export interface UserSubjectVO {
  subject_id: string;
  subject_name: string;
  sources: UserSubjectSourceVO[];
}

export interface LoginLogVO {
  id: string;
  login_name: string;
  user_id?: string | null;
  result: LoginResult;
  client_ip?: string | null;
  peer_ip?: string | null;
  user_agent?: string | null;
  created_at: string;
}

export interface LoginLogQuery {
  page: number;
  size: number;
  keyword?: string;
  result?: LoginResult;
  from?: string;
  to?: string;
}

export interface AdminAuditLogVO {
  id: string;
  created_at: string;
  target_type: AuditTargetType;
  target_id?: string | null;
  target_key?: string | null;
  action: AuditAction;
  old_value?: string | null;
  new_value?: string | null;
  operator_id?: string | null;
  operator_name?: string | null;
  client_ip?: string | null;
  peer_ip?: string | null;
}

export interface AdminAuditLogQuery {
  page: number;
  size: number;
  action?: AuditAction;
  target_type?: AuditTargetType;
  target_id?: string;
  operator?: string;
  keyword?: string;
  from?: string;
  to?: string;
}

export interface UserImportRowError {
  row_number: number;
  column: string;
  type:
    | "REQUIRED"
    | "TOO_LONG"
    | "NAME_EXISTS"
    | "NAME_DUPLICATED"
    | "PASSWORD_INVALID"
    | "ROLE_UNKNOWN"
    | "GROUP_NOT_FOUND"
    | "NOT_TEXT"
    | "INVALID_VALUE";
  message: string;
}

export interface UserImportRow {
  row_number: number;
  name: string;
  display_name: string;
  role: UserRole;
  org?: string | null;
  dept?: string | null;
  groups: string[];
  errors: UserImportRowError[];
}

export interface UserImportPreview {
  total: number;
  valid: number;
  invalid: number;
  initial_status: UserStatus;
  password_change_required: boolean;
  notice?: string | null;
  rows: UserImportRow[];
}

export interface UserImportResult {
  created: number;
  initial_status: UserStatus;
  password_change_required: boolean;
  message?: string | null;
}

export type ImportFileIssue = "type" | "empty" | "too_large";

export const USER_IMPORT_TIMEOUT_MS = 120_000;
export const USER_IMPORT_MAX_FILE_SIZE = 10 * 1024 * 1024;
export const USER_IMPORT_TEMPLATE_FILENAME = "user-import-template.xlsx";

export function listUsers(
  query: UserListQuery,
  signal?: AbortSignal,
): Promise<PageResponse<UserAccountVO>> {
  return get<PageResponse<UserAccountVO>>("/v1/users", query, signal);
}

export function listDepartmentTree(signal?: AbortSignal): Promise<UserDepartmentCountVO[]> {
  return get<UserDepartmentCountVO[]>("/v1/users/department-tree", undefined, signal);
}

export function createUser(body: CreateUserRequest, signal?: AbortSignal): Promise<IdResponse> {
  return post<IdResponse, CreateUserRequest>("/v1/users", body, signal);
}

export function updateUser(
  id: string,
  body: UpdateUserRequest,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return put<IdResponse, UpdateUserRequest>(`/v1/users/${encodeURIComponent(id)}`, body, signal);
}

export function updateUserStatus(
  id: string,
  status: UserStatus,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return put<IdResponse, { status: UserStatus }>(
    `/v1/users/${encodeURIComponent(id)}/status`,
    { status },
    signal,
  );
}

export function resetUserPassword(
  id: string,
  password: string,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return put<IdResponse, { password: string }>(
    `/v1/users/${encodeURIComponent(id)}/password`,
    { password },
    signal,
  );
}

export function listUserGroups(keyword?: string, signal?: AbortSignal): Promise<UserGroupVO[]> {
  return get<UserGroupVO[]>("/v1/user-groups", keyword ? { keyword } : undefined, signal);
}

export function createUserGroup(
  body: CreateUserGroupRequest,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return post<IdResponse, CreateUserGroupRequest>("/v1/user-groups", body, signal);
}

export function updateUserGroup(
  id: string,
  body: UpdateUserGroupRequest,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return put<IdResponse, UpdateUserGroupRequest>(
    `/v1/user-groups/${encodeURIComponent(id)}`,
    body,
    signal,
  );
}

export function deleteUserGroup(id: string, signal?: AbortSignal): Promise<IdResponse> {
  return del<IdResponse>(`/v1/user-groups/${encodeURIComponent(id)}`, undefined, signal);
}

export function listUserGroupMembers(groupId: string, signal?: AbortSignal): Promise<UserBrief[]> {
  return get<UserBrief[]>(
    `/v1/user-groups/${encodeURIComponent(groupId)}/members`,
    undefined,
    signal,
  );
}

export function addUserGroupMembers(
  groupId: string,
  userIds: string[],
  signal?: AbortSignal,
): Promise<IdResponse> {
  return post<IdResponse, { user_ids: string[] }>(
    `/v1/user-groups/${encodeURIComponent(groupId)}/members`,
    { user_ids: userIds },
    signal,
  );
}

export function removeUserGroupMember(
  groupId: string,
  userId: string,
  signal?: AbortSignal,
): Promise<IdResponse> {
  return del<IdResponse>(
    `/v1/user-groups/${encodeURIComponent(groupId)}/members/${encodeURIComponent(userId)}`,
    undefined,
    signal,
  );
}

export function listUserSubjects(userId: string, signal?: AbortSignal): Promise<UserSubjectVO[]> {
  return get<UserSubjectVO[]>(
    `/v1/users/${encodeURIComponent(userId)}/subjects`,
    undefined,
    signal,
  );
}

export function listPrincipalAcls(
  principalType: PrincipalType,
  principalId: string,
  signal?: AbortSignal,
): Promise<PrincipalAclVO[]> {
  return get<PrincipalAclVO[]>(
    "/v1/acls",
    { principal_type: principalType, principal_id: principalId },
    signal,
  );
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
  signal?: AbortSignal,
): Promise<IdResponse> {
  return post<IdResponse, GrantRequest>(
    `/v1/acls/${resourceType}/${encodeURIComponent(resourceId)}`,
    data,
    signal,
  );
}

export function batchGrantSubjects(
  body: BatchGrantSubjectsRequest,
  signal?: AbortSignal,
): Promise<BatchGrantSubjectsResponse> {
  return post<BatchGrantSubjectsResponse, BatchGrantSubjectsRequest>(
    "/v1/acls/batch",
    body,
    signal,
  );
}

export function revokeAcl(
  resourceType: string,
  resourceId: string,
  principalId: string,
  principalType: "USER" | "GROUP" = "USER",
  signal?: AbortSignal,
): Promise<IdResponse> {
  return del<IdResponse>(
    `/v1/acls/${resourceType}/${encodeURIComponent(resourceId)}/${principalType}/${encodeURIComponent(principalId)}`,
    undefined,
    signal,
  );
}

export function listLoginLogs(
  query: LoginLogQuery,
  signal?: AbortSignal,
): Promise<PageResponse<LoginLogVO>> {
  return get<PageResponse<LoginLogVO>>("/v1/login-logs", query, signal);
}

export function listAdminAuditLogs(
  query: AdminAuditLogQuery,
  signal?: AbortSignal,
): Promise<PageResponse<AdminAuditLogVO>> {
  return get<PageResponse<AdminAuditLogVO>>("/v1/admin-audit-logs", query, signal);
}

export function downloadUserImportTemplate(signal?: AbortSignal): Promise<Blob> {
  return getBlob("/v1/users/import/template", signal, USER_IMPORT_TIMEOUT_MS);
}

export function previewUserImport(file: File, signal?: AbortSignal): Promise<UserImportPreview> {
  return post<UserImportPreview, FormData>(
    "/v1/users/import/preview",
    importForm(file),
    signal,
    USER_IMPORT_TIMEOUT_MS,
  );
}

export function importUsers(file: File, signal?: AbortSignal): Promise<UserImportResult> {
  return post<UserImportResult, FormData>(
    "/v1/users/import",
    importForm(file),
    signal,
    USER_IMPORT_TIMEOUT_MS,
  );
}

function importForm(file: File): FormData {
  const form = new FormData();
  form.append("file", file);
  return form;
}

/** Checks the file name and size before the import file is sent to the server. */
export function validateImportFile(file: Pick<File, "name" | "size"> | null | undefined) {
  if (!file || !/\.xlsx$/i.test(file.name.trim())) return "type" satisfies ImportFileIssue;
  if (file.size <= 0) return "empty" satisfies ImportFileIssue;
  if (file.size > USER_IMPORT_MAX_FILE_SIZE) return "too_large" satisfies ImportFileIssue;
  return null;
}

function isImportRowError(value: unknown): value is UserImportRowError {
  if (!value || typeof value !== "object") return false;
  const candidate = value as Record<string, unknown>;
  return (
    typeof candidate.row_number === "number" &&
    typeof candidate.column === "string" &&
    typeof candidate.message === "string"
  );
}

/** Row errors of an AUTH013 rejection body, ordered by row number. */
export function importRejectionRows(error: unknown): UserImportRowError[] {
  const raw = normalizeError(error).raw as { response?: { data?: unknown } } | undefined;
  const data = raw?.response?.data;
  if (!data || typeof data !== "object") return [];
  const errors = (data as { errors?: unknown }).errors;
  if (!Array.isArray(errors)) return [];
  return errors
    .filter(isImportRowError)
    .map((row, index) => ({ row, index }))
    .sort((left, right) => left.row.row_number - right.row.row_number || left.index - right.index)
    .map(({ row }) => row);
}

/** Every row error of a preview, ordered by row number in the order the server reported them. */
export function previewImportRows(preview: UserImportPreview | undefined): UserImportRowError[] {
  if (!preview) return [];
  return preview.rows
    .flatMap((row) => row.errors ?? [])
    .map((row, index) => ({ row, index }))
    .sort((left, right) => left.row.row_number - right.row.row_number || left.index - right.index)
    .map(({ row }) => row);
}
