// How many transfers per second can wallet-service sustain, and how long does one take? 50 clients send transfers
// without a pause. Compare two settings or two versions of the code with this, on the same machine.
//
//   default       200 people pay each other
//   SHARDS=0      all of them pay one shop, which has a normal wallet
//   SHARDS=16     all of them pay one shop, whose wallet is split into 16 shards
import http from 'k6/http';
import { check, fail, sleep } from 'k6';

const USERS = __ENV.USERS_URL || 'http://user-service:8081';
const WALLET = __ENV.WALLET_URL || 'http://wallet-service:8082';
const PAYMENT = __ENV.PAYMENT_URL || 'http://payment-service:8083';
const PEOPLE = Number(__ENV.PEOPLE || 200);
const CLIENTS = Number(__ENV.CLIENTS || 50);
const WARMUP_SECONDS = Number(__ENV.WARMUP || 45);
const MEASURE_SECONDS = Number(__ENV.MEASURE || 30);
const PAY_ONE_SHOP = __ENV.SHARDS !== undefined;
const SHARDS = Number(__ENV.SHARDS || 0);
const START_PAISE = 10000000;

export const options = {
  scenarios: {
    // Java gets faster while it runs, because it compiles the busy code. Don't measure that part.
    warmup: { executor: 'constant-vus', vus: CLIENTS, duration: `${WARMUP_SECONDS}s`, gracefulStop: '0s', tags: { phase: 'warmup' } },
    measure: { executor: 'constant-vus', vus: CLIENTS, duration: `${MEASURE_SECONDS}s`, startTime: `${WARMUP_SECONDS}s`, tags: { phase: 'measure' } },
  },
  setupTimeout: '120s',
  teardownTimeout: '120s',
  summaryTrendStats: ['med', 'p(95)', 'p(99)'],
  // A threshold on a tag makes k6 calculate the numbers of that phase separately.
  thresholds: {
    'http_req_duration{phase:measure}': ['p(99)<60000'],
    'http_reqs{phase:measure}': ['count>0'],
    checks: ['rate==1'],
  },
};

const headers = (token, key) => ({
  headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}`, 'Idempotency-Key': key },
});
const json = { headers: { 'Content-Type': 'application/json' } };

/** Sends many requests, 20 at a time. */
function sendAll(requests) {
  const responses = [];
  for (let i = 0; i < requests.length; i += 20) {
    responses.push(...http.batch(requests.slice(i, i + 20)));
  }
  return responses;
}

export function setup() {
  const run = Date.now().toString(36);
  const handles = Array.from({ length: PEOPLE + 1 }, (_, i) => `tp_${run}_${i}`); // the last one is the shop
  const people = sendAll(handles.map((handle) => ['POST', `${USERS}/api/auth/register`,
    JSON.stringify({ handle, fullName: handle, password: 'load-test-password' }), json]))
    .map((response, i) => {
      if (response.status !== 201) fail(`register failed: ${response.status}`);
      return { handle: handles[i], token: response.json('accessToken') };
    });
  sendAll(people.map((person, i) => ['POST', `${PAYMENT}/api/topups`,
    JSON.stringify({ amountPaise: START_PAISE }), headers(person.token, `t-${run}-${i}`)]));

  const hasMoney = (response) => response.status === 200 && response.json('balancePaise') === START_PAISE;
  for (let second = 0; second < 60; second++) {
    if (sendAll(people.map((p) => ['GET', `${WALLET}/api/wallet`, null, headers(p.token, '')])).every(hasMoney)) {
      const shop = people.pop();
      if (SHARDS > 0) {
        const split = http.post(`${WALLET}/actuator/shards/${shop.handle}`, JSON.stringify({ count: SHARDS }), json);
        if (split.status !== 200) fail(`split failed: ${split.status}`);
      }
      return { run, people, shop };
    }
    sleep(1);
  }
  fail('the top-ups did not arrive');
}

export default function ({ run, people, shop }) {
  const from = Math.floor(Math.random() * PEOPLE);
  const to = (from + 1 + Math.floor(Math.random() * (PEOPLE - 1))) % PEOPLE;
  const receiver = PAY_ONE_SHOP ? shop : people[to];
  const response = http.post(`${WALLET}/api/transfers`,
    JSON.stringify({ toHandle: receiver.handle, amountPaise: 100 }),
    headers(people[from].token, `${run}-${__VU}-${__ITER}`));
  check(response, { 'transfer completed': (r) => r.status === 201 });
}

/** A fast result is worth nothing if money is missing, so every run ends with the audit. */
export function teardown({ people }) {
  const audit = http.get(`${WALLET}/api/wallet/reconciliation`, headers(people[0].token, '')).json();
  check(audit, { 'the books balance': (a) => a.ok === true });
}

export function handleSummary({ metrics }) {
  const time = metrics['http_req_duration{phase:measure}'].values;
  const perSecond = metrics['http_reqs{phase:measure}'].values.count / MEASURE_SECONDS;
  const problems = metrics.checks.values.fails;
  return {
    stdout: `RESULT ${perSecond.toFixed(0)} transfers/s, median ${time.med.toFixed(0)} ms, `
      + `p95 ${time['p(95)'].toFixed(0)} ms, p99 ${time['p(99)'].toFixed(0)} ms, failed checks: ${problems}\n`,
  };
}
