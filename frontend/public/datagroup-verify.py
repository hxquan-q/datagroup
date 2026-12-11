#!/usr/bin/env python3
"""Verify one published Datagroup MCP service with its service key (stdlib only)."""
import argparse
import http.client
import json
import os
import re
import ssl
import sys
import uuid
from urllib.parse import urlsplit

PROTOCOL = "2025-11-25"
PUBLISHED = "datagroup/publishedService"
MAX_BODY = 4 * 1024 * 1024
KEY_ENV_PREFIX = "DATAGROUP_MCP_KEY_"
SEMANTIC_TOOLS = ("search_semantics", "inspect_metric", "query_metric")


class VerificationError(Exception):
    """A safe-to-print diagnostic, never populated from a response body."""


def target_for(endpoint, code, version, remote_http=False):
    if not re.fullmatch(r"[a-z0-9](?:[a-z0-9_-]{0,62}[a-z0-9])?", code) or version < 1:
        raise VerificationError("Invalid service code or published version.")
    if not re.fullmatch(r"https?://[a-zA-Z0-9.:[\]-]+(?:/[A-Za-z0-9._~-]+)+", endpoint):
        raise VerificationError("Invalid endpoint. Copy the published service URL, without credentials or query.")
    try:
        url = urlsplit(endpoint)
        host = url.hostname
        port = url.port
    except ValueError:
        raise VerificationError("Invalid endpoint host or port.") from None
    if (not host or port == 0 or not url.path.endswith("/" + code + "/mcp")
            or any(part in (".", "..") for part in url.path.split("/"))):
        raise VerificationError("Endpoint path does not match the selected service.")
    if url.scheme != "https" and host not in ("localhost", "127.0.0.1", "::1") and not remote_http:
        raise VerificationError("Remote HTTP requires --probe-only or explicit --allow-plaintext-http.")
    return url


def key_env(code):
    """The environment variable that holds the service key, as named in the console."""
    return KEY_ENV_PREFIX + code.upper().replace("-", "_")


def post(url, payload, key=None):
    # A direct connection sends neither console cookies nor credentials on redirects.
    connection_type = http.client.HTTPSConnection if url.scheme == "https" else http.client.HTTPConnection
    conn = connection_type(url.hostname, url.port, timeout=12)
    headers = {"Accept": "application/json, text/event-stream", "Content-Type": "application/json",
               "Cache-Control": "no-store"}
    if key is not None:
        headers["Authorization"] = "Bearer " + key
    if payload["method"] != "initialize":
        headers["MCP-Protocol-Version"] = PROTOCOL
    try:
        conn.request("POST", url.path, json.dumps(payload).encode("utf-8"), headers)
        res = conn.getresponse()
        if 300 <= res.status < 400:
            raise VerificationError("Redirect refused. Check the exact external service URL.")
        if res.status != 200:
            return res.status, None
        if res.getheader("Content-Type", "").split(";")[0].strip().lower() != "application/json":
            raise VerificationError("Expected a JSON response from the published endpoint.")
        raw = res.read(MAX_BODY + 1)
        if len(raw) > MAX_BODY:
            raise VerificationError("Catalog response exceeds the verifier limit.")
        return res.status, json.loads(raw)
    except (ValueError, RecursionError):
        raise VerificationError("Malformed endpoint response or invalid request.") from None
    except (OSError, ssl.SSLError, http.client.HTTPException):
        raise VerificationError("Connection failed. Check DNS, TLS and reachability from this host.") from None
    finally:
        conn.close()


def checked_result(status, doc, req_id):
    if status != 200:
        if status == 401:
            raise VerificationError("Service key rejected (HTTP 401). Use this service's current key.")
        if status == 403:
            raise VerificationError("This host's address is not in the service's IP allowlist (HTTP 403).")
        if status in (404, 503):
            raise VerificationError("Service does not exist, is unpublished, or is disabled (HTTP %d)." % status)
        raise VerificationError("Unexpected service response (HTTP %d)." % status)
    if not (isinstance(doc, dict) and doc.get("jsonrpc") == "2.0" and doc.get("id") == req_id
            and "error" not in doc and isinstance(doc.get("result"), dict)):
        raise VerificationError("Invalid or unsuccessful JSON-RPC reply for this request.")
    return doc["result"]


def require_snapshot(result, service, version):
    meta = result.get("_meta")
    snapshot = meta.get(PUBLISHED) if isinstance(meta, dict) else None
    if not isinstance(snapshot, dict):
        raise VerificationError("No Datagroup snapshot identity; this server cannot confirm the published revision.")
    if (snapshot.get("code") != service or type(snapshot.get("version")) is not int
            or snapshot["version"] != version):
        raise VerificationError("Service or published version differs. Reload the console and verify the destination.")


def request(method, params):
    return {"jsonrpc": "2.0", "id": uuid.uuid4().hex, "method": method, "params": params}


def verify(args):
    url = target_for(args.endpoint, args.service, args.version, args.probe_only or args.allow_plaintext_http)
    env = args.token_env or key_env(args.service)
    if not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]{0,127}", env):
        raise VerificationError("Invalid --token-env variable name.")
    key = None if args.probe_only else os.environ.get(env, "")
    if key is not None and not re.fullmatch(r"[!-~]{1,1024}", key):
        raise VerificationError("Set %s to this service's key on this machine." % env)
    if args.probe_only and args.require_tool:
        raise VerificationError("--require-tool needs authenticated discovery.")
    if any(not re.fullmatch(r"[A-Za-z0-9_.-]{1,128}", name) for name in args.require_tool):
        raise VerificationError("Invalid required tool name.")
    hello = {"protocolVersion": PROTOCOL, "capabilities": {},
             "clientInfo": {"name": "datagroup-published-verifier", "version": "1"}}
    status, _ = post(url, request("initialize", hello))
    if status not in (401, 403):
        raise VerificationError("Expected HTTP 401/403 for a request without a key; received HTTP %d. Check the endpoint." % status)
    if args.probe_only:
        print("REACHABLE: HTTP %d. Credentials are required. Key, snapshot and catalog were not tested." % status)
        return
    print("1/3 Request without a key rejected (HTTP %d)." % status)
    handshake = request("initialize", hello)
    result = checked_result(*post(url, handshake, key), handshake["id"])
    require_snapshot(result, args.service, args.version)
    info = result.get("serverInfo")
    caps = result.get("capabilities")
    if not (result.get("protocolVersion") == PROTOCOL and isinstance(info, dict)
            and isinstance(info.get("name"), str) and info["name"].strip()
            and info.get("version") == "v%d" % args.version and isinstance(caps, dict)):
        raise VerificationError("Handshake protocol or published version does not match.")
    print("2/3 Service key accepted. Published service: %s v%d." % (args.service, args.version))
    status, _ = post(url, {"jsonrpc": "2.0", "method": "notifications/initialized"}, key)
    if status != 202:
        raise VerificationError("Server did not acknowledge initialization.")
    catalog = request("tools/list", {})
    result = checked_result(*post(url, catalog, key), catalog["id"])
    require_snapshot(result, args.service, args.version)
    tools = result.get("tools")
    if not isinstance(tools, list) or result.get("nextCursor") is not None:
        raise VerificationError("Incomplete tool catalog; cannot attest to required tools.")
    names = set()
    for tool in tools:
        if not (isinstance(tool, dict) and isinstance(tool.get("name"), str) and tool["name"].strip()
                and isinstance(tool.get("inputSchema"), dict) and tool["inputSchema"].get("type") == "object"
                and tool["name"] not in names):
            raise VerificationError("Malformed tool metadata in the published catalog.")
        names.add(tool["name"])
    if bool(names) != isinstance(caps.get("tools"), dict):
        raise VerificationError("Handshake and catalog disagree about tool availability.")
    if not set(args.require_tool).issubset(names):
        raise VerificationError("A required tool is absent from the published catalog.")
    print("3/3 Published tool catalog: %d tools." % len(names))
    print("Semantic tool names present: " + (", ".join(t for t in SEMANTIC_TOOLS if t in names) or "none"))
    print("PASS: authenticated discovery only. No tool calls, SQL, metric values or row permissions tested.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--endpoint", required=True, help="Exact service URL from a trusted console")
    parser.add_argument("--service", required=True, help="Published service code")
    parser.add_argument("--version", type=int, required=True, help="Expected published version number")
    parser.add_argument("--require-tool", action="append", default=[], help="Assert a catalog name (repeatable)")
    parser.add_argument("--token-env", help="Environment variable holding the service key "
                        "(default: DATAGROUP_MCP_KEY_<SERVICE>, upper-cased, '-' as '_')")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--probe-only", action="store_true", help="Check reachability without reading or sending a key")
    mode.add_argument("--allow-plaintext-http", action="store_true", help="Allow authenticated discovery over unencrypted HTTP")
    try:
        verify(parser.parse_args())
    except VerificationError as exc:
        print("FAIL: " + str(exc), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
