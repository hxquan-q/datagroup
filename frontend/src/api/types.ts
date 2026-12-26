export interface IdResponse {
  id: string;
}

export interface PageResponse<T> {
  data: T[];
  total: number;
  page: number;
  size: number;
  total_pages: number;
}

export interface BaseResourceVO {
  id: string;
  name: string;
  description?: string | null;

  created_by?: string | null;
  created_at?: string | null; // ISO 8601 datetime string
  updated_by?: string | null;
  updated_at?: string | null;

  created_user_name?: string | null;
  updated_user_name?: string | null;
}

export interface LoginRequest {
  type: string;
  name: string;
  password: string;
}

export interface LoginResponse {
  token: string;
}

export interface ChangePasswordRequest {
  current_password: string;
  new_password: string;
}

export interface User {
  id: string;
  name: string;
  display_name?: string;
  role: "ADMIN" | "USER";
  password_change_required: boolean;
}

export interface AclEntry {
  id: string;
  principal_type: "USER" | "GROUP";
  principal_id: string;
  principal_name?: string;
  login_name?: string;
  member_count?: number;
  permission: "VIEW" | "EDIT";
  created_by?: string;
  created_by_name?: string;
  created_at?: string;
}

export interface GrantRequest {
  principal_type: "USER" | "GROUP";
  principal_id: string;
}

export interface UserBrief {
  id: string;
  name: string;
  display_name?: string;
}

// API key (GET /v1/auth/api-keys list item)
export interface ApiKey {
  id: string;
  name: string;
  key_mask: string;
  created_at: string;
  expires_at: string | null;
  last_used_at: string | null;
}

export interface ApiKeyCreated {
  id: string;
  name: string;
  /** Plaintext bearer credential returned only at creation. */
  key: string;
  key_mask: string;
  expires_at: string | null;
}
