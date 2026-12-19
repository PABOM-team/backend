#!/usr/bin/env python3
"""Generate and verify the local CSV export fixture using Docker Desktop and k6."""

import argparse
import base64
from collections import Counter
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
import hashlib
import hmac
import json
import os
from pathlib import Path
import random
import re
import subprocess
import tempfile
import time
from urllib.request import ProxyHandler, build_opener
import uuid

ROOT = Path(__file__).resolve().parents[1]
COMPOSE = [
    "docker", "--context", "desktop-linux", "compose", "-p", "pabom-perf",
    "--env-file", "/dev/null", "-f", "docker-compose.perf.yml", "--profile", "perf",
]
SEED = 20261219
SIZES = ("10", "50", "100", "filters", "checks")
EDGE_COUNTS = (0, 499, 500, 501, 1000)
KST = timezone(timedelta(hours=9))
START = datetime(2026, 9, 1, tzinfo=KST)
END = START + timedelta(days=62)
USER_PREFIX = "pabom-perf-csv-"
EVENT_PREFIX = "f0b00000-0000-4000-8000-"
LOGIN_PROVIDER = "KAKAO"
DEFAULT_TYPES = {"GENERAL", "EVAL"}
EXPORT_QUERY = """
SELECT e.event_uid, e.event_name, e.source, e.device_id, e.session_id, e.screen_id,
       e.props_json, e.occurred_at, e.received_at, e.platform, e.clock_skew,
       u.id AS export_user_id, u.account_type, u.test_cohort
FROM events e LEFT JOIN users u ON u.id = e.user_id AND u.status <> 'WITHDRAWN'
WHERE e.occurred_at >= {start} AND e.occurred_at < {end}
  AND (u.id IS NULL OR u.account_type IN ('GENERAL', 'EVAL'))
"""
GUARD = """
CREATE TEMPORARY TABLE perf_csv_guard (allowed INT NOT NULL CHECK (allowed = 1));
INSERT INTO perf_csv_guard
    SELECT IF(DATABASE() = 'pabom_perf' AND SUBSTRING_INDEX(CURRENT_USER(), '@', 1) = 'pabom_perf', 1, 0);
"""
DELETE_FIXTURE = f"""
DELETE FROM events WHERE event_uid LIKE '{EVENT_PREFIX}%';
DELETE FROM users WHERE provider = '{LOGIN_PROVIDER}' AND provider_id LIKE '{USER_PREFIX}%';
"""


@dataclass(frozen=True)
class User:
    key: str
    account_type: str
    cohort: str
    role: str = "USER"
    status: str = "ACTIVE"


@dataclass(frozen=True)
class Event:
    uid: str
    user: User | None
    occurred: datetime
    values: tuple


def literal(value):
    if value is None:
        return "NULL"
    if isinstance(value, datetime):
        utc = value.astimezone(timezone.utc)
        return f"'{utc:%Y-%m-%d %H:%M:%S.%f}'"
    if isinstance(value, int):
        return str(int(value))
    return f"CONVERT(X'{value.encode().hex()}' USING utf8mb4)"


def mysql(sql, headings=False):
    # Both the container environment and the SQL session must match the perf schema.
    command = (
        'test "$MYSQL_DATABASE" = pabom_perf && test "$MYSQL_USER" = pabom_perf && '
        'export MYSQL_PWD="$MYSQL_PASSWORD" && '
        'exec mysql --no-defaults --protocol=TCP -h 127.0.0.1 '
        '-u pabom_perf --database=pabom_perf --batch --raw'
    )
    if not headings:
        command += " --skip-column-names"
    result = subprocess.run(
        [*COMPOSE, "exec", "-T", "mysql", "sh", "-ec", command],
        cwd=ROOT, input=GUARD + sql, text=True, stdout=subprocess.PIPE, check=True,
    )
    return result.stdout


def make_event(index, user, occurred, kind, rng):
    uid = f"{EVENT_PREFIX}{index:012x}"
    code, name = kind
    if code == "EV-04":
        props = {"entry": "WELCOME"}
    elif code == "EV-08":
        props = {"due_count": rng.randint(1, 10), "overdue_count": rng.randint(0, 2),
                 "done_count": rng.randint(0, 5), "view_date": occurred.date().isoformat()}
    elif code == "EV-10":
        props = {"item_code": "FEEDING", "outcome": "ATE_ALL", "has_value": False,
                 "duration_ms": rng.randint(500, 20000)}
    else:
        props = {"item_code": "MEMO", "backdated": rng.choice([True, False]),
                 "duration_ms": rng.randint(500, 20000)}
    client = code in {"EV-04", "EV-08"}
    device = str(uuid.uuid5(uuid.NAMESPACE_URL, f"pabom-perf-device:{user.key if user else 'anon'}"))
    session = str(uuid.uuid5(uuid.NAMESPACE_URL, f"{device}:{occurred.date()}"))
    values = (
        uid, code, name, "CLIENT" if client else "SERVER", False,
        device if client else None, session if client else None,
        "SCR-H01" if code == "EV-08" else None,
        "1.0.0" if client else None, json.dumps(props, separators=(",", ":")),
        occurred, occurred + timedelta(milliseconds=rng.randint(10, 1500)) if client else occurred,
        rng.choice(["IOS", "ANDROID"]) if client else None, False,
    )
    return Event(uid, user, occurred, values)


def fixture(size):
    rng = random.Random(SEED)
    admin = User("admin", "TEAM", "PERF_ADMIN", role="ADMIN")
    registration = ("EV-04", "pet_registration_started")
    today = ("EV-08", "today_viewed")
    task = ("EV-10", "task_completed")
    record = ("EV-12", "record_created_manual")
    if size in {"filters", "checks"}:
        users = [
            User("general", "GENERAL", "PERF_FILTER_A"),
            User("eval", "EVAL", "PERF_FILTER_A"),
            User("team", "TEAM", "PERF_FILTER_A"),
            User("demo", "DEMO", "PERF_FILTER_B"),
            User("tester", "TESTER_NONKEEPER", "PERF_FILTER_B"),
            User("withdrawn", "GENERAL", "PERF_FILTER_A", status="WITHDRAWN"),
        ]
        rows = [(user, START) for user in [*users, None]]
        rows += [(users[0], START - timedelta(microseconds=1)), (users[0], END)]
        if size == "checks":
            for count in EDGE_COUNTS:
                edge = User(f"edge-{count}", "TEAM", f"PERF_EDGE_{count}")
                users.append(edge)
                rows.extend([(edge, START + timedelta(microseconds=123456))] * count)
        events = [make_event(i, user, occurred, today, rng) for i, (user, occurred) in enumerate(rows, 1)]
    else:
        users = [
            User(f"user-{i:03d}", "EVAL" if i % 5 == 0 else "GENERAL", "PERF_BASELINE")
            for i in range(1, int(size) + 1)
        ]
        events = []
        for user in users:
            for day in range(62):
                date = START + timedelta(days=day)
                for slot, kind in enumerate([today] * 2 + [task] * 5 + [record] * 3):
                    if day == 0 and slot == 0:
                        kind = registration
                    # Per-day ties are intentional. Other slots use distinct two-hour windows.
                    elapsed = 12 * 3600 * 1000 if slot == 1 else (
                        slot * 2 * 3600 * 1000 + rng.randrange(2 * 3600 * 1000)
                    )
                    occurred = date + timedelta(milliseconds=elapsed)
                    events.append(make_event(len(events) + 1, user, occurred, kind, rng))
    return [admin, *users], events


def seed(users, events, expected):
    sql = [
        "INSERT INTO perf_csv_guard SELECT GET_LOCK('pabom_perf.csv_fixture', 10);",
        "START TRANSACTION;",
        DELETE_FIXTURE,
    ]
    positions = {}
    for index, user in enumerate(users):
        provider_id = literal(USER_PREFIX + user.key)
        withdrawn_at = START if user.status == "WITHDRAWN" else None
        fields = (LOGIN_PROVIDER, user.status, START, START, user.role, user.account_type, user.cohort, withdrawn_at)
        provider, status, created, updated, role, account, cohort, withdrawn = map(literal, fields)
        sql.append(f"""
            INSERT INTO users (provider, provider_id, status, created_at, updated_at, role,
                               account_type, test_cohort, withdrawn_at)
            VALUES ({provider}, {provider_id}, {status}, {created}, {updated}, {role}, {account}, {cohort}, {withdrawn});
            SET @fixture_user_{index} = LAST_INSERT_ID();
        """)
        positions[user.key] = f"@fixture_user_{index}"

    for start in range(0, len(events), 500):
        tuples = []
        for event in events[start:start + 500]:
            user_id = "NULL" if event.user is None else positions[event.user.key]
            tuples.append("(" + ", ".join([user_id, *map(literal, event.values)]) + ")")
        sql.append("""
            INSERT INTO events (user_id, event_uid, event_code, event_name, source, is_new_user,
                                device_id, session_id, screen_id, app_version, props_json,
                                occurred_at, received_at, platform, clock_skew)
            VALUES
        """ + ",\n".join(tuples) + ";")
    sql.append("INSERT INTO perf_csv_guard SELECT IF(COUNT(*) = "
               f"{expected}, 1, 0) FROM ({export_query()}) AS export_rows;")
    sql.append("COMMIT;")
    mysql("\n".join(sql))


def export_query():
    return EXPORT_QUERY.format(start=literal(START), end=literal(END))


def explain(strategy, size):
    query = export_query()
    order = " ORDER BY e.occurred_at, e.id"
    statements = [query + order]
    if strategy in {"C", "D"}:
        total = int(mysql("SELECT COUNT(*) FROM (" + query + ") AS export_rows;"))
        offset = max(0, (total - 1) // size * size)
        if strategy == "C":
            statements = [query + order + f" LIMIT {size} OFFSET {start}" for start in sorted({0, offset})]
        else:
            keyset = query.replace("u.test_cohort", "u.test_cohort, e.id AS event_id")
            statements = [keyset + order + f" LIMIT {size}"]
            if offset:
                boundary = ("SELECT e.occurred_at, e.id " + query[query.index("FROM events"):]
                            + order + f" LIMIT 1 OFFSET {offset - 1};")
                timestamp, event_id = mysql(boundary).strip().split("\t")
                time_key = literal(datetime.fromisoformat(timestamp).replace(tzinfo=timezone.utc))
                statements.append(keyset + f" AND (e.occurred_at > {time_key} OR "
                                  f"(e.occurred_at = {time_key} AND e.id > {int(event_id)}))"
                                  + order + f" LIMIT {size}")
    print(mysql("SHOW INDEX FROM events; SHOW INDEX FROM users;", headings=True))
    for statement in statements:
        print(f"Strategy {strategy}\n{statement.strip()};")
        print(mysql("EXPLAIN ANALYZE " + statement + ";", headings=True))


def expected_rows(events, include_excluded=False, cohort=None, account=None):
    rows = []
    for event in events:
        if not START <= event.occurred < END:
            continue
        user = event.user
        if user and user.status == "WITHDRAWN":
            user = None
        if user and not include_excluded and user.account_type not in DEFAULT_TYPES:
            continue
        if cohort and (not user or user.cohort != cohort):
            continue
        if account and (not user or user.account_type != account):
            continue
        rows.append(event)
    return [event.uid for event in sorted(rows, key=lambda event: (event.occurred, event.uid))]


def local_access_token(user_id):
    # Sign only for the synthetic perf profile and use the claims accepted by ServiceTokenProvider.
    settings = (ROOT / "src/main/resources/application-perf.yml").read_text()
    key = re.search(r"(?m)^    secret: (perf-local-jwt-[\w-]+)$", settings)
    if not key:
        raise ValueError("perf JWT fixture key not found")
    now = int(time.time())

    def encode(value):
        return base64.urlsafe_b64encode(value).rstrip(b"=")

    header = {"alg": "HS256"}
    claims = {"iss": "pabom", "sub": user_id, "jti": str(uuid.uuid4()),
              "tokenType": "ACCESS", "iat": now, "exp": now + 300}
    message = b".".join(encode(json.dumps(part, separators=(",", ":")).encode()) for part in (header, claims))
    signature = hmac.digest(key[1].encode(), message, hashlib.sha256)
    return (message + b"." + encode(signature)).decode()


def capture_timers():
    opener = build_opener(ProxyHandler({}))
    with opener.open("http://127.0.0.1:19080/actuator/prometheus", timeout=5) as response:
        lines = response.read().decode().splitlines()
    timers = {
        "http_server_requests_seconds_count": 0.0,
        "http_server_requests_seconds_sum": 0.0,
        "hikaricp_connections_usage_seconds_count": 0.0,
        "hikaricp_connections_usage_seconds_sum": 0.0,
        "jvm_gc_pause_seconds_count": 0.0,
        "jvm_gc_pause_seconds_sum": 0.0,
    }
    for line in lines:
        name, _, values = line.partition("{")
        if name not in timers:
            continue
        labels, _, value = values.rpartition("}")
        if name.startswith("http_") and not (
            'uri="/api/v1/admin/exports/{type}"' in labels and 'status="200"' in labels and 'method="GET"' in labels
        ):
            continue
        timers[name] += float(value.split()[0])
    return timers


def verify(size, users, events, digest):
    ids = dict(
        row.split("\t") for row in mysql(f"""
            SELECT provider_id, id FROM users
            WHERE provider = '{LOGIN_PROVIDER}' AND provider_id LIKE '{USER_PREFIX}%' AND status = 'ACTIVE';
        """).splitlines()
    )
    cases = [{"name": "default", "query": "", "uids": expected_rows(events)}]
    filter_mode = size in {"filters", "checks"}
    if filter_mode:
        cases.extend([
            {"name": "includeExcluded", "query": "&includeExcluded=true",
             "uids": expected_rows(events, include_excluded=True)},
            {"name": "cohort", "query": "&cohort=PERF_FILTER_A",
             "uids": expected_rows(events, cohort="PERF_FILTER_A")},
            {"name": "combined", "query": "&includeExcluded=true&cohort=PERF_FILTER_A&accountType=TEAM",
             "uids": expected_rows(events, include_excluded=True, cohort="PERF_FILTER_A", account="TEAM")},
        ])
    if size == "checks":
        for count in EDGE_COUNTS:
            cohort = f"PERF_EDGE_{count}"
            cases.append({"name": f"boundary_{count}", "query": f"&includeExcluded=true&cohort={cohort}",
                          "uids": expected_rows(events, include_excluded=True, cohort=cohort)})
    fixture_user = next(user for user in users if user.role == "USER")
    env = {
        "PATH": os.defpath + ":/opt/homebrew/bin:/usr/local/bin",
        "K6_NO_USAGE_REPORT": "true",
        "PERF_ADMIN_TOKEN": local_access_token(ids[USER_PREFIX + "admin"]),
        "PERF_USER_TOKEN": local_access_token(ids[USER_PREFIX + fixture_user.key]),
        "PERF_CSV_DIGEST": "true" if digest else "false",
    }
    with tempfile.TemporaryDirectory(prefix="pabom-perf-csv-") as directory:
        path = Path(directory) / "manifest.json"
        path.write_text(json.dumps({
            "from": START.date().isoformat(), "to": (END - timedelta(days=1)).date().isoformat(),
            "cases": cases, "filters": filter_mode,
        }))
        env["PERF_CSV_MANIFEST"] = str(path)
        before = capture_timers() if not filter_mode else None
        subprocess.run(["k6", "run", "perf/csv-baseline.js"], cwd=ROOT, env=env, check=True)
        if before is not None:
            after = capture_timers()
            print("Actuator timer deltas (seconds for sum, completed observations for count):")
            for name, value in after.items():
                print(f"  {name}: {value - before[name]:.9g}")
            if after["http_server_requests_seconds_count"] - before["http_server_requests_seconds_count"] != 1:
                raise RuntimeError("Expected one completed successful CSV request in the Actuator window")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("seed").add_argument("size", choices=SIZES)
    verification = commands.add_parser("verify")
    verification.add_argument("size", choices=SIZES)
    verification.add_argument("--digest", action="store_true", help="Print CSV hashes for byte comparison")
    commands.add_parser("reset")
    plan = commands.add_parser("plan")
    plan.add_argument("--strategy", choices=("A", "B", "C", "D"), default="A")
    plan.add_argument("--size", type=int, default=500)
    args = parser.parse_args()

    if args.command == "reset":
        mysql("INSERT INTO perf_csv_guard SELECT GET_LOCK('pabom_perf.csv_fixture', 10);\n"
              "START TRANSACTION;" + DELETE_FIXTURE + "COMMIT;")
        print("pabom_perf CSV fixture cleared.")
        return
    if args.command == "plan":
        if args.size <= 0:
            parser.error("--size must be positive")
        explain(args.strategy, args.size)
        return

    users, events = fixture(args.size)
    if args.command == "verify":
        verify(args.size, users, events, args.digest)
        return
    expected = len(expected_rows(events))
    seed(users, events, expected)
    print(f"Seed {SEED}, inserted {len(users)} users and {len(events)} events, default export {expected}.")
    print("Event distribution:", dict(sorted(Counter(event.values[1] for event in events).items())))


if __name__ == "__main__":
    main()
