#!/usr/bin/env python3
"""Run and resume the local Events CSV comparison."""

import argparse
import csv
import fcntl
import hashlib
import importlib.util
import json
import math
import os
from pathlib import Path
import shutil
import signal
import statistics
import subprocess
import sys
import tempfile
import time
from datetime import datetime, timezone
from urllib.parse import urlencode
from urllib.request import ProxyHandler, build_opener

sys.dont_write_bytecode = True
SPEC = importlib.util.spec_from_file_location("csv_baseline", Path(__file__).with_name("csv-baseline.py"))
baseline = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = baseline
SPEC.loader.exec_module(baseline)

ROOT = baseline.ROOT
RUNS = ROOT / "build/perf/runs"
ACTUATOR = "http://127.0.0.1:19080/actuator"
PROMETHEUS = "http://127.0.0.1:19090"
SCRIPTS = ("csv-benchmark.py", "csv-baseline.py", "csv-baseline.js", "run-app.sh")
ORDERS = ("ABD", "BDA", "DAB", "DBA", "BAD", "ADB")
METRICS = (
    "download_ms", "ttfb_ms", "receiving_ms", "server_http_ms", "hikari_usage_ms",
    "hikari_returns", "gc_count", "gc_pause_ms",
)


def create_plan(smoke):
    sizes = (10,) if smoke else (10, 50, 100)
    rounds = 1 if smoke else 5
    blocks = []
    for scale, users in enumerate(sizes):
        for round_index in range(rounds):
            for strategy in ORDERS[(scale * rounds + round_index) % len(ORDERS)]:
                blocks.append({
                    "id": f"{len(blocks) + 1:02d}-{users}-r{round_index + 1}-{strategy}",
                    "users": users, "rows": users * 620, "round": round_index + 1, "strategy": strategy,
                })
    return {"smoke": smoke, "warmups": 1 if smoke else 10, "interval_ms": 5000,
            "fetch_batch_size": 500, "seed": baseline.SEED, "blocks": blocks}


def read_url(url, timeout=5):
    with build_opener(ProxyHandler({})).open(url, timeout=timeout) as response:
        return response.read().decode()


def write_json(path, data):
    with tempfile.NamedTemporaryFile(mode="w", dir=path.parent) as stream:
        json.dump(data, stream, indent=2, allow_nan=False)
        stream.write("\n")
        stream.flush()
        os.link(stream.name, path)


def read_json(path):
    return json.loads(path.read_text())


def new_version(directory, prefix):
    directory.mkdir(parents=True, exist_ok=True)
    number = 1
    while (path := directory / f"{prefix}-{number:03d}").exists():
        number += 1
    path.mkdir()
    return path


def digest(path):
    sha = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            sha.update(chunk)
    return sha.hexdigest()


def scripts_digest():
    return {script: digest(ROOT / "perf" / script) for script in SCRIPTS}


def fingerprint():
    rows = baseline.mysql("""
        SELECT SHA2(JSON_ARRAY(id, provider, provider_id, status, role, account_type, test_cohort), 256)
        FROM users ORDER BY id;
        SELECT SHA2(JSON_ARRAY(id, user_id, event_uid, event_code, event_name, source, is_new_user,
                    device_id, session_id, screen_id, app_version, props_json,
                    occurred_at, received_at, platform, clock_skew), 256)
        FROM events ORDER BY id;
    """)
    return hashlib.sha256(rows.encode()).hexdigest()


def prepare_fixture(run, block):
    size = str(block["users"])
    users, events = baseline.fixture(size)
    expected = baseline.expected_rows(events)
    if len(expected) != block["rows"]:
        raise RuntimeError(f"Unexpected fixture size {len(expected)}")
    marker = run / f"dataset-{size}.json"
    if marker.exists():
        if read_json(marker)["fingerprint"] != fingerprint():
            raise RuntimeError(f"pabom_perf dataset {size} changed. Resume requires the same seeded dataset.")
    else:
        baseline.seed(users, events, len(expected))
        write_json(marker, {"users": int(size), "rows": len(expected), "fingerprint": fingerprint()})
        print(f"Seeded {len(expected)} rows for DAU {size}", flush=True)
    admin_id = baseline.mysql(f"""
        SELECT id FROM users
        WHERE provider = '{baseline.LOGIN_PROVIDER}' AND provider_id = '{baseline.USER_PREFIX}admin'
          AND role = 'ADMIN' AND status = 'ACTIVE';
    """).strip()
    if not admin_id.isdecimal():
        raise RuntimeError("Expected exactly one perf administrator")
    return expected, admin_id


def stop_process(process, timeout):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


def wait_for_app(process, log, strategy, size):
    deadline = time.monotonic() + 90
    expected_size = -2147483648 if strategy == "A" else size
    selection = f"Perf Events CSV strategy={strategy} size={expected_size} diagnostics=false"
    while time.monotonic() < deadline and process.poll() is None:
        try:
            ready = json.loads(read_url(f"{ACTUATOR}/health", timeout=1))["status"] == "UP"
        except OSError:
            ready = False
        if ready and selection in log.read_text():
            metrics = read_url(f"{ACTUATOR}/prometheus")
            if not any(line.startswith("hikaricp_connections_max{") and float(line.split()[-1]) == 5
                       for line in metrics.splitlines()):
                raise RuntimeError("HikariCP maximum pool size is not 5")
            return
        time.sleep(1)
    raise RuntimeError(f"JVM did not start with {selection}. See {log}")


def start_app(run, attempt, block, size):
    env = dict(os.environ, PERF_CSV_BENCHMARK="true", PERF_CSV_DIAGNOSTICS="false",
               PERF_APP_JAR=str(run / "app.jar"))
    log = attempt / "jvm.log"
    with log.open("x") as stream:
        return subprocess.Popen(["./perf/run-app.sh", block["strategy"], str(size)], cwd=ROOT, env=env,
                                stdout=stream, stderr=subprocess.STDOUT, start_new_session=True)


def collect_samples(attempt):
    samples = []
    path = attempt / "k6-console.log"
    if path.exists():
        for line in path.read_text().splitlines():
            _, marker, payload = line.partition("CSV_SAMPLE ")
            if marker:
                try:
                    samples.append(json.loads(payload))
                except json.JSONDecodeError:
                    # Preserve an interrupted line in the original console log.
                    continue
    for phase in ("warmup", "measurement"):
        with (attempt / f"{phase}.jsonl").open("x") as stream:
            for sample in samples:
                if sample["phase"] == phase:
                    stream.write(json.dumps(sample, allow_nan=False) + "\n")
    return samples


def prometheus_samples(samples):
    first, last = samples[0], samples[-1]
    start = first["started_at_ms"]
    end = last["finished_at_ms"]
    elapsed = end - start + 1
    process_start = last["before"]["process_start_time_seconds"]
    result = {"start_ms": start, "end_ms": end, "measurement_start_ms": last["started_at_ms"],
              "process_start_time_seconds": process_start, "series": {}}
    for name in ("process_start_time_seconds", "jvm_memory_used_bytes", "process_cpu_usage"):
        labels = 'job="pabom-perf"'
        if name == "jvm_memory_used_bytes":
            labels += ',area="heap"'
        query = urlencode({"query": f"{name}{{{labels}}}[{elapsed}ms]", "time": end / 1000})
        data = json.loads(read_url(f"{PROMETHEUS}/api/v1/query?{query}"))
        if data["status"] != "success":
            raise RuntimeError(f"Prometheus query failed for {name}")
        result["series"][name] = data["data"]["result"]
    process_timestamps = {timestamp for series in result["series"]["process_start_time_seconds"]
                          for timestamp, value in series["values"] if float(value) == process_start}
    for name in ("jvm_memory_used_bytes", "process_cpu_usage"):
        observed = {}
        for series in result["series"][name]:
            series["values"] = [[timestamp, value] for timestamp, value in series["values"]
                                if timestamp in process_timestamps]
            for timestamp, value in series["values"]:
                if last["started_at_ms"] <= timestamp * 1000 <= end and math.isfinite(float(value)):
                    observed[timestamp] = observed.get(timestamp, 0) + float(value)
        result[f"{name}_measurement_samples"] = len(observed)
        result[f"{name}_measurement_max"] = max(observed.values(), default=None)
    return result


def run_block(run, plan, block, uids, admin_id, previous_hash):
    attempt = new_version(run / "blocks" / block["id"], "attempt")
    print(f"{block['id']} {attempt.name}", flush=True)
    manifest = attempt / "fixture.json"
    write_json(manifest, {
        "from": baseline.START.date().isoformat(),
        "to": (baseline.END - baseline.timedelta(days=1)).date().isoformat(),
        "cases": [{"name": "default", "query": "", "uids": uids}],
        "measurement": {"warmups": plan["warmups"], "intervalMs": plan["interval_ms"]},
    })
    app = start_app(run, attempt, block, plan["fetch_batch_size"])
    try:
        wait_for_app(app, attempt / "jvm.log", block["strategy"], plan["fetch_batch_size"])
        env = {"PATH": os.environ["PATH"], "K6_NO_USAGE_REPORT": "true",
               "PERF_CSV_MANIFEST": str(manifest), "PERF_ADMIN_TOKEN": baseline.local_access_token(admin_id)}
        try:
            with (attempt / "k6.log").open("x") as log:
                process = subprocess.Popen(
                    ["k6", "run", "--log-format=raw", "--console-output", str(attempt / "k6-console.log"),
                     "perf/csv-baseline.js"],
                    cwd=ROOT, env=env, stdout=log, stderr=subprocess.STDOUT, start_new_session=True,
                )
                try:
                    exit_code = process.wait(timeout=210)
                finally:
                    stop_process(process, timeout=5)
        finally:
            samples = collect_samples(attempt)
        phases = ["warmup"] * plan["warmups"] + ["measurement"]
        hashes = {sample["csv_sha256"] for sample in samples}
        if (exit_code or [sample["phase"] for sample in samples] != phases or len(hashes) != 1
                or (previous_hash is not None and hashes != {previous_hash})
                or not all(sample["csv_valid"] and sample["measurement_valid"] and not sample["http_failed"]
                           for sample in samples)):
            raise RuntimeError(f"Incomplete or inconsistent CSV measurement. See {attempt}")
        # Wait for the last eligible scrape to reach Prometheus before recording observations.
        time.sleep(1)
        try:
            observations = prometheus_samples(samples)
        except (OSError, ValueError, KeyError, RuntimeError) as error:
            observations = {"unavailable": str(error)}
        write_json(attempt / "prometheus.json", observations)
    finally:
        stop_process(app, timeout=35)
    result = {**block, **samples[-1], "attempt": attempt.name,
              "prometheus": {k: v for k, v in observations.items() if k != "series"}}
    # Publish completion atomically. An interrupted attempt is retained but never counted.
    pending = attempt / "result.pending.json"
    write_json(pending, result)
    pending.rename(attempt / "result.json")
    return result


def completed_results(run, plan):
    results = {}
    for block in plan["blocks"]:
        markers = list((run / "blocks" / block["id"]).glob("attempt-*/result.json"))
        if len(markers) > 1:
            raise RuntimeError(f"Multiple completed attempts for {block['id']}")
        if markers:
            results[block["id"]] = read_json(markers[0])
    return results


def report(run, plan):
    results = list(completed_results(run, plan).values())
    destination = new_version(run / "reports", "report")
    attempts = {}
    for block in plan["blocks"]:
        observed = attempts.setdefault((block["rows"], block["strategy"]), [])
        for path in (run / "blocks" / block["id"]).glob("attempt-*/measurement.jsonl"):
            observed.extend(json.loads(line) for line in path.read_text().splitlines())
    markdown = [
        "# Events CSV 측정 요약",
        "",
        f"완료 본 측정 {len(results)} / {len(plan['blocks'])}",
        "",
        "시간 단위는 ms이며 표준편차는 표본 표준편차다. 요청 1건에는 표준편차를 계산하지 않는다.",
        "실패율과 정합성은 재개 전 실패를 포함한, HTTP 응답이 기록된 본 측정 시도 기준이다.",
        "",
        "| 행 수 | 방식 | 완료 횟수 | 기록된 시도 | HTTP 실패율 | 정합성 | 완료본 Hikari 반환 수 2 초과 |",
        "| ---: | :--- | ---: | ---: | ---: | ---: | ---: |",
    ]
    rows = []
    for (size, strategy), observed in sorted(attempts.items()):
        selected = [r for r in results if r["rows"] == size and r["strategy"] == strategy]
        if not observed:
            continue
        n = len(selected)
        errors = sum(r["http_failed"] for r in observed) / len(observed)
        valid = sum(r["csv_valid"] for r in observed) / len(observed)
        shared_pool = sum(r["hikari_returns"] > 2 for r in selected)
        markdown.append(f"| {size} | {strategy} | {n} | {len(observed)} | {errors:.2%} | {valid:.2%} | {shared_pool} |")
        for metric in METRICS:
            values = [r[metric] for r in selected]
            rows.append({"rows": size, "strategy": strategy, "samples": n, "metric": metric,
                         "mean": statistics.mean(values) if n else None,
                         "median": statistics.median(values) if n else None,
                         "min": min(values, default=None), "max": max(values, default=None),
                         "stdev": statistics.stdev(values) if n > 1 else None,
                         "attempted": len(observed), "http_failure_rate": errors, "csv_valid_rate": valid,
                         "hikari_extra_return_samples": shared_pool})
    markdown.extend([
        "", "| 행 수 | 방식 | 지표 | 평균 | 중앙값 | 최솟값 | 최댓값 | 표준편차 |",
        "| ---: | :--- | :--- | ---: | ---: | ---: | ---: | ---: |",
    ])
    for item in rows:
        values = [f"{item[key]:.3f}" if item[key] is not None else "—"
                  for key in ("mean", "median", "min", "max", "stdev")]
        markdown.append(f"| {item['rows']} | {item['strategy']} | {item['metric']} | " + " | ".join(values) + " |")
    write_json(destination / "measurements.json", results)
    attempted = sum(map(len, attempts.values()))
    rejected = sum(r["http_failed"] or not r["csv_valid"] or not r["measurement_valid"]
                   for observed in attempts.values() for r in observed)
    markdown[4:4] = [f"기록된 본 측정 시도 {attempted}, 실패 또는 검증 탈락 {rejected}.",
                     "중단된 시도와 원본 로그는 각 블록의 attempt 디렉터리에 보존된다."]
    with (destination / "summary.csv").open("x", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]) if rows else
                                ["rows", "strategy", "samples", "metric", "mean", "median", "min", "max",
                                 "stdev", "attempted", "http_failure_rate", "csv_valid_rate", "hikari_extra_return_samples"])
        writer.writeheader()
        writer.writerows(rows)
    (destination / "summary.md").write_text("\n".join(markdown) + "\n")
    print(f"Results: {destination}", flush=True)


def ensure_ports_free():
    probe = subprocess.run(["/usr/sbin/lsof", "-nP", "-iTCP:18080", "-iTCP:19080", "-sTCP:LISTEN"],
                           capture_output=True, text=True, check=False)
    if probe.returncode not in (0, 1) or probe.stdout:
        raise RuntimeError("Ports 18080 and 19080 must be free before starting the benchmark")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--resume", type=Path, help="Continue a run without overwriting its attempts")
    mode.add_argument("--summarize", type=Path, help="Create a new report from existing attempts")
    mode.add_argument("--smoke", action="store_true", help="DAU 10, one warmup and one measurement per mode")
    parser.add_argument("--print-plan", action="store_true", help="Only print the execution plan")
    args = parser.parse_args()
    existing = args.resume or args.summarize
    plan = read_json(existing / "run.json") if existing else create_plan(args.smoke)
    if args.print_plan:
        print(json.dumps(plan, indent=2))
        return
    RUNS.mkdir(parents=True, exist_ok=True)
    with (RUNS / ".benchmark.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise RuntimeError("Another perf benchmark is already using the local stack") from None
        if args.summarize:
            report(args.summarize.resolve(), plan)
            return
        if args.resume:
            run = args.resume.resolve()
            if plan["scripts_sha256"] != scripts_digest() or plan["jar_sha256"] != digest(run / "app.jar"):
                raise RuntimeError("Benchmark scripts or the archived JAR changed since this run started")
        else:
            ensure_ports_free()
            subprocess.run(["./gradlew", "bootJar", "--no-daemon"], cwd=ROOT, check=True)
            label = "smoke" if args.smoke else "events"
            stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
            run = Path(tempfile.mkdtemp(prefix=f"{label}-{stamp}-", dir=RUNS))
            shutil.copyfile(ROOT / "build/libs/app.jar", run / "app.jar")
            plan.update(scripts_sha256=scripts_digest(), jar_sha256=digest(run / "app.jar"))
            write_json(run / "run.json", plan)
        print(f"Run: {run}", flush=True)
        completed = completed_results(run, plan)
        pending = [block for block in plan["blocks"] if block["id"] not in completed]
        try:
            if pending:
                ensure_ports_free()
                subprocess.run([*baseline.COMPOSE, "up", "-d", "--wait"], cwd=ROOT, check=True)
            previous_size = None
            for block in pending:
                if block["users"] != previous_size:
                    uids, admin_id = prepare_fixture(run, block)
                    previous_size = block["users"]
                previous_hash = next((r["csv_sha256"] for r in completed.values() if r["rows"] == block["rows"]), None)
                completed[block["id"]] = run_block(run, plan, block, uids, admin_id, previous_hash)
        finally:
            report(run, plan)


def interrupt(_signum, _frame):
    raise KeyboardInterrupt


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    try:
        main()
    except KeyboardInterrupt:
        raise SystemExit(130)
    except (RuntimeError, OSError, subprocess.SubprocessError) as error:
        raise SystemExit(str(error)) from None
