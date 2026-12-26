/**
 * Whether a service is live. Publishing writes the active version in the same transaction that
 * marks a service PUBLISHED; re-enabling moves a previously published service back to PUBLISHED
 * with the version from that publish, so the published status alone identifies a live service.
 */
export function isMcpServicePublished(status?: string | null): boolean {
  return status === "PUBLISHED";
}
