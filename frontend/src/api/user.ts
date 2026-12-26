import { get } from "./http";
import type { UserBrief } from "./types";

export function searchUsers(keyword: string, signal?: AbortSignal): Promise<UserBrief[]> {
  return get<UserBrief[]>("/v1/users/search", { keyword }, signal);
}
