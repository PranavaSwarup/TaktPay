// How many transfers per second can wallet-service sustain? 50 clients send transfers without a pause for
// 30 seconds, between 200 people, after a warm-up. Compare two versions of the code with this, on the same machine.
import http from 'k6/http';
import { check, fail, sleep } from 'k6';

const USERS = __ENV.USERS_URL || 'http://user-service:8081';
const WALLET = __ENV.WALLET_URL || 'http://wallet-service:8082';
const PAYMENT = __ENV.PAYMENT_URL || 'http://payment-service:8083';
const PEOPLE = Number(__ENV.PEOPLE || 200);
const START_PAISE = 10000000;

export const options = {
  scenarios: {
    // Java gets faster while it runs, because it compiles the busy code. Don't measure that part.
    warmup: { executor: 'constant-vus', vus: 50, duration: '45s', tags: { phase: 'warmup' } },
    measure: { executor: 'constant-vus', vus: 50, duration: '30s', startTime: '45s', tags: { phase: 'measure' } },
  },
  setupTimeout: '120s',
  summaryTrendStats: ['med', 'p(95)', 'p(99)'],
  // A threshold on a tag makes k6 print the numbers of that phase separately.
  thresholds: {
    'http_req_duration{phase:measure}': ['p(99)<5000'],
    'http_reqs{phase:measure}': ['count>0'],
    checks: ['rate==1'],
  },
};

const headers = (token, key) => ({
  headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}`, 'Idempotency-Key': key },
});

export function setup() {
  const run = Date.now().toString(36);
  const people = [];
  for (let i = 0; i < PEOPLE; i++) {
    const handle = `tp_${run}_${i}`;
    const response = http.post(`${USERS}/api/auth/register`,
      JSON.stringify({ handle, fullName: handle, password: 'load-test-password' }),
      { headers: { 'Content-Type': 'application/json' } });
    if (response.status !== 201) fail(`register failed: ${response.status}`);
    const token = response.json('accessToken');
    http.post(`${PAYMENT}/api/topups`, JSON.stringify({ amountPaise: START_PAISE }), headers(token, `t-${run}-${i}`));
    people.push({ handle, token });
  }
  const last = people[PEOPLE - 1];
  for (let second = 0; second < 60; second++) {
    if (http.get(`${WALLET}/api/wallet`, headers(last.token, '')).json('balancePaise') === START_PAISE) {
      return { run, people };
    }
    sleep(1);
  }
  fail('the top-ups did not arrive');
}

export default function ({ run, people }) {
  const from = Math.floor(Math.random() * PEOPLE);
  const to = (from + 1 + Math.floor(Math.random() * (PEOPLE - 1))) % PEOPLE;
  const response = http.post(`${WALLET}/api/transfers`,
    JSON.stringify({ toHandle: people[to].handle, amountPaise: 100 }),
    headers(people[from].token, `${run}-${__VU}-${__ITER}-${__ENV.SALT || ''}`));
  check(response, { 'transfer completed': (r) => r.status === 201 });
}
