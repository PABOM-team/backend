import { sleep } from 'k6';
import { sha256 } from 'k6/crypto';
import exec from 'k6/execution';
import http from 'k6/http';

const config = JSON.parse(open(__ENV.PERF_IMPACT_MANIFEST));
const tokens = JSON.parse(__ENV.PERF_IMPACT_TOKENS);
const { plan, users, admin, from, to, event_uids: eventUids } = config;
const base = 'http://127.0.0.1:18080';
const exportPath = `/api/v1/admin/exports/events?from=${from}&to=${to}`;
const csvHeader = '\uFEFFevent_uid,event_name,source,user_key,device_id,session_id,screen_id,'
    + 'props_json,occurred_at_kst,received_at_kst,account_type,cohort,platform,clock_skew';

// The per-VU cycle is offset across accounts while preserving a 40/30/20/10 split.
const mix = plan.api_cycle;
const scenarios = {
    users: { executor: 'per-vu-iterations', vus: plan.vus, iterations: 1, exec: 'userTraffic',
        maxDuration: `${plan.warmup_s + plan.measurement_s + 20}s` },
};
if (admin) {
    scenarios.export = { executor: 'per-vu-iterations', vus: 1, iterations: 1, exec: 'csvTraffic',
        startTime: '1s', maxDuration: scenarios.users.maxDuration };
}
export const options = { scenarios, setupTimeout: '45s' };

function log(sample) {
    console.log(JSON.stringify(sample));
}

function get(path, token, name, expectedStatus = 200) {
    return http.get(base + path, {
        headers: token ? { Authorization: `Bearer ${token}`, 'Accept-Encoding': 'identity' } : {},
        timeout: '10s', redirects: 0, tags: { name },
        responseCallback: http.expectedStatuses(expectedStatus),
    });
}

function sameIds(actual, expected) {
    return Array.isArray(actual) && actual.length === expected.length &&
        actual.every((id, index) => id === expected[index]);
}

function validateUser(response, api, user, pet, path) {
    if (response.status !== 200) return false;
    try {
        const body = response.json();
        if (body.resultType !== 'SUCCESS' || body.error !== null || body.meta.path !== path.split('?')[0]) {
            return false;
        }
        const data = body.success.data;
        if (api === 'pets') return sameIds(data.map(p => p.id), user.pets);
        if (api === 'pet') return data.id === pet && data.speciesId != null && data.name.startsWith('Impact Pet ');
        if (api === 'records') {
            return sameIds(data.items.map(item => item.id), user.records) &&
                data.items.every(item => user.pets.includes(item.petId) && item.itemCode === 'WEIGHT') &&
                typeof data.nextCursor === 'string' && data.nextCursor.length > 0;
        }
        return data.summary.dueCount === user.pets.length &&
            sameIds(data.pets.map(p => p.petId).sort((a, b) => a - b), [...user.pets].sort((a, b) => a - b)) &&
            data.pets.every(p => p.tasks.length === 1 && p.tasks[0].routineId === user.routines[String(p.petId)] &&
                p.tasks[0].itemCode === 'WEIGHT' && p.tasks[0].status === 'DUE');
    } catch (_) {
        return false;
    }
}

function userRequest(api, index, slot, phase, offset, plannedStart, start = Date.now()) {
    const user = users[index];
    const pet = user.pets[slot % user.pets.length];
    const paths = { pets: '/api/v1/pets', pet: `/api/v1/pets/${pet}`,
        records: '/api/v1/records?size=20', today: '/api/v1/today' };
    const path = paths[api];
    const response = get(path, tokens.users[index], api);
    const end = Date.now();
    const valid = validateUser(response, api, user, pet, path);
    log({ kind: 'user', phase, api, vu: index, slot, planned_offset_ms: offset, start_ms: start,
        start_delay_ms: plannedStart == null ? null : start - plannedStart,
        end_ms: end, duration_ms: response.timings.duration, status: response.status, valid,
        error_code: response.error_code || null });
    return valid;
}

export function setup() {
    for (const api of ['pets', 'pet', 'records', 'today']) {
        if (!userRequest(api, 0, 0, 'preflight', null)) {
            throw new Error(`User fixture validation failed for ${api}`);
        }
    }
    const access = {
        anonymous_csv: get(exportPath, '', 'preflight_csv', 401).status,
        user_csv: get(exportPath, tokens.users[0], 'preflight_csv', 403).status,
        foreign_pet: get(`/api/v1/pets/${users[1].pets[0]}`, tokens.users[0], 'preflight_pet', 404).status,
    };
    log({ kind: 'access', ...access });
    if (access.anonymous_csv !== 401 || access.user_csv !== 403 || access.foreign_pet !== 404) {
        throw new Error('Unexpected authentication or ownership response');
    }
    const warmupStart = Date.now() + 1000;
    const measurementStart = warmupStart + plan.warmup_s * 1000;
    const schedule = { warmup_start_ms: warmupStart, measurement_start_ms: measurementStart,
        measurement_end_ms: measurementStart + plan.measurement_s * 1000 };
    log({ kind: 'schedule', ...schedule });
    return schedule;
}

function waitUntil(target) {
    const remaining = target - Date.now();
    if (remaining > 0) sleep(remaining / 1000);
}

export function userTraffic(schedule) {
    // Each user runs exactly one iteration in this local scenario.
    const index = exec.scenario.iterationInTest;
    log({ kind: 'vu', scenario: exec.scenario.name, vu_id: exec.vu.idInTest, index });
    const stagger = Math.floor(index * plan.user_interval_ms / plan.vus);
    for (const [phase, start, seconds] of [
        ['warmup', schedule.warmup_start_ms, plan.warmup_s],
        ['measurement', schedule.measurement_start_ms, plan.measurement_s],
    ]) {
        const end = start + seconds * 1000;
        for (let slot = 0, offset = stagger; offset < seconds * 1000; slot++, offset += plan.user_interval_ms) {
            const api = mix[(slot + index) % mix.length];
            const plannedStart = start + offset;
            waitUntil(plannedStart);
            const requestStart = Date.now();
            if (requestStart >= Math.min(end, plannedStart + plan.user_interval_ms)) {
                log({ kind: 'missed', phase, api, vu: index, slot, planned_offset_ms: offset,
                    observed_ms: requestStart });
                continue;
            }
            userRequest(api, index, slot, phase, offset, plannedStart, requestStart);
        }
    }
}

function validateCsv(response, body) {
    if (response.status !== 200 ||
        !/^text\/csv\s*;\s*charset=utf-8$/i.test(response.headers['Content-Type'] || '') ||
        response.headers['Content-Disposition'] !== `attachment; filename=pabom_events_${from}_${to}.csv` ||
        Number(response.headers['Content-Length']) !== encodeURIComponent(body).replace(/%[\dA-F]{2}/g, 'x').length) {
        return false;
    }
    const lines = body.split('\r\n');
    if (lines[0] !== csvHeader || lines.length !== eventUids.length + 2 || lines[lines.length - 1] !== '') {
        return false;
    }
    let previousTime = -Infinity;
    return eventUids.every((uid, index) => {
        // The fixed Events fixture has no embedded newlines. Its JSON column can contain quoted commas.
        const fields = lines[index + 1].split(/,(?=(?:[^"]*"[^"]*")*[^"]*$)/);
        if (fields.length !== 14 || fields[0] !== uid || !fields[8].endsWith('+09:00')) return false;
        const time = Date.parse(fields[8]);
        if (!Number.isFinite(time) || time < previousTime) return false;
        previousTime = time;
        return true;
    });
}

export function csvTraffic(schedule) {
    log({ kind: 'vu', scenario: exec.scenario.name, vu_id: exec.vu.idInTest, index: null });
    let previousStart = -Infinity;
    for (const [index, offset] of plan.csv_offsets_ms.entries()) {
        const plannedStart = schedule.measurement_start_ms + offset;
        waitUntil(Math.max(plannedStart, previousStart + plan.csv_min_start_gap_ms));
        const start = Date.now();
        if (start >= schedule.measurement_end_ms) {
            log({ kind: 'csv_missed', index, planned_offset_ms: offset });
            continue;
        }
        const response = get(exportPath, tokens.admin, 'csv');
        const end = Date.now();
        previousStart = start;
        const body = response.body || '';
        log({ kind: 'csv', index, planned_offset_ms: offset, start_ms: start, end_ms: end,
            start_delay_ms: start - plannedStart,
            duration_ms: response.timings.duration, ttfb_ms: response.timings.waiting,
            status: response.status, error_code: response.error_code || null,
            valid: validateCsv(response, body), sha256: response.status === 200 ? sha256(body, 'hex') : null });
    }
}
