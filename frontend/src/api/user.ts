import { get } from "./http";
import type { PageResponse, UserBrief } from "./types";

export interface UserGroupBrief {
  id: string;
  name: string;
}

export interface UserAccount {
  id: string;
  name: string;
  display_name?: string;
  role: "ADMIN" | "USER";
  status: "ACTIVE" | "DISABLED";
  org?: string;
  dept?: string;
  groups?: UserGroupBrief[];
}

export interface UserListQuery {
  page?: number;
  size?: number;
  keyword?: string;
  status?: "ACTIVE" | "DISABLED";
}

export function searchUsers(keyword: string, signal?: AbortSignal): Promise<UserBrief[]> {
  return get<UserBrief[]>("/v1/users/search", { keyword }, signal);
}

export function listUsers(
  query: UserListQuery = {},
  signal?: AbortSignal,
): Promise<PageResponse<UserAccount>> {
  return get<PageResponse<UserAccount>>("/v1/users", query, signal);
}
