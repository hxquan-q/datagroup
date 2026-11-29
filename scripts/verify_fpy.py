import json, sys, urllib.request

BASE = "http://localhost:8085"

def api(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path,
        data=json.dumps(body).encode() if body is not None else None,
        method=method, headers={"Content-Type": "application/json"})
    if token: req.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(req, timeout=90) as resp:
            raw = resp.read().decode()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as e:
        return {"_err": e.code, "_detail": e.read().decode()[:500]}

def login(name, pw):
    return api("POST", "/v1/auth/login", {"type":"local","name":name,"password":pw})["token"]

def test_tool(token, svc, tool, args):
    return api("POST", f"/v1/mcp-services/{svc}/tools/{tool}/test", {"arguments": args}, token=token)

admin = login("admin", "admin123")
svc = api("GET", "/v1/mcp-services?page=1&page_size=50", token=admin)["data"][0]["id"]
results = []

def check(label, cond, detail=""):
    results.append((label, cond, detail))
    print(("PASS " if cond else "FAIL ") + label + (f" — {detail}" if detail and not cond else ""))

# 1. search finds the metric
r = test_tool(admin, svc, "SEARCH_SEMANTICS", {"keywords": ["一次通过率"]})
dump = json.dumps(r, ensure_ascii=False)
check("search finds fpy by alias", "fpy" in dump and "_err" not in r, dump[:200])

# 2. inspect_metric returns caliber
r = test_tool(admin, svc, "INSPECT_METRIC", {"metric": "fpy"})
dump = json.dumps(r, ensure_ascii=False)
check("inspect returns numerator", "numerator" in dump and "FIRST" in dump, dump[:200])
check("inspect returns permission dimension", "permission" in dump and "line" in dump, dump[:200])
check("inspect returns time field", "inspect_time" in dump, dump[:200])

# 3. admin query overall: FPY = 0.9
r = test_tool(admin, svc, "QUERY_METRIC", {"metric": "fpy", "arguments": {"start_time": "2026-10-01 00:00:00", "end_time": "2026-12-01 00:00:00"}})
dump = json.dumps(r)
check("admin overall FPY = 0.9", '"metric_value"' in dump.replace("metricValue","metric_value") and ("0.9" in dump), dump[:300])

# 4. admin group by line: L1=0.96, L2=0.84
r = test_tool(admin, svc, "QUERY_METRIC", {"metric": "fpy", "dimensions": ["line"], "arguments": {"start_time": "2026-10-01 00:00:00", "end_time": "2026-12-01 00:00:00"}})
dump = json.dumps(r)
check("admin by line: L1=0.96 L2=0.84", "L1" in dump and "L2" in dump and "0.96" in dump and "0.84" in dump, dump[:400])

# 5. operator (grant L1): overall query forced to L1 only; by-line query shows only L1
op = login("operator", "operator123")
r = test_tool(op, svc, "QUERY_METRIC", {"metric": "fpy", "dimensions": ["line"], "arguments": {"start_time": "2026-10-01 00:00:00", "end_time": "2026-12-01 00:00:00"}})
dump = json.dumps(r)
check("operator sees only L1 (0.96), no L2", "L1" in dump and "L2" not in dump and "0.96" in dump, dump[:400])

# 6. operator asking L2 explicitly gets nothing / denied
r = test_tool(op, svc, "QUERY_METRIC", {"metric": "fpy", "dimensions": ["line"], "arguments": {"line": ["L2"], "start_time": "2026-10-01 00:00:00", "end_time": "2026-12-01 00:00:00"}})
dump = json.dumps(r)
check("operator requesting only L2 is denied/empty", "L2" not in dump or "denied" in dump.lower() or "Access denied" in dump, dump[:300])

print()
failed = [x for x in results if not x[1]]
print(f"{len(results)-len(failed)}/{len(results)} acceptance checks passed")
sys.exit(1 if failed else 0)
