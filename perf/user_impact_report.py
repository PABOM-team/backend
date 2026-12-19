"""Aggregate persisted user-impact attempts and paired request windows."""

import csv
import json
import math
import re
import statistics

GAUGES = {
    "hikari_active": "hikaricp_connections_active",
    "hikari_idle": "hikaricp_connections_idle",
    "hikari_pending": "hikaricp_connections_pending",
    "heap_mib": "jvm_memory_used_bytes",
    "process_cpu_pct": "process_cpu_usage",
}
COUNTERS = {
    "hikari_acquire": "hikaricp_connections_acquire_seconds",
    "hikari_usage": "hikaricp_connections_usage_seconds",
    "gc_pause": "jvm_gc_pause_seconds",
}
PROCESS_START = "process_start_time_seconds"
METRICS = [PROCESS_START, *GAUGES.values(),
           *(name + suffix for name in COUNTERS.values() for suffix in ("_count", "_sum")),
           "hikaricp_connections_timeout_total"]


def json_lines(path):
    return [json.loads(line) for line in path.read_text().splitlines()] if path.exists() else []


def mean(values):
    return statistics.mean(values) if values else None


def stats(values):
    ordered = sorted(values)
    count = len(ordered)
    return {
        "latency_n": count, "avg_ms": mean(ordered), "median_ms": statistics.median(ordered) if count else None,
        "p95_ms": ordered[math.ceil(count * 0.95) - 1] if count >= 100 else None,
        "p99_ms": ordered[math.ceil(count * 0.99) - 1] if count >= 500 else None,
        "max_ms": max(ordered, default=None),
    }


def summarize_requests(requests, missed=0):
    sent = len(requests)
    failures = sum(r["status"] != 200 for r in requests)
    invalid = sum(r["status"] == 200 and not r["valid"] for r in requests)
    delays = [r["start_delay_ms"] for r in requests if r.get("start_delay_ms") is not None]
    return {"planned": sent + missed if missed is not None else None, "requests": sent, "missed": missed,
            "late_starts": sum(delay > 0 for delay in delays) if len(delays) == sent else None,
            "max_start_delay_ms": max(delays, default=None), "http_failures": failures,
            "failure_pct": 100 * failures / sent if sent else None,
            "invalid_200": invalid, "valid": sent - failures - invalid,
            **stats([r["duration_ms"] for r in requests if r["status"] == 200])}


def window_groups(requests, windows, adjacent):
    groups = {"all": requests, "before": [], "overlap": [], "after": []}
    for row in requests:
        start, end = row["start_ms"], row["end_ms"]
        if any(start < right and end > left for left, right in windows):
            groups["overlap"].append(row)
        elif any(left - adjacent <= end <= left for left, _ in windows):
            groups["before"].append(row)
        elif any(right <= start < right + adjacent for _, right in windows):
            groups["after"].append(row)
    return groups


def raw_points(series):
    return {round(timestamp * 1000): float(value) for timestamp, value in series["values"]
            if math.isfinite(float(value))}


def gauge_summary(points):
    return {"samples": len(points), "mean": mean(points), "max": max(points, default=None)}


def mysql_gauges(path, start, end):
    cpu, memory = [], []
    factors = {"B": 1 / 1048576, "kB": 1000 / 1048576, "MB": 1000000 / 1048576,
               "GB": 1000000000 / 1048576, "KiB": 1 / 1024, "MiB": 1, "GiB": 1024}
    for row in json_lines(path):
        if not start <= row["at_ms"] <= end:
            continue
        cpu_match = re.fullmatch(r"(\d+(?:\.\d+)?)%", row.get("CPUPerc", ""))
        mem_match = re.match(r"(\d+(?:\.\d+)?)([A-Za-z]+) / ", row.get("MemUsage", ""))
        if cpu_match:
            cpu.append(float(cpu_match[1]))
        if mem_match and mem_match[2] in factors:
            memory.append(float(mem_match[1]) * factors[mem_match[2]])
    return {"mysql_cpu_pct": gauge_summary(cpu), "mysql_memory_mib": gauge_summary(memory)}


def resources(attempt, schedule):
    data = json.loads((attempt / "prometheus.json").read_text())
    series = {}
    for metric in data["series"]:
        labels = metric["metric"]
        name = labels["__name__"]
        if name == "jvm_memory_used_bytes" and labels.get("area") != "heap":
            continue
        series.setdefault(name, []).append(raw_points(metric))
    start, end = schedule["measurement_start_ms"], schedule["measurement_end_ms"]
    process = {timestamp: value for item in series.get(PROCESS_START, []) for timestamp, value in item.items()
               if start <= timestamp <= end}
    # Each block has one JVM. Reject mixed JVM scrapes and preserve missing series.
    timestamps = sorted(process) if len(set(process.values())) == 1 else []

    def counter_delta(metric):
        points = series.get(metric, [])
        if len(timestamps) < 2 or not points:
            return None
        deltas = []
        first, last = timestamps[0], timestamps[-1]
        for item in points:
            observed = [item[t] for t in timestamps if t in item]
            if first not in item or last not in item or any(b < a for a, b in zip(observed, observed[1:])):
                return None
            deltas.append(item[last] - item[first])
        return sum(deltas)

    result = {"scrapes": len(timestamps), "first_scrape_ms": min(timestamps, default=None),
              "last_scrape_ms": max(timestamps, default=None), "unavailable": data.get("unavailable")}
    for key, name in GAUGES.items():
        points = series.get(name, [])
        scale = {"heap_mib": 1 / 1048576, "process_cpu_pct": 100}.get(key, 1)
        values = [sum(p[t] for p in points) * scale for t in timestamps
                  if points and all(t in p for p in points)]
        result[key] = gauge_summary(values)
    for key, name in COUNTERS.items():
        count, seconds = counter_delta(name + "_count"), counter_delta(name + "_sum")
        result[key] = {"count": count, "total_ms": seconds * 1000 if seconds is not None else None,
                       "avg_ms": seconds * 1000 / count if count and seconds is not None else None}
    result["hikari_timeouts"] = counter_delta("hikaricp_connections_timeout_total")
    result.update(mysql_gauges(attempt / "mysql-stats.jsonl", start, end))
    return result


def cell(value):
    if value is None:
        return "—"
    return f"{value:.3f}" if isinstance(value, float) else str(value)


def table(headers, rows):
    return ["| " + " | ".join(headers) + " |", "| " + " | ".join(["---"] * len(headers)) + " |",
            *["| " + " | ".join(map(cell, row)) + " |" for row in rows], ""]


def gather(run, plan):
    blocks = []
    for block in plan["blocks"]:
        directory = run / "blocks" / block["id"]
        completed = sorted(directory.glob("attempt-*/result.json"))
        if not completed:
            continue
        result = json.loads(completed[-1].read_text())
        attempt = completed[-1].parent
        samples = json_lines(attempt / "samples.jsonl")
        result.update(
            raw_attempt=str(attempt.relative_to(run)),
            users=[s for s in samples if s["kind"] == "user" and s["phase"] == "measurement"],
            missed=[s for s in samples if s["kind"] == "missed" and s["phase"] == "measurement"],
            warmup=summarize_requests([s for s in samples if s["kind"] == "user" and s["phase"] == "warmup"],
                                      sum(s["kind"] == "missed" and s["phase"] == "warmup" for s in samples)),
            csv=[s for s in samples if s["kind"] == "csv"],
            csv_missed=[s for s in samples if s["kind"] == "csv_missed"],
            vu_assignments=[s for s in samples if s["kind"] == "vu"],
            access_checks=[s for s in samples if s["kind"] == "access"],
            resources=resources(attempt, result),
        )
        blocks.append(result)
    return blocks


def summarize(plan, blocks):
    export_offsets = {block["round"]: [
        [r["start_ms"] - block["measurement_start_ms"], r["end_ms"] - block["measurement_start_ms"]]
        for r in block["csv"]
    ] for block in blocks if block["arm"] == "export"}
    apis = ("all", "pets", "pet", "records", "today")
    data = {}
    rows = []

    def add(scope, label, arm, phase, api, requests, missed):
        kind = (scope, label, arm, phase, api)
        data[kind] = summarize_requests(requests, missed)
        rows.append(dict(zip(("scope", "block", "arm", "window", "api"), kind), **data[kind]))

    for block in blocks:
        offsets = export_offsets.get(block["round"], [])
        anchor = block["measurement_start_ms"]
        block["csv_window_offsets_ms"] = offsets
        windows = [(anchor + left, anchor + right) for left, right in offsets]
        block["windows"] = window_groups(block.pop("users"), windows, plan["adjacent_window_ms"])

    for arm in ("baseline", "export"):
        selected = [b for b in blocks if b["arm"] == arm]
        for phase in ("all", "before", "overlap", "after"):
            for api in apis:
                def matching(items):
                    return [r for r in items if api == "all" or r["api"] == api]

                group, skips = [], 0
                for block in selected:
                    requests = matching(block["windows"][phase])
                    missed = len(matching(block["missed"])) if phase == "all" else None
                    group.extend(requests)
                    skips += missed or 0
                    add("block", block["id"], arm, phase, api, requests, missed)
                add("pooled", "", arm, phase, api, group, skips if phase == "all" else None)
    return data, rows


def resource_lines(blocks):
    rows = []
    for b in blocks:
        r = b["resources"]
        metrics = [r[key] for key in GAUGES]
        rows.append([b["id"], r["scrapes"], *(
            f"{cell(g['mean'])} / {cell(g['max'])} (n={g['samples']})" for g in metrics),
            r["hikari_timeouts"], r["hikari_acquire"]["count"], r["hikari_acquire"]["avg_ms"],
            r["hikari_usage"]["count"], r["hikari_usage"]["avg_ms"], r["hikari_usage"]["total_ms"],
            r["gc_pause"]["count"], r["gc_pause"]["total_ms"]])
    return table(["블록", "Scrape", "Active", "Idle", "Pending", "Heap MiB", "CPU %", "풀 타임아웃",
                  "획득 수", "획득 평균 ms", "반환 수", "사용 평균 ms", "사용 합계 ms", "GC 수", "GC Pause ms"], rows)


def markdown(plan, blocks, data, csv_requests, failed):
    valid_hashes = sorted({r["sha256"] for r in csv_requests if r["valid"]})
    overall = [b["resources"]["hikari_pending"]["max"] for b in blocks
               if b["resources"]["hikari_pending"]["max"] is not None]
    lines = ["# 운영 CSV 내보내기와 일반 사용자 API", "",
             f"{'스모크 검증' if plan['smoke'] else '비교 실험'} · 완료 {len(blocks)}/{len(plan['blocks'])}블록. "
             f"{plan['vus']} VU는 가상 동시 부하 조건이다.", ""]
    if failed:
        lines += ["## 실패한 시도", ""]
        lines += table(["시도 경로", "오류"], [[row["raw_attempt"], row["error"]] for row in failed])
    lines += ["## 일반 사용자 API", "",
             "단위는 ms 및 %. 지연 통계는 HTTP 200 표본 기준이며 정합성 오류와 HTTP 실패를 별도 집계한다.", ""]
    headings = ["조건", "구간", "API", "예정", "전송", "미전송", "늦은 시작", "HTTP 실패", "지연 n",
                "평균", "중앙값", "p95", "p99", "최대", "HTTP 실패율 %", "정합성 오류(200)"]
    lines += table(headings, [[arm, phase, api, *[r[key] for key in (
        "planned", "requests", "missed", "late_starts", "http_failures", "latency_n", "avg_ms", "median_ms",
        "p95_ms", "p99_ms", "max_ms", "failure_pct", "invalid_200")]]
        for (scope, _, arm, phase, api), r in data.items() if scope == "pooled"])
    pairs = {(b["round"], b["arm"]): b for b in blocks}
    pair_rows = []
    for number in sorted({b["round"] for b in blocks}):
        left, right = (pairs.get((number, arm)) for arm in ("baseline", "export"))
        if not left or not right:
            continue
        for phase in ("all", "before", "overlap", "after"):
            a, b = (data["block", block["id"], block["arm"], phase, "all"] for block in (left, right))
            delta = b["avg_ms"] - a["avg_ms"] if None not in (a["avg_ms"], b["avg_ms"]) else None
            pair_rows.append([number, phase, a["requests"], b["requests"], a["avg_ms"], b["avg_ms"], delta])
    lines += ["## 라운드별 짝 비교", ""]
    lines += table(["라운드", "구간", "기준 n", "CSV n", "기준 평균 ms", "CSV 평균 ms", "차이 ms"], pair_rows)
    lines += ["### 블록별 요청과 지연", ""]
    lines += table(["블록", "구간", "예정", "전송", "미전송", "HTTP 실패", "늦은 시작", "최대 시작 지연 ms",
                    "평균 ms", "p95 ms", "p99 ms", "정합성 오류(200)"],
                   [[b["id"], phase, *[summary[key] for key in (
                       "planned", "requests", "missed", "http_failures", "late_starts", "max_start_delay_ms",
                       "avg_ms", "p95_ms", "p99_ms", "invalid_200")]]
                    for b in blocks for phase, summary in (
                        ("워밍업", b["warmup"]), ("측정", data["block", b["id"], b["arm"], "all", "all"]))])
    variance = []
    for arm in ("baseline", "export"):
        for phase in ("all", "overlap"):
            means = [r["avg_ms"] for (scope, _, condition, window, api), r in data.items()
                     if (scope, condition, window, api) == ("block", arm, phase, "all") and r["avg_ms"] is not None]
            variance.append([arm, phase, len(means), min(means, default=None), max(means, default=None),
                             statistics.stdev(means) if len(means) > 1 else None])
    lines += table(["조건", "구간", "블록 수", "최소 평균 ms", "최대 평균 ms", "평균의 표준편차 ms"], variance)
    csv_summary = summarize_requests(csv_requests, sum(len(b["csv_missed"]) for b in blocks))
    lines += ["## 운영자 CSV", "",
              f"예정 {csv_summary['planned']}건 · 전송 {csv_summary['requests']}건 · "
              f"미전송 {csv_summary['missed']}건 · 늦은 시작 {cell(csv_summary['late_starts'])}건 · "
              f"HTTP 실패 {csv_summary['http_failures']}건 · "
              f"정합성 통과 {sum(r['valid'] for r in csv_requests)}건 · 검증 통과 SHA-256 종류 {len(valid_hashes)}개.", ""]
    if len(valid_hashes) > 1:
        lines += ["검증을 통과한 CSV 사이에서 SHA-256 불일치가 관측됐다.", ""]
    lines += table(["블록", "회차", "시작 epoch ms", "종료 epoch ms", "다운로드 ms", "TTFB ms", "HTTP",
                    "정합성", "SHA-256"],
                   [[r["block"], r["index"] + 1, r["start_ms"], r["end_ms"], r["duration_ms"], r["ttfb_ms"],
                     r["status"], r["valid"], r["sha256"]] for r in csv_requests])
    lines += ["## 서버와 DB", "", "게이지 표기는 평균 / 관측 최대 및 표본 수다.", ""]
    lines += resource_lines(blocks)
    if overall:
        pending = "Pending이 1 이상인 표본이 있었다." if max(overall) > 0 else "수집된 Pending 표본은 모두 0이었다."
    else:
        pending = "Pending 표본을 수집하지 못했다."
    lines += [pending, ""]
    lines += table(["블록", "MySQL CPU % 평균/최대", "MySQL 메모리 MiB 평균/최대"],
                   [[b["id"], *[f"{cell(g['mean'])} / {cell(g['max'])} (n={g['samples']})" for g in (
                       b["resources"]["mysql_cpu_pct"], b["resources"]["mysql_memory_mib"])]] for b in blocks])
    comparison = []
    for key, reading in [
        *((key, "mean") for key in (*GAUGES, "mysql_cpu_pct", "mysql_memory_mib")),
        ("hikari_acquire", "avg_ms"), ("hikari_usage", "avg_ms"),
        ("gc_pause", "count"), ("gc_pause", "total_ms"),
    ]:
        groups = [[b["resources"][key][reading] for b in blocks
                   if b["arm"] == arm and b["resources"][key][reading] is not None] for arm in ("baseline", "export")]
        left, right = map(mean, groups)
        comparison.append([f"{key} {reading}", len(groups[0]), len(groups[1]), left, right,
                           right - left if None not in (left, right) else None])
    lines += table(["지표", "기준 블록 수", "CSV 블록 수", "기준 블록 평균", "CSV 블록 평균", "차이"], comparison)
    lines += ["## 해석 범위", "",
              "- 기준군의 CSV 구간은 같은 라운드 실험군의 실제 시작·종료 상대 시각을 사용한다. "
              "짝이 없으면 기준군의 직전·중첩·직후 표본은 비어 있다.",
              "- 직전은 CSV 시작 1초 이내에 종료한 요청, 직후는 CSV 종료 1초 이내에 시작한 요청이다. "
              "시간상 중첩을 우선하며 구간 경계의 시각 해상도는 1ms다.",
              "- p95는 HTTP 200 표본 100건 이상, p99는 500건 이상일 때 최근접 순위로 계산한다. "
              "희소 구간에서는 표본 수와 평균·중앙값·최대를 함께 본다.",
              "- CPU·Heap·Pending은 1초 주기 Prometheus 표본을 사용한다. 짧은 CSV 구간의 순간 최대와 "
              "샘플 사이의 연결 대기는 관측 범위 밖이다. MySQL은 수집된 Docker stats 시점만 집계한다.",
              "- GC와 Hikari 누적값의 차이는 측정 구간 안 첫·마지막 scrape를 기준으로 한다. "
              "카운터 양끝 관측이 없으면 값은 비워 둔다. Hikari 연결 획득·사용 시간은 풀 전체 값이다.",
              "- 사용자 지연은 k6 HTTP 전송·대기·수신 시간이다. 중첩 판정의 시작·종료에는 클라이언트 연결 대기도 포함될 수 있다.",
              "- 늦은 시작은 예정 시각을 1ms 이상 넘겨 전송한 요청이다. 미전송은 만료된 슬롯이며 HTTP 실패율의 분모에서 빠진다.",
              "- 표의 대시는 누락 또는 산출 기준 미충족이다. 측정은 합성 조회 데이터와 로컬 호스트에서 수행하며 "
              "클라이언트와 서버가 CPU를 공유한다. 세 라운드의 방향과 편차는 조건부 판단의 근거다.",
              "- 전체 구조의 유지 여부는 실제 비교 결과와 서비스 지연 기준을 함께 검토한다. "
              "스모크 결과는 자동화 검증에만 사용한다.", ""]
    return "\n".join(lines)


def report(run, plan):
    blocks = gather(run, plan)
    failed = [{**json.loads(path.read_text()), "raw_attempt": str(path.parent.relative_to(run))}
              for path in sorted(run.glob("blocks/*/attempt-*/failure.json"))]
    data, rows = summarize(plan, blocks)
    csv_requests = [{**r, "block": b["id"]} for b in blocks for r in b["csv"]]
    version = 1
    while (target := run / "reports" / f"report-{version:03d}").exists():
        version += 1
    target.mkdir(parents=True)
    # Persist each user's request once, with window membership and a pointer to the raw attempt.
    for b in blocks:
        windows = b.pop("windows")
        b["users"] = windows["all"]
        b["window_slots"] = {key: [[r["vu"], r["slot"]] for r in values]
                             for key, values in windows.items() if key != "all"}
    measurement = {"plan": plan, "completed_blocks": blocks, "failed_attempts": failed, "user_summaries": rows,
                   "csv_summary": summarize_requests(csv_requests, sum(len(b["csv_missed"]) for b in blocks)),
                   "csv_ttfb": stats([r["ttfb_ms"] for r in csv_requests if r["status"] == 200]),
                   "csv_distinct_valid_hashes": sorted({r["sha256"] for r in csv_requests if r["valid"]})}
    (target / "measurements.json").write_text(json.dumps(measurement, indent=2, allow_nan=False) + "\n")
    with (target / "summary.csv").open("w", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)
    (target / "summary.md").write_text(markdown(plan, blocks, data, csv_requests, failed))
    print(f"Report: {target}", flush=True)
