import { check } from 'k6';
import { sha256 } from 'k6/crypto';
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
    scenarios: { verification: { executor: 'shared-iterations', vus: 1, iterations: 1 } },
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

export default function () {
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
        const lines = body.split('\r\n');
        const byteLength = encodeURIComponent(body).replace(/%[\dA-F]{2}/g, 'x').length;
        check(response, {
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
        if (__ENV.PERF_CSV_DIGEST === 'true' && response.status === 200) {
            console.log(`CSV_SHA256 ${test.name} ${sha256(body, 'hex')}`);
        }
    }
}
