import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
  scenarios: {
    steady_ingest: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '15s', target: 10 },
        { duration: '45s', target: 50 },
        { duration: '1m', target: 100 },
        { duration: '30s', target: 0 },
      ],
      exec: 'ingest',
      gracefulRampDown: '5s',
    },
    rate_limited_burst: {
      executor: 'constant-arrival-rate',
      rate: 50, // per second for a single client to trigger 429s
      timeUnit: '1s',
      duration: '1m',
      preAllocatedVUs: 10,
      maxVUs: 50,
      exec: 'burst',
    },
  },
  thresholds: {
    'http_req_failed{scenario:steady_ingest}': ['rate<0.01'],
    'http_req_duration{scenario:steady_ingest}': ['p(95)<250'],
    'checks{scenario:rate_limited_burst}': ['rate>0.99'],
  },
};

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';

function makeEvent(id) {
  return {
    eventType: 'user.created',
    payload: JSON.stringify({ id }),
    idempotencyKey: `k6-${id}`,
  };
}

export function ingest() {
  const id = Math.floor(Math.random() * 1e12);
  const headers = { 'Content-Type': 'application/json', 'X-Client-Id': `k6-${__VU}` };
  const res = http.post(`${BASE_URL}/api/v1/events`, JSON.stringify(makeEvent(id)), { headers });
  check(res, {
    'status is 202 or 400': (r) => r.status === 202 || r.status === 400,
  });
  sleep(0.1);
}

export function burst() {
  const fixedId = 42; // reusing id to create duplicates + rate limiting
  const headers = { 'Content-Type': 'application/json', 'X-Client-Id': 'burst-client' };
  const res = http.post(`${BASE_URL}/api/v1/events`, JSON.stringify(makeEvent(fixedId)), { headers });
  check(res, {
    'status is 202/400/429': (r) => r.status === 202 || r.status === 400 || r.status === 429,
  });
}
