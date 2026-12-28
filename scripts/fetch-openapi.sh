#!/usr/bin/env bash
# Refresh the documentation, bundled skill and TypeScript from one SpringDoc response.
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ $# -gt 1 ]]; then
  echo "Usage: scripts/fetch-openapi.sh [generated-openapi.json]" >&2
  exit 2
fi

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
python3 - "$tmp/openapi.json" "${1:-}" <<'PY'
import json
import os
import sys
from pathlib import Path
from urllib.request import urlopen

out, source = sys.argv[1:]
if source:
    api = json.loads(Path(source).read_bytes())
else:
    url = os.environ.get("XIAOAI_API_DOCS_URL", "http://localhost:8085/v3/api-docs")
    with urlopen(url, timeout=30) as response:
        api = json.load(response)

version = json.loads(Path("frontend/package.json").read_bytes())["version"]
if (api.get("info", {}).get("title") != "XIAOAI API"
        or api["info"].get("version") != version
        or not api.get("openapi", "").startswith("3.")
        or not api.get("paths") or not api.get("components", {}).get("schemas")):
    sys.exit(f"Expected the XIAOAI OpenAPI document for version {version}")

# SpringDoc uses the request origin. Keep the documentation independent of the preview port.
servers = api.get("servers", [])
if len(servers) == 1 and servers[0].get("description") == "Generated server url":
    servers[0]["url"] = "http://localhost:8085"

# A missing or malformed reference must be repairable from a valid application export.
reference = Path("docs/api/openapi.json")
try:
    previous = reference.read_bytes()
    old = json.loads(previous.decode("utf-8"))
    unchanged = json.dumps(old, sort_keys=True) == json.dumps(api, sort_keys=True)
except (FileNotFoundError, json.JSONDecodeError, UnicodeDecodeError):
    unchanged = False

# Reflection can reorder schema properties across JDKs without changing the API.
Path(out).write_bytes(previous if unchanged else json.dumps(
    api, ensure_ascii=False, separators=(",", ":"), allow_nan=False
).encode())
PY

pnpm --dir frontend exec openapi-typescript "$tmp/openapi.json" -o "$tmp/openapi.types.ts"
cp "$tmp/openapi.json" docs/api/openapi.json
cp "$tmp/openapi.json" skills/dati-ops/openapi.json
cp "$tmp/openapi.types.ts" frontend/src/api/openapi.types.ts
echo "Updated the OpenAPI reference, dati-ops snapshot and frontend types."
