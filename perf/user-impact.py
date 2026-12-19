#!/usr/bin/env python3
"""Run the local user API impact experiment with the existing 62,000 Events."""

import argparse
import fcntl
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time
from datetime import datetime, timezone
from urllib.parse import urlencode

sys.dont_write_bytecode = True
from user_impact_report import METRICS, report

PERF = Path(__file__).resolve().parent
SPEC = importlib.util.spec_from_file_location("csv_benchmark", PERF / "csv-benchmark.py")
common = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(common)
baseline = common.baseline
SCRIPTS = ("user-impact.py", "user-impact.js", "user-impact-fixture.sql", "user_impact_report.py",
           "csv-baseline.py", "csv-benchmark.py", "run-app.sh")
ANSI_CONTROL = re.compile(r"\x1b\[[0-?]*[ -/]*[@-~]")


def create_plan(smoke):
    arms = ("baseline", "export") if smoke else ("baseline", "export", "export", "baseline", "baseline", "export")
    vus = 10
    warmup, measurement = (4, 10) if smoke else (30, 120)
    offsets = [4000] if smoke else [20000, 45000, 70000, 95000]
    return {
        "experiment": "user-impact-v1", "smoke": smoke, "strategy": "A", "events": 62000,
        "vus": vus, "warmup_s": warmup, "measurement_s": measurement, "user_interval_ms": 1000,
        "api_cycle": ["pets", "today", "pet", "today", "records", "pet", "today", "pets", "pet", "today"],
        "csv_offsets_ms": offsets, "csv_min_start_gap_ms": 25000, "adjacent_window_ms": 1000,
        "planned_user_requests_per_block": vus * measurement,
        "planned_user_requests": vus * measurement * len(arms),
        "planned_csv_requests": len(offsets) * arms.count("export"),
        "blocks": [{"id": f"{i + 1:02d}-{arm}", "round": i // 2 + 1, "arm": arm} for i, arm in enumerate(arms)],
    }


def source_digests():
    return {name: common.digest(PERF / name) for name in SCRIPTS}


def fixture(run):
    export_rows = baseline.mysql(f"""
        SELECT COUNT(*) FROM events;
        SELECT event_uid FROM ({baseline.export_query().replace('SELECT e.event_uid,', 'SELECT e.id, e.event_uid,', 1)})
            AS export_rows ORDER BY occurred_at, id;
    """).splitlines()
    _, events = baseline.fixture("100")
    if export_rows != ["62000", *baseline.expected_rows(events)]:
        raise RuntimeError("The existing 62,000 Events fixture or its CSV order does not match the expected seed")
    admin = baseline.mysql(f"""
        SELECT id FROM users WHERE provider = 'KAKAO' AND provider_id = '{baseline.USER_PREFIX}admin'
            AND role = 'ADMIN' AND status = 'ACTIVE';
    """).strip()
    if not admin.isdecimal():
        raise RuntimeError("The original perf administrator is missing")
    marker = run / "dataset.json"
    if not marker.exists():
        baseline.mysql((PERF / "user-impact-fixture.sql").read_text())

    selector = "provider = 'KAKAO' AND provider_id LIKE 'pabom-perf-impact-v1-%'"
    rows = baseline.mysql(f"""
        SELECT JSON_ARRAY(u.id, u.status, u.role, u.account_type,
            (SELECT JSON_ARRAYAGG(JSON_ARRAY(p.id, p.name, p.species_id, p.life_stage_id,
                        p.created_at, p.updated_at, p.status, p.deleted_at, p.photo_file_id))
             FROM pets p WHERE p.user_id = u.id),
            (SELECT JSON_ARRAYAGG(JSON_ARRAY(r.id, r.pet_id, r.active, r.care_item_id, r.interval_days,
                        r.start_date, r.next_due_at, r.updated_at, r.guideline_version_id))
             FROM routines r JOIN pets p ON p.id = r.pet_id WHERE p.user_id = u.id),
            (SELECT JSON_ARRAYAGG(JSON_ARRAY(c.id, c.pet_id, c.routine_id, c.occurred_at,
                        c.deleted_at, c.care_item_id, c.record_type, c.updated_at, c.value_num, c.photo_file_id))
             FROM care_records c WHERE c.user_id = u.id))
        FROM users u WHERE {selector} ORDER BY provider_id;
    """)
    users = []
    fingerprint_rows = []
    for row in map(json.loads, rows.splitlines()):
        user, status, role, account, pets, routines, records = row
        if ((status, role, account) != ("ACTIVE", "USER", "GENERAL") or
                (len(pets or []), len(routines or []), len(records or [])) != (5, 5, 120)):
            raise RuntimeError("Unexpected state of the separate user fixture")
        pets.sort(key=lambda pet: (pet[4], pet[0]), reverse=True)
        routines.sort()
        records.sort(key=lambda record: (record[3], record[0]), reverse=True)
        fingerprint_rows.append(row)
        users.append({"id": user, "pets": [pet[0] for pet in pets],
                      "routines": {str(routine[1]): routine[0] for routine in routines},
                      "records": [record[0] for record in records[:20]]})
    if len(users) != 10:
        raise RuntimeError("Expected ten separate general users")
    state = {"events": 62000, "user_ids": [user["id"] for user in users], "admin_id": int(admin),
             "seed_sha256": common.fingerprint(),
             "user_fixture_sha256": hashlib.sha256(json.dumps(fingerprint_rows).encode()).hexdigest()}
    if marker.exists():
        if common.read_json(marker) != state:
            raise RuntimeError("The existing Events or user fixture changed since this run started")
    else:
        common.write_json(marker, state)
    return {"users": users, "admin_id": admin, "event_uids": export_rows[1:],
            "from": baseline.START.date().isoformat(),
            "to": (baseline.END - baseline.timedelta(days=1)).date().isoformat()}


def prometheus(start, end):
    names = "|".join(METRICS)
    selector = f'{{job="pabom-perf",__name__=~"{names}"}}[{end - start + 1}ms]'
    query = urlencode({"query": selector, "time": end / 1000})
    try:
        data = json.loads(common.read_url(f"{common.PROMETHEUS}/api/v1/query?{query}", timeout=15))
        if data["status"] != "success" or data["data"]["resultType"] != "matrix":
            raise RuntimeError("Prometheus did not return a raw sample matrix")
        return {"start_ms": start, "end_ms": end, "series": data["data"]["result"]}
    except (OSError, KeyError, ValueError, RuntimeError) as error:
        return {"start_ms": start, "end_ms": end, "series": [], "unavailable": str(error)}


def collect_mysql_stats(attempt):
    with (attempt / "mysql-stats.log").open("x") as errors:
        stats = subprocess.Popen(["docker", "--context", "desktop-linux", "stats", "--format", "{{json .}}",
                                  "pabom-perf-mysql"], cwd=common.ROOT, stdout=subprocess.PIPE,
                                 stderr=errors, text=True, start_new_session=True)

    def capture():
        with stats.stdout, (attempt / "mysql-stats.jsonl").open("x", buffering=1) as stream:
            for line in stats.stdout:
                cleaned = ANSI_CONTROL.sub("", line).strip()
                try:
                    data = json.loads(cleaned)
                except json.JSONDecodeError:
                    continue
                stream.write(json.dumps({"at_ms": time.time_ns() // 1_000_000, **data}) + "\n")

    reader = threading.Thread(target=capture, daemon=True)
    reader.start()
    return stats, reader


def run_k6(attempt, plan, block, data):
    manifest = {k: v for k, v in data.items() if k != "admin_id"}
    manifest_path = attempt / "fixture.json"
    common.write_json(manifest_path, {**manifest, "plan": plan, "admin": block["arm"] == "export"})
    tokens = {"users": [baseline.local_access_token(str(user["id"])) for user in data["users"]]}
    if block["arm"] == "export":
        tokens["admin"] = baseline.local_access_token(data["admin_id"])
    env = {"PATH": os.environ["PATH"], "K6_NO_USAGE_REPORT": "true",
           "PERF_IMPACT_MANIFEST": str(manifest_path), "PERF_IMPACT_TOKENS": json.dumps(tokens)}
    raw = attempt / "k6-console.log"
    with (attempt / "k6.log").open("x") as log:
        process = subprocess.Popen(
            ["k6", "run", "--log-format=raw", "--console-output", str(raw), "perf/user-impact.js"],
            cwd=common.ROOT, env=env, stdout=log, stderr=subprocess.STDOUT, start_new_session=True,
        )
        try:
            return process.wait(timeout=plan["warmup_s"] + plan["measurement_s"] + 75)
        finally:
            common.stop_process(process, timeout=5)


def collect_samples(attempt):
    raw = attempt / "k6-console.log"
    samples = []
    with (attempt / "samples.jsonl").open("x") as stream:
        if raw.exists():
            for line in raw.read_text().splitlines():
                try:
                    sample = json.loads(line)
                except json.JSONDecodeError:
                    continue
                samples.append(sample)
                stream.write(line + "\n")
    return samples


def validate_k6(plan, block, samples, schedule, exit_code):
    if exit_code:
        raise RuntimeError(f"k6 exited with status {exit_code}")
    if schedule is None:
        raise RuntimeError("Invalid k6 schedule record")
    bindings = [s for s in samples if s["kind"] == "vu"]
    users = sorted(s["index"] for s in bindings if s["scenario"] == "users")
    if users != list(range(plan["vus"])):
        raise RuntimeError(f"Invalid user account assignments: {users}")
    exporters = [s["index"] for s in bindings if s["scenario"] == "export"]
    expected_exporters = [None] if block["arm"] == "export" else []
    if (exporters != expected_exporters or len(bindings) != len(users) + len(exporters)
            or len({s["vu_id"] for s in bindings}) != len(bindings)):
        raise RuntimeError("Invalid k6 scenario or VU assignments")

    interval = plan["user_interval_ms"]
    cycle = plan["api_cycle"]
    for phase, duration in (("warmup", plan["warmup_s"]), ("measurement", plan["measurement_s"])):
        slots = {index: [] for index in users}
        for s in samples:
            if s["kind"] in ("user", "missed") and s["phase"] == phase:
                slots.setdefault(s["vu"], []).append((s["slot"], s["api"], s["planned_offset_ms"]))
        if set(slots) != set(users):
            raise RuntimeError(f"Unexpected account in {phase} user request slots")
        for index, actual in slots.items():
            stagger = index * interval // plan["vus"]
            expected = [(slot, cycle[(slot + index) % len(cycle)], offset)
                        for slot, offset in enumerate(range(stagger, duration * 1000, interval))]
            if actual != expected:
                raise RuntimeError(f"Invalid {phase} user request slots or API order for account {index}")
    csv_slots = [(s["index"], s["planned_offset_ms"]) for s in samples if s["kind"] in ("csv", "csv_missed")]
    expected_csv = list(enumerate(plan["csv_offsets_ms"])) if block["arm"] == "export" else []
    if csv_slots != expected_csv:
        raise RuntimeError("Invalid CSV request slots")
    if plan["smoke"] and any(s["kind"] == "csv_missed" or
                             (s["kind"] in ("user", "csv") and not s["valid"]) for s in samples):
        raise RuntimeError("Smoke response validation failed or a required CSV request was not sent")


def run_block(run, plan, block, data):
    attempt = common.new_version(run / "blocks" / block["id"], "attempt")
    print(f"{block['id']} {attempt.name}", flush=True)
    app = common.start_app(run, attempt, {"strategy": "A"}, 500)
    try:
        common.wait_for_app(app, attempt / "jvm.log", "A", 500)
        stats, reader = collect_mysql_stats(attempt)
        try:
            started = time.time_ns() // 1_000_000
            try:
                exit_code = run_k6(attempt, plan, block, data)
            finally:
                ended = time.time_ns() // 1_000_000
                samples = collect_samples(attempt)
                schedules = [s for s in samples if s["kind"] == "schedule"]
                schedule = schedules[0] if len(schedules) == 1 else None
                # Failed runs without a schedule still retain the observed k6 time window.
                if schedule and schedule["measurement_start_ms"] < ended:
                    start = schedule["measurement_start_ms"]
                    end = min(schedule["measurement_end_ms"], ended)
                    window = "measurement"
                else:
                    start, end, window = started, ended, "k6"
                # Capture the final eligible scrape before terminating the JVM.
                time.sleep(2)
                observations = prometheus(start, end)
                common.write_json(attempt / "prometheus.json", {"window": window, **observations})
            validate_k6(plan, block, samples, schedule, exit_code)
        finally:
            common.stop_process(stats, timeout=5)
            reader.join(timeout=5)
    except (RuntimeError, OSError, subprocess.SubprocessError) as error:
        common.write_json(attempt / "failure.json", {**block, "attempt": attempt.name, "error": str(error)})
        raise RuntimeError(f"{error}. See {attempt}") from error
    finally:
        common.stop_process(app, timeout=35)
    common.write_json(attempt / "result.json", {**block, "attempt": attempt.name, **schedule})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--smoke", action="store_true", help="Run one short block per arm against the existing Events")
    modes.add_argument("--resume", type=Path)
    modes.add_argument("--summarize", type=Path)
    parser.add_argument("--print-plan", action="store_true")
    args = parser.parse_args()
    existing = args.resume or args.summarize
    if existing:
        run = existing.resolve()
        plan = common.read_json(run / "run.json")
        if plan.get("experiment") != "user-impact-v1":
            raise RuntimeError("Expected a user-impact run directory")
    else:
        plan = create_plan(args.smoke)
    print(json.dumps(plan, indent=2), flush=True)
    if args.print_plan:
        return
    common.RUNS.mkdir(parents=True, exist_ok=True)
    with (common.RUNS / ".benchmark.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise RuntimeError("Another perf benchmark is already using the local stack") from None
        if args.summarize:
            report(run, plan)
            return
        if args.resume:
            if plan["scripts_sha256"] != source_digests() or plan["jar_sha256"] != common.digest(run / "app.jar"):
                raise RuntimeError("The scripts or archived JAR differ from the original run")
        else:
            common.ensure_ports_free()
            subprocess.run(["./gradlew", "bootJar", "--no-daemon"], cwd=common.ROOT, check=True)
            stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
            label = "impact-smoke" if args.smoke else "impact"
            run = Path(tempfile.mkdtemp(prefix=f"{label}-{stamp}-", dir=common.RUNS))
            shutil.copyfile(common.ROOT / "build/libs/app.jar", run / "app.jar")
            plan.update(scripts_sha256=source_digests(), jar_sha256=common.digest(run / "app.jar"))
            common.write_json(run / "run.json", plan)
        print(f"Run: {run}", flush=True)
        try:
            pending = [block for block in plan["blocks"]
                       if not list((run / "blocks" / block["id"]).glob("attempt-*/result.json"))]
            if pending:
                common.ensure_ports_free()
                subprocess.run([*baseline.COMPOSE, "up", "-d", "--wait", "--no-recreate"], cwd=common.ROOT, check=True)
                data = fixture(run)
                for block in pending:
                    run_block(run, plan, block, data)
        finally:
            report(run, plan)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, common.interrupt)
    try:
        main()
    except KeyboardInterrupt:
        raise SystemExit(130) from None
    except (RuntimeError, OSError, ValueError, subprocess.SubprocessError) as error:
        raise SystemExit(str(error)) from None
