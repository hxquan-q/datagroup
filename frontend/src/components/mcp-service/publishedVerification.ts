import type { McpServiceVO } from "~/api/mcp-service";
import { resolveConnection } from "./clientConnection";

type Service = Pick<McpServiceVO, "code" | "endpoint_path" | "status" | "active_version_number">;
type Verification =
  | { state: "needsEndpoint" | "needsVersion" | "unsafeEndpoint" | "remoteHttp" }
  | { state: "ready"; version: number; command: string };

// These plain ASCII components fit both the local verifier and quoted terminal arguments.
const serviceUrl = /^https?:\/\/[a-z\d.:[\]-]+(?:\/[\w.~-]+)+$/i;

export function publishedVerification(service: Service | null, origin: string): Verification {
  const connection = resolveConnection(service, origin);
  if (connection.state !== "ready" || !service) return { state: "needsEndpoint" };
  if (connection.remoteHttp) return { state: "remoteHttp" };
  const version = service.active_version_number;
  if (typeof version !== "number" || !Number.isSafeInteger(version) || version < 1) {
    return { state: "needsVersion" };
  }

  // Validate the supplied URL before normalisation as well as the URL sent to the verifier.
  const raw =
    service.endpoint_path === `/${service.code}/mcp`
      ? origin.trim().replace(/\/$/, "") + service.endpoint_path
      : service.endpoint_path;
  if (
    !serviceUrl.test(raw) ||
    !serviceUrl.test(connection.url) ||
    /\/(?:\.|\.\.)(?:\/|$)/.test(raw) ||
    new URL(connection.url).port === "0"
  ) {
    return { state: "unsafeEndpoint" };
  }

  const command = `python3 datagroup-verify.py --endpoint "${connection.url}" --service ${connection.code} --version ${version}`;
  return { state: "ready", version, command };
}
