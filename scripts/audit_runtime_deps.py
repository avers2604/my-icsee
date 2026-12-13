#!/usr/bin/env python3
"""CI-only known-vulnerability check of resolved public Maven coordinates."""
import json
import re
import sys
import urllib.request
from pathlib import Path

API = "https://api.osv.dev/v1/querybatch"
COORD = re.compile(r"[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+~-]+")


def read_inventory(text):
    rows = sorted(set(line.strip() for line in text.splitlines() if line.strip()))
    if not 1 <= len(rows) <= 1000 or any(not COORD.fullmatch(row) for row in rows):
        raise ValueError("Invalid or empty resolved Maven inventory")
    return rows


def query_batch(rows):
    queries = []
    for row in rows:
        group, artifact, version = row.split(":")
        queries.append({"package": {"ecosystem": "Maven", "name": group + ":" + artifact}, "version": version})
    request = urllib.request.Request(API, data=json.dumps({"queries": queries}).encode(), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as response:
        raw = response.read(2 * 1024 * 1024 + 1)
    if len(raw) > 2 * 1024 * 1024:
        raise ValueError("OSV response too large")
    return json.loads(raw)


def findings(rows, fetch=query_batch):
    result = []
    for start in range(0, len(rows), 100):
        batch = rows[start:start + 100]
        items = fetch(batch)["results"]
        if not isinstance(items, list) or len(items) != len(batch):
            raise ValueError("Incomplete OSV response")
        for row, item in zip(batch, items):
            if not isinstance(item, dict) or item.get("next_page_token") or item.get("error"):
                raise ValueError("Incomplete or invalid OSV result")
            vulns = item.get("vulns", [])
            if not isinstance(vulns, list):
                raise ValueError("Invalid OSV vulnerability list")
            for vuln in vulns:
                vid = vuln["id"]
                if not isinstance(vid, str) or not re.fullmatch(r"[A-Za-z0-9_.:-]{1,160}", vid):
                    raise ValueError("Invalid OSV advisory ID")
                result.append((row, vid))
    return sorted(set(result))


def main():
    if len(sys.argv) != 2:
        return 2
    try:
        rows = read_inventory(Path(sys.argv[1]).read_text(encoding="utf-8"))
        hits = findings(rows)
    except (OSError, ValueError, KeyError, TypeError) as error:
        print(f"Dependency audit incomplete: {type(error).__name__}", file=sys.stderr)
        return 2
    print(f"OSV checked {len(rows)} resolved Maven coordinates; {len(hits)} advisory matches.")
    for row, vid in hits:
        print(f"{row} | {vid}")
    return 1 if hits else 0


if __name__ == "__main__":
    sys.exit(main())
