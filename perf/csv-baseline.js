import { check, sleep } from 'k6';
import { sha256 } from 'k6/crypto';
import exec from 'k6/execution';
import http from 'k6/http';
import { Trend } from 'k6/metrics';

const fixture = JSON.parse(open(__ENV.PERF_CSV_MANIFEST));
const base = 'http://127.0.0.1:18080/api/v1/admin/exports/events';
const filename = `pabom_events_${fixture.from}_${fixture.to}.csv`;
const header = 'event_uid,event_name,source,user_key,device_id,session_id,screen_id,'
    + 'props_json,occurred_at_kst,received_at_kst,account_type,cohort,platform,clock_skew';

const download = new Trend('csv_download_ms', true);
const ttfb = new Trend('csv_ttfb_ms', true);
const receiving = new Trend('csv_receiving_ms', true);

export const options = {
    scenarios: {
        verification: { executor: 'shared-iterations', vus: 1, iterations: 1, maxDuration: '3m' },
    },
    thresholds: { checks: ['rate==1'], http_req_failed: ['rate==0'] },
};

function request(query, token, expected, name) {
    return http.get(`${base}?from=${fixture.from}&to=${fixture.to}${query}`, {
        headers: token ? { Authorization: `Bearer ${token}`, 'Accept-Encoding': 'identity' } : {},
        redirects: 0,
        responseCallback: http.expectedStatuses(expected),
        tags: { name },
    });
}

function validateRows(lines, expected) {
    if (lines.length !== expected.length + 2 || lines[lines.length - 1] !== '') {
        return false;
    }
    let previousTime = -Infinity;
    for (let index = 0; index < expected.length; index++) {
        // Fixtures have no embedded line breaks. JSON fields can contain quoted commas.
        const fields = lines[index + 1].split(/,(?=(?:[^"]*"[^"]*")*[^"]*$)/);
        const timestamp = fields[8];
        const time = Date.parse(timestamp);
        if (fields.length !== 14 || fields[0] !== expected[index] ||
            !timestamp.endsWith('+09:00') || !Number.isFinite(time) || time < previousTime) {
            return false;
        }
        previousTime = time;
    }
    return true;
}

function validate(response, test, body) {
    const lines = body.split('\r\n');
    const byteLength = encodeURIComponent(body).replace(/%[\dA-F]{2}/g, 'x').length;
    return check(response, {
        [`${test.name}: HTTP 200`]: r => r.status === 200,
        [`${test.name}: UTF-8 CSV and BOM`]: r =>
            /^text\/csv\s*;\s*charset=utf-8$/i.test(r.headers['Content-Type'] || '') &&
            lines[0] === `\uFEFF${header}`,
        [`${test.name}: attachment and byte length`]: r =>
            r.headers['Content-Disposition'] === `attachment; filename=${filename}` &&
            Number(r.headers['Content-Length']) === byteLength,
        [`${test.name}: ${test.uids.length} rows sorted by time and event ID`]: () =>
            validateRows(lines, test.uids),
    });
}

function snapshot() {
    const response = http.get('http://127.0.0.1:19080/actuator/prometheus', { timeout: '5s', redirects: 0 });
    if (response.status !== 200) {
        throw new Error(`Actuator responded with HTTP ${response.status}`);
    }
    const values = {
        process_start_time_seconds: null,
        http_server_requests_seconds_count: 0,
        http_server_requests_seconds_sum: 0,
        hikaricp_connections_usage_seconds_count: null,
        hikaricp_connections_usage_seconds_sum: null,
        jvm_gc_pause_seconds_count: 0,
        jvm_gc_pause_seconds_sum: 0,
    };
    for (const line of response.body.split('\n')) {
        const sample = /^([\w:]+)(\{.*\})?\s+(\S+)$/.exec(line);
        if (!sample || !Object.hasOwn(values, sample[1])) {
            continue;
        }
        const [, name, labels = '', raw] = sample;
        if (name.startsWith('http_') && !['uri="/api/v1/admin/exports/{type}"', 'status="200"', 'method="GET"']
            .every(label => labels.includes(label))) {
            continue;
        }
        values[name] = (values[name] ?? 0) + Number(raw);
    }
    if (Object.values(values).some(value => !Number.isFinite(value))) {
        throw new Error('Actuator returned missing or invalid measurement counters');
    }
    return values;
}

function snapshotAfter(response, before) {
    const deadline = Date.now() + 1000;
    let after = snapshot();
    // The response is flushed before Spring finishes the server observation.
    while (response.status === 200 && after.process_start_time_seconds === before.process_start_time_seconds &&
        after.http_server_requests_seconds_count === before.http_server_requests_seconds_count &&
        Date.now() < deadline) {
        sleep(0.025);
        after = snapshot();
    }
    return after;
}

function measure() {
    const { warmups, intervalMs } = fixture.measurement;
    const test = fixture.cases[0];
    let nextStart = 0;
    for (let index = 0; index <= warmups; index++) {
        const wait = nextStart - Date.now();
        if (wait > 0) {
            sleep(wait / 1000);
        }
        const before = snapshot();
        const startedAt = Date.now();
        const response = request(test.query, __ENV.PERF_ADMIN_TOKEN, 200, 'csv_measurement');
        const finishedAt = Date.now();
        nextStart = startedAt + intervalMs;
        let after = null;
        let telemetryError = null;
        try {
            after = snapshotAfter(response, before);
        } catch (error) {
            telemetryError = error.message;
        }
        const body = response.body || '';
        const csvValid = validate(response, test, body);
        const deltas = after ? Object.fromEntries(Object.keys(before).filter(key => key !== 'process_start_time_seconds')
            .map(key => [key, after[key] - before[key]])) : {};
        const validWindow = after !== null && before.process_start_time_seconds === after.process_start_time_seconds &&
            deltas.http_server_requests_seconds_count === 1 &&
            deltas.hikaricp_connections_usage_seconds_count >= 2 &&
            Object.values(deltas).every(value => Number.isFinite(value) && value >= 0);
        console.log('CSV_SAMPLE ' + JSON.stringify({
            phase: index < warmups ? 'warmup' : 'measurement',
            request: index + 1,
            started_at_ms: startedAt,
            finished_at_ms: finishedAt,
            status: response.status,
            http_failed: response.status !== 200,
            csv_valid: csvValid,
            measurement_valid: validWindow,
            csv_sha256: csvValid ? sha256(body, 'hex') : null,
            download_ms: response.timings.duration,
            ttfb_ms: response.timings.waiting,
            receiving_ms: response.timings.receiving,
            server_http_ms: after ? deltas.http_server_requests_seconds_sum * 1000 : null,
            hikari_usage_ms: after ? deltas.hikaricp_connections_usage_seconds_sum * 1000 : null,
            hikari_returns: deltas.hikaricp_connections_usage_seconds_count ?? null,
            gc_count: deltas.jvm_gc_pause_seconds_count ?? null,
            gc_pause_ms: after ? deltas.jvm_gc_pause_seconds_sum * 1000 : null,
            telemetry_error: telemetryError,
            before,
            after,
        }));
        if (!csvValid || !validWindow) {
            exec.test.abort('CSV or measurement validation failed');
        }
    }
}

export default function () {
    if (fixture.measurement) {
        measure();
        return;
    }
    if (fixture.filters) {
        const forbidden = request('', __ENV.PERF_USER_TOKEN, 403, 'csv_general_user');
        check(forbidden, { 'general user receives 403': r => r.status === 403 });
        const unauthenticated = request('', '', 401, 'csv_unauthenticated');
        check(unauthenticated, { 'missing token receives 401': r => r.status === 401 });
    }

    for (const test of fixture.cases) {
        const response = request(test.query, __ENV.PERF_ADMIN_TOKEN, 200, `csv_${test.name}`);
        if (!fixture.filters && response.status === 200) {
            download.add(response.timings.duration);
            ttfb.add(response.timings.waiting);
            receiving.add(response.timings.receiving);
        }
        const body = response.body || '';
        validate(response, test, body);
        if (__ENV.PERF_CSV_DIGEST === 'true' && response.status === 200) {
            console.log(`CSV_SHA256 ${test.name} ${sha256(body, 'hex')}`);
        }
    }
}
