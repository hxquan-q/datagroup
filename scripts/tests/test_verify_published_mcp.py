"""Run the distributed verifier against an isolated, scripted Datagroup endpoint."""
import contextlib
import http.server
import json
import os
from pathlib import Path
import subprocess
import sys
import threading
import unittest

SCRIPT = Path(__file__).resolve().parents[2] / "frontend/public/datagroup-verify.py"
KEY = "mcp_test_value_not_a_real_credential"
KEY_ENV = "DATAGROUP_MCP_KEY_QUALITY"

@contextlib.contextmanager
def endpoint(case, host="127.0.0.1"):
    calls = []
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, *_args):
            pass
        def do_POST(self):
            request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            method = request["method"]
            token = self.headers.get("Authorization")
            calls.append((self.path, token, method, self.headers.get("MCP-Protocol-Version")))
            status = 200
            payload = None
            if case == "redirect":
                status = 307
            elif not token and case != "anonymous":
                status = 401
            elif case == "denied":
                status = 403
            elif method == "notifications/initialized":
                status = 202
            else:
                is_hello = method == "initialize"
                target = {"code": "wrong" if case == "wrong-service" else "quality", "version": 3}
                if case == "republished" and not is_hello:
                    target["version"] = 4
                result = {"_meta": {"datagroup/publishedService": target}}
                if case == "old-server":
                    result.pop("_meta")
                if is_hello:
                    result.update(protocolVersion="2025-11-25", capabilities={"tools": {}},
                                  serverInfo={"name": "Quality", "version": "v3"})
                    if case == "bad-handshake":
                        result["serverInfo"].pop("name")
                    if case == "empty":
                        result["capabilities"] = {}
                else:
                    result["tools"] = [{"name": "inspect_metric", "inputSchema": {"type": "object"}}]
                    if case == "empty":
                        result["tools"] = []
                    if case == "bad-schema":
                        result["tools"][0]["inputSchema"] = {}
                    if case == "incomplete":
                        result["nextCursor"] = "another-page"
                    if case == "invalid-tools":
                        result["tools"] = [{"bogus": "not a tool"}]
                payload = {"jsonrpc": "2.0", "result": result, "id": request.get("id")}
                if case == "wrong-id":
                    payload["id"] = "not-the-request"
                if case == "rpc-error":
                    payload["error"] = {"code": -1, "message": KEY}
            body = json.dumps(payload).encode() if payload is not None else b""
            self.send_response(status)
            if status == 307:
                self.send_header("Location", "/another/mcp")
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
    with http.server.ThreadingHTTPServer((host, 0), Handler) as server:
        thread = threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.01})
        thread.start()
        try:
            yield f"http://{host}:{server.server_port}/gateway/quality/mcp", calls
        finally:
            server.shutdown()
            thread.join()

def run(url, *extra, key=KEY, env_name=KEY_ENV):
    env = {name: value for name, value in os.environ.items() if not name.startswith("DATAGROUP_MCP_")}
    env[env_name] = key
    return subprocess.run([sys.executable, str(SCRIPT), "--endpoint", url, "--service", "quality",
                           "--version", "3", *extra], env=env, capture_output=True, text=True, timeout=10)

class PublishedVerifierTest(unittest.TestCase):
    def test_real_cli_checks_auth_handshake_and_complete_pinned_tool_list_without_execution(self):
        with endpoint("ok") as (url, calls):
            result = run(url, "--require-tool", "inspect_metric")
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("PASS", result.stdout)
            self.assertEqual([c[2] for c in calls], ["initialize", "initialize",
                                                      "notifications/initialized", "tools/list"])
            self.assertIsNone(calls[0][1])
            self.assertTrue(all(c[1] == "Bearer " + KEY for c in calls[1:]))
            self.assertTrue(all(c[0] == "/gateway/quality/mcp" for c in calls))
            self.assertTrue(all(c[3] == "2025-11-25" for c in calls[2:]))
            self.assertNotIn(KEY, result.stderr + result.stdout)

    def test_refuses_incomplete_untrusted_ambiguous_or_stale_evidence(self):
        for case, count in [("anonymous", 1), ("redirect", 1), ("denied", 2),
                            ("wrong-service", 2), ("wrong-id", 2), ("old-server", 2), ("bad-handshake", 2),
                            ("rpc-error", 2), ("invalid-tools", 4), ("bad-schema", 4), ("republished", 4),
                            ("incomplete", 4)]:
            with self.subTest(case=case), endpoint(case) as (url, calls):
                result = run(url)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn("PASS", result.stdout)
                self.assertNotIn(KEY, result.stdout + result.stderr)
                self.assertEqual(len(calls), count)
                self.assertNotIn("tools/call", [c[2] for c in calls])

    def test_empty_published_catalog_is_distinct_from_transport_or_auth_failure(self):
        with endpoint("empty") as (url, _):
            result = run(url)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("0 tools", result.stdout)
            self.assertIn("names present: none", result.stdout)
            self.assertNotEqual(run(url, "--require-tool", "inspect_metric").returncode, 0)

    def test_missing_expected_tool_fails_without_query(self):
        with endpoint("ok") as (url, calls):
            result = run(url, "--require-tool", "query_metric")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("required", result.stderr.lower())
            self.assertEqual(calls[-1][2], "tools/list")

    def test_probe_sends_only_one_anonymous_request_even_with_a_key(self):
        with endpoint("ok") as (url, calls):
            result = run(url, "--probe-only")
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("REACHABLE", result.stdout)
            self.assertNotIn("PASS", result.stdout)
            self.assertEqual([(c[1], c[2]) for c in calls], [(None, "initialize")])
            result = run(url, "--probe-only", "--allow-plaintext-http")
            self.assertNotEqual(result.returncode, 0)
            self.assertEqual(len(calls), 1)

    def test_non_whitelisted_http_requires_an_explicit_mode(self):
        with endpoint("ok", host="127.0.0.2") as (url, calls):
            self.assertNotEqual(run(url).returncode, 0)
            self.assertEqual(calls, [])
            self.assertEqual(run(url, "--probe-only", key="").returncode, 0)
            self.assertEqual(len(calls), 1)
            self.assertIsNone(calls[0][1])
            result = run(url, "--allow-plaintext-http")
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("3/3 Published tool catalog: 1 tools", result.stdout)
            self.assertEqual([c[2] for c in calls[1:]], ["initialize", "initialize",
                                                          "notifications/initialized", "tools/list"])
            self.assertNotIn(KEY, result.stdout + result.stderr)

    def test_reads_the_per_service_variable_or_an_explicit_one(self):
        with endpoint("ok") as (url, calls):
            self.assertNotEqual(run(url, env_name="DATAGROUP_MCP_API_KEY").returncode, 0)
            self.assertEqual(calls, [])
            result = run(url, "--token-env", "QUALITY_KEY", env_name="QUALITY_KEY")
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertTrue(all(c[1] == "Bearer " + KEY for c in calls[1:]))
            result = run(url, "--token-env", "BAD-NAME", env_name="QUALITY_KEY")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("--token-env", result.stderr)

    def test_names_the_variable_after_the_service_code(self):
        with endpoint("ok") as (url, _):
            result = run(url, key="")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(KEY_ENV, result.stderr)

    def test_invalid_targets_and_credentials_never_connect(self):
        with endpoint("ok") as (url, calls):
            cases = [(url + "?key=" + KEY, KEY), (url.replace("quality", "other"), KEY),
                     (url.replace("/gateway/", "/../"), KEY), (url, "two words"),
                     (url, ""), (url.replace("127.0.0.1", "example.com"), KEY)]
            for target, key in cases:
                with self.subTest(target=target[:22]):
                    result = run(target, key=key)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertNotIn(KEY, result.stderr + result.stdout)
            self.assertEqual(calls, [])

if __name__ == "__main__":
    unittest.main()
