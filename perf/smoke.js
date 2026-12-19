import { check } from 'k6';
import http from 'k6/http';

export const options = {
    vus: 1,
    iterations: 1,
    thresholds: { checks: ['rate==1'] },
};

export default function () {
    const base = 'http://127.0.0.1:18080';
    const health = http.get(`${base}/api/v1/health`);
    check(health, {
        'API and database are healthy': response =>
            response.status === 200 && response.json('status') === 'UP',
    });

    const exportResponse = http.get(
        `${base}/api/v1/admin/exports/events?from=2026-11-01&to=2026-11-01`,
        { responseCallback: http.expectedStatuses(401) },
    );
    check(exportResponse, {
        'CSV export rejects unauthenticated requests': response => response.status === 401,
    });
}
