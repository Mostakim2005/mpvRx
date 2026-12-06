#!/usr/bin/env python3
"""Milestone diagnostic & smoke-test runner for mpvRx (Python 3 stdlib only).

Supports:
  python scripts/doctor.py            # Human PASS/WARN/FAIL table
  python scripts/doctor.py --json     # Deterministic JSON for AI agents
  python scripts/doctor.py --smoke    # Run validate-repo.py smoke check
  python scripts/doctor.py --report   # Save report to %USERPROFILE%/Downloads/
"""

from __future__ import annotations

import argparse
import datetime
import json
import pathlib
import shutil
import socket
import subprocess
import urllib.request
from typing import Any

# === CHANGE ONLY THIS CONFIG BLOCK FOR YOUR REPO ===
CONFIG: dict[str, Any] = {
    "app_name": "mpvRx",
    "required_binaries": ["python", "git", "gh"],
    "required_files": [
        "AGENTS.md",
        "CHANGELOG.md",
        "app/build.gradle.kts",
        "docs/PRODUCT.md",
        "docs/ARCHITECTURE.md",
        "docs/DECISIONS_AND_TRAPS.md",
        "docs/RUNBOOK.md",
        "scripts/validate-repo.py",
    ],
    "json_files": [],
    "ports": [],
    "health_urls": [],
    "smoke_cmd": ["python", "scripts/validate-repo.py"],
    "log_files": [],
}
# === END CONFIG BLOCK ===

ROOT = pathlib.Path(__file__).resolve().parent.parent


def add_check(checks: list[dict[str, Any]], name: str, status: str, detail: str, fix: str = "") -> None:
    checks.append({"name": name, "status": status, "detail": detail, "fix": fix})


def check_port(port: int, host: str = "127.0.0.1", timeout: float = 1.0) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.settimeout(timeout)
        return sock.connect_ex((host, port)) == 0


def check_http(url: str, timeout: float = 2.0) -> tuple[bool, str]:
    try:
        with urllib.request.urlopen(url, timeout=timeout) as resp:
            return (200 <= resp.status < 400, f"HTTP {resp.status}")
    except Exception as exc:
        return (False, str(exc))


def run_checks(run_smoke: bool) -> dict[str, Any]:
    checks: list[dict[str, Any]] = []

    for bin_name in CONFIG["required_binaries"]:
        found = shutil.which(bin_name)
        if found:
            add_check(checks, f"bin:{bin_name}", "pass", found)
        else:
            add_check(checks, f"bin:{bin_name}", "fail", "Not found on PATH", f"Install '{bin_name}' and ensure it is on PATH.")

    for rel in CONFIG["required_files"]:
        p = ROOT / rel
        add_check(
            checks,
            f"file:{rel}",
            "pass" if p.is_file() else "fail",
            "Present" if p.is_file() else "Missing",
            "" if p.is_file() else f"Restore or create {rel}",
        )

    for rel in CONFIG["json_files"]:
        p = ROOT / rel
        if not p.is_file():
            add_check(checks, f"json:{rel}", "warn", "File not found (skipped)")
            continue
        raw = p.read_bytes()
        if raw.startswith(b"\xef\xbb\xbf"):
            add_check(checks, f"json:{rel}", "fail", "UTF-8 BOM detected", f"Re-save {rel} as UTF-8 without BOM.")
            continue
        try:
            json.loads(raw.decode("utf-8"))
            add_check(checks, f"json:{rel}", "pass", "Valid UTF-8 no-BOM JSON")
        except Exception as exc:
            add_check(checks, f"json:{rel}", "fail", f"Invalid JSON: {exc}", f"Fix JSON syntax in {rel}.")

    for port in CONFIG["ports"]:
        up = check_port(int(port))
        add_check(
            checks,
            f"port:{port}",
            "pass" if up else "warn",
            "Listening on 127.0.0.1" if up else "Not listening",
            "" if up else "Start the service via .\\start.bat or ServerManager.",
        )

    for url in CONFIG["health_urls"]:
        ok, info = check_http(url)
        add_check(
            checks,
            f"health:{url}",
            "pass" if ok else "warn",
            info,
            "" if ok else f"Ensure service serving {url} is running.",
        )

    for rel in CONFIG["log_files"]:
        p = ROOT / rel
        if not p.is_file():
            add_check(checks, f"log:{rel}", "warn", "Log file not present yet")
            continue
        tail = p.read_text(encoding="utf-8", errors="replace").splitlines()[-5:]
        has_err = any("error" in ln.lower() or "traceback" in ln.lower() for ln in tail)
        add_check(
            checks,
            f"log:{rel}",
            "warn" if has_err else "pass",
            "Recent error in tail" if has_err else f"{len(tail)} tail lines clean",
            f"Inspect {rel}" if has_err else "",
        )

    if run_smoke and CONFIG["smoke_cmd"]:
        proc = subprocess.run(CONFIG["smoke_cmd"], cwd=str(ROOT), capture_output=True, text=True, check=False)
        add_check(
            checks,
            "smoke",
            "pass" if proc.returncode == 0 else "fail",
            (proc.stdout or proc.stderr).strip()[:200] or f"exit={proc.returncode}",
            "" if proc.returncode == 0 else "Run smoke command directly to inspect failure.",
        )

    statuses = {c["status"] for c in checks}
    overall = "fail" if "fail" in statuses else ("degraded" if "warn" in statuses else "ok")
    return {
        "app": CONFIG["app_name"],
        "status": overall,
        "timestamp": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "checks": checks,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=f"Diagnostic check for {CONFIG['app_name']}.")
    parser.add_argument("--json", action="store_true", help="Emit machine-readable JSON")
    parser.add_argument("--smoke", action="store_true", help="Run configured smoke command")
    parser.add_argument("--report", action="store_true", help="Write Markdown diagnostic report to Downloads")
    args = parser.parse_args()

    result = run_checks(args.smoke)

    if args.report:
        dl = pathlib.Path.home() / "Downloads"
        dl.mkdir(parents=True, exist_ok=True)
        report_path = dl / f"{CONFIG['app_name']} - Diagnostic Report.md"
        lines = [
            f"# {CONFIG['app_name']} - Diagnostic Report",
            f"- **Status:** `{result['status']}`",
            f"- **Timestamp:** `{result['timestamp']}`",
            "",
            "| Check | Status | Detail | Fix |",
            "| :--- | :--- | :--- | :--- |",
        ]
        for c in result["checks"]:
            lines.append(f"| `{c['name']}` | `{c['status'].upper()}` | {c['detail']} | {c['fix']} |")
        report_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        if not args.json:
            print(f"Saved diagnostic report: {report_path}")

    if args.json:
        print(json.dumps(result, indent=2))
    else:
        print(f"{result['app']} Doctor: {result['status'].upper()}")
        for c in result["checks"]:
            line = f"  [{c['status'].upper():4}] {c['name']}: {c['detail']}"
            if c["fix"]:
                line += f" -> Fix: {c['fix']}"
            print(line)

    return 1 if result["status"] == "fail" else 0


if __name__ == "__main__":
    raise SystemExit(main())
