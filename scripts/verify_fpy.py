"""Check an explicitly selected isolated draft service, never a published release."""
import argparse
from decimal import Decimal, InvalidOperation
import json
import os
from urllib.parse import quote
from urllib.request import Request, urlopen


def data(response):
    return response.get("data") or {} if response.get("success") is True and not response.get("error") else {}


def matches(response, expected):
    payload = data(response)
    results = payload.get("execution", {}).get("results", [])
    if payload.get("metric", {}).get("code") != "fpy" or len(results) != 1:
        return False
    statement = results[0]
    columns = [column.lower() for column in statement.get("columns") or []]
    rows = statement.get("rows") or []
    required = ["metric_value"] if None in expected else ["line", "metric_value"]
    if (statement.get("success") is not True or statement.get("truncated") is not False
            or sorted(columns) != required or len(rows) != len(expected)
            or statement.get("returned_rows") != len(rows)):
        return False
    remaining = expected.copy()
    for row in rows:
        if len(row) != len(columns):
            return False
        record = dict(zip(columns, row))
        key = record.get("line")
        if key not in remaining:
            return False
        try:
            value = Decimal(str(record["metric_value"]))
            if not value.is_finite() or abs(value - Decimal(remaining.pop(key))) > Decimal("0.000001"):
                return False
        except InvalidOperation:
            return False
    return not remaining


def denied(response):
    return (response.get("success") is False and response.get("data") is None
            and (response.get("error") or {}).get("error_category") == "PERMISSION_DENIED")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--service-id", required=True)
    args = parser.parse_args()
    if not args.service_id.strip():
        parser.error("A draft service ID is required")
    base = args.base_url.rstrip("/")
    service = quote(args.service_id, safe="")

    def post(path, body, token=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        with urlopen(Request(base + path, json.dumps(body).encode(), headers), timeout=90) as response:
            return json.load(response, parse_float=Decimal)

    def login(user):
        return post("/v1/auth/login", {"type": "local", "name": user,
                                       "password": os.environ[f"FPY_{user.upper()}_PASSWORD"]})["token"]

    def tool(token, name, arguments):
        return post(f"/v1/mcp-services/{service}/tools/{name}/test", {"arguments": arguments}, token)

    def query(token, grouped=True, **filters):
        return tool(token, "QUERY_METRIC", {
            "metric": "fpy", "dimensions": ["line"] if grouped else [],
            "arguments": {"start_time": "2026-11-01 00:00:00", "end_time": "2026-12-01 00:00:00", **filters},
        })

    admin = login("admin")
    operator = login("operator")
    catalog = data(tool(admin, "SEARCH_SEMANTICS", {"keywords": ["一次通过率"]}))
    metric = data(tool(admin, "INSPECT_METRIC", {"metric": "fpy"})).get("metric", {})
    checks = {
        "alias": any(item.get("code") == "fpy" for item in catalog.get("metrics", [])),
        "definition": metric.get("code") == "fpy" and metric.get("time_field") == "inspect_time"
                      and metric.get("permission_dimension") == "line"
                      and "'FIRST'" in (metric.get("numerator_expression") or "")
                      and "'FIRST'" in (metric.get("denominator_expression") or ""),
        "overall": matches(query(admin, False), {None: "0.90"}),
        "by line": matches(query(admin), {"L1": "0.96", "L2": "0.84"}),
        "operator": matches(query(operator), {"L1": "0.96"}),
        "operator L2 denial": denied(query(operator, line=["L2"])),
    }
    for label, passed in checks.items():
        print("PASS" if passed else "FAIL", label)
    return int(not all(checks.values()))


if __name__ == "__main__":
    raise SystemExit(main())
