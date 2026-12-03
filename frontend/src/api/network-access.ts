import { get, post, put } from "./http";

export type AccessScope = "LOCAL" | "LAN" | "PUBLIC";
export type InterfaceKind = "LOOPBACK" | "LAN" | "PUBLIC" | "CONTAINER" | "LINK_LOCAL";

export interface NetworkAccessPayload {
  /** HTTP(S) origin advertised to MCP clients. Null restores the deployment fallback. */
  public_base_url: string | null;
  /** Intended audience only; does not change listening sockets, routing, or authorization. */
  access_scope: AccessScope;
}

export interface NetworkAccessSettings extends NetworkAccessPayload {
  /** Spring Boot listen address; changes through deployment configuration require a restart. */
  listen_address: string;
  listen_port: number;
  interfaces: { name: string; address: string; kind: InterfaceKind }[];
}

export interface ConnectivityResult {
  /** True when the server received an HTTP response, even if the endpoint requires authentication. */
  reachable: boolean;
  status: number | null;
  latency_ms: number | null;
  failure: "NOT_CONFIGURED" | "ADDRESS_BLOCKED" | "TIMEOUT" | "CONNECTION_FAILED" | "BUSY" | null;
}

const path = "/v1/system/network-access";

export function networkAdminAccess() {
  return get<{ admin: boolean }>(`${path}/access`);
}

export function getNetworkAccess() {
  return get<NetworkAccessSettings>(path);
}

export function saveNetworkAccess(payload: NetworkAccessPayload) {
  return put<NetworkAccessSettings, NetworkAccessPayload>(path, payload);
}

export function checkMcpConnectivity(code: string) {
  return post<ConnectivityResult>(`${path}/check/${encodeURIComponent(code)}`);
}
