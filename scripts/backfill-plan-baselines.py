#!/usr/bin/env python3
"""Backfill missing WEIGHT baseline on published care_plan_version.phase_goals_json.

Uses the latest WEIGHT vital at or before published_at (方案时点基线).
Does not overwrite existing baseline.

Usage:
  python3 scripts/backfill-plan-baselines.py [people_id]
"""
from __future__ import annotations

import json
import subprocess
import sys

MYSQL = [
    "/usr/local/mysql/bin/mysql",
    "-uhealix",
    "-phealix",
    "healix",
    "--default-character-set=utf8mb4",
]


def mysql_query(sql: str) -> str:
    p = subprocess.run(MYSQL + ["-N", "-B", "-e", sql], capture_output=True, text=True)
    if p.returncode != 0:
        raise SystemExit(p.stderr or p.stdout or "mysql query failed")
    return p.stdout


def mysql_exec(sql: str) -> None:
    p = subprocess.run(MYSQL, input=sql.encode("utf-8"), capture_output=True)
    if p.returncode != 0:
        err = (p.stderr or p.stdout or b"").decode()
        raise SystemExit(err[-4000:] or "mysql exec failed")


def esc(s: str) -> str:
    return "'" + str(s).replace("\\", "\\\\").replace("'", "''") + "'"


def main() -> None:
    people_filter = sys.argv[1] if len(sys.argv) > 1 else None
    where = "v.is_deleted=0 AND v.phase_goals_json IS NOT NULL"
    if people_filter:
        where += (
            f" AND EXISTS (SELECT 1 FROM care_plan p WHERE p.id=v.plan_id "
            f"AND p.people_id={esc(people_filter)} AND p.is_deleted=0)"
        )

    rows = mysql_query(
        "SELECT v.id, v.plan_id, v.published_at, v.phase_goals_json "
        f"FROM care_plan_version v WHERE {where}"
    ).strip()
    if not rows:
        print("no versions")
        return

    updated = 0
    skipped = 0
    for line in rows.splitlines():
        parts = line.split("\t", 3)
        if len(parts) < 4:
            continue
        vid, plan_id, published_at, goals_raw = parts
        try:
            goals = json.loads(goals_raw)
        except json.JSONDecodeError:
            skipped += 1
            continue
        items = goals.get("items") or []
        changed = False
        for item in items:
            if not isinstance(item, dict):
                continue
            metric = str(item.get("metric") or item.get("goalCategory") or "").upper()
            if metric not in ("WEIGHT", "BMI"):
                continue
            existing = item.get("baseline")
            spec = item.get("metricSpec") if isinstance(item.get("metricSpec"), dict) else {}
            if existing is None and spec:
                existing = spec.get("baselineValue")
            if existing is not None:
                continue
            # 发布时点前最近体重
            people_id = mysql_query(
                f"SELECT people_id FROM care_plan WHERE id={esc(plan_id)} AND is_deleted=0 LIMIT 1"
            ).strip()
            if not people_id:
                continue
            vital = mysql_query(
                "SELECT value FROM vital_record "
                f"WHERE people_id={esc(people_id)} AND metric_type='WEIGHT' AND is_deleted=0 "
                f"AND recorded_at <= {esc(published_at)} "
                "ORDER BY recorded_at DESC LIMIT 1"
            ).strip()
            if not vital:
                item["valueStatus"] = "NEEDS_DATA"
                item["uiStatus"] = "NEEDS_BASELINE"
                changed = True
                continue
            baseline = round(float(vital), 1)
            item["baseline"] = baseline
            if not isinstance(item.get("metricSpec"), dict):
                item["metricSpec"] = {"kind": "SCALAR", "unit": "kg"}
            item["metricSpec"]["baselineValue"] = baseline
            item["metricSpec"]["baselineSource"] = "VITAL_AT_PUBLISH"
            if str(item.get("valueStatus") or "").upper() == "NEEDS_DATA":
                item["valueStatus"] = "OK"
            changed = True
        if not changed:
            skipped += 1
            continue
        payload = json.dumps(goals, ensure_ascii=False).replace("\\", "\\\\").replace("'", "''")
        mysql_exec(
            f"UPDATE care_plan_version SET phase_goals_json='{payload}' WHERE id={esc(vid)};"
        )
        # 同步 active plan 的草稿已删；若 current version 被读，到此即可
        updated += 1
        print(f"updated version {vid}")

    print(f"done updated={updated} skipped={skipped}")


if __name__ == "__main__":
    main()
