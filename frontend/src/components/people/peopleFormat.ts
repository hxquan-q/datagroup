import {
  ALL_USERS_GROUP_ID,
  type LoginResult,
  type UserGroupVO,
  type UserRole,
  type UserStatus,
  type UserSubjectSourceVO,
} from "~/api/people";

export type StatusTone = "success" | "warning" | "danger" | "primary" | "neutral";
type Translate = (key: string, params?: Record<string, unknown>) => string;

/** A user group with the subjects it has been granted, as shown in the group list. */
export interface UserGroupListItem {
  group: UserGroupVO;
  subjects: string[];
}

export const USER_ROLE_OPTIONS: UserRole[] = ["USER", "ADMIN"];
export const LOGIN_RESULT_OPTIONS: LoginResult[] = [
  "SUCCESS",
  "BAD_PASSWORD",
  "UNKNOWN_USER",
  "LOCKED",
  "DISABLED",
];

export function displayPersonName(person: {
  name?: string | null;
  display_name?: string | null;
}): string {
  const displayName = person.display_name?.trim();
  return displayName || person.name || "";
}

/** Display name of a user group; the built-in all-users group is shown as Everyone. */
export function displayGroupName(
  group: Pick<UserGroupVO, "id" | "name" | "built_in">,
  t: Translate,
): string {
  if (group.built_in || group.id === ALL_USERS_GROUP_ID) return t("people.detail.sourceAllUsers");
  return group.name;
}

export function roleLabel(role: UserRole, t: Translate): string {
  return t(`people.role.${role}`);
}

export function statusLabel(status: UserStatus, t: Translate): string {
  return t(`people.status.${status}`);
}

export function statusTone(status: UserStatus): StatusTone {
  return status === "ACTIVE" ? "success" : "neutral";
}

export function loginResultLabel(result: LoginResult, t: Translate): string {
  return t(`people.loginResult.${result}`);
}

export function loginResultTone(result: LoginResult): StatusTone {
  if (result === "SUCCESS") return "success";
  if (result === "DISABLED") return "neutral";
  return "danger";
}

export function loginSourceAddress(log: {
  client_ip?: string | null;
  peer_ip?: string | null;
}): string {
  return log.client_ip || log.peer_ip || "";
}

/** Human label of each subject grant source: personal, a named group, or the built-in all-users group. */
export function describeSubjectSources(sources: UserSubjectSourceVO[], t: Translate): string {
  return sources
    .map((source) => {
      if (source.principal_type === "USER") return t("people.detail.sourcePersonal");
      if (source.principal_id === ALL_USERS_GROUP_ID) return t("people.detail.sourceAllUsers");
      return t("people.detail.sourceGroup", {
        name: source.principal_name || source.principal_id,
      });
    })
    .join("、");
}

/** The signed-in account cannot change its own role or disable itself. */
export function selfProtection(userId: string, currentUserId?: string | null) {
  const isSelf = Boolean(currentUserId) && userId === currentUserId;
  return {
    isSelf,
    roleLocked: isSelf,
    disableLocked: isSelf,
    reasonKey: isSelf ? "people.detail.selfProtection" : null,
  };
}
