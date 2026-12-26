/**
 * Whether a service is live. The backend assigns the active version in the same transaction that
 * marks a service PUBLISHED, so the published status alone identifies a live service.
 */
export function isMcpServicePublished(status?: string | null): boolean {
  return status === "PUBLISHED";
}
