import { del, get, post, put } from "./http";
import type {
  ApiKey,
  ApiKeyCreated,
  ChangePasswordRequest,
  LoginRequest,
  LoginResponse,
  User,
} from "./types";

export async function login(type: string, name: string, password: string): Promise<LoginResponse> {
  return post<LoginResponse>("/v1/auth/login", {
    type,
    name,
    password,
  } as LoginRequest);
}

export async function me(): Promise<User> {
  return get<User>("/v1/auth/me");
}

/** Changes the signed-in account's password and returns the token that replaces the stored one. */
export async function changePassword(
  currentPassword: string,
  newPassword: string,
): Promise<LoginResponse> {
  return put<LoginResponse, ChangePasswordRequest>("/v1/auth/password", {
    current_password: currentPassword,
    new_password: newPassword,
  });
}

export async function createApiKey(name: string, expiresInDays?: number): Promise<ApiKeyCreated> {
  return post<ApiKeyCreated>("/v1/auth/api-keys", {
    name,
    expires_in_days: expiresInDays,
  });
}

export async function listApiKeys(): Promise<ApiKey[]> {
  return get<ApiKey[]>("/v1/auth/api-keys");
}

export async function deleteApiKey(id: string): Promise<void> {
  return del<void>(`/v1/auth/api-keys/${id}`);
}
