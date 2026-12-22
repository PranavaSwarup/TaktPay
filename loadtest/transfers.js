// 1,000 transfers at the same moment between 10 people, then two questions:
// is there still exactly as much money as before, and does the ledger add up?
//
// Transfers go straight to wallet-service. Through the gateway the rate limiter would (correctly)
// block most of them, and we would be measuring the limiter instead of the ledger.
import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const USERS = __ENV.USERS_URL || 'http://user-service:8081';
const WALLET = __ENV.WALLET_URL || 'http://wallet-service:8082';
const PAYMENT = __ENV.PAYMENT_URL || 'http://payment-service:8083';
const TRANSFERS = Number(__ENV.TRANSFERS || 1000);
const PEOPLE = 10;
const START_PAISE = 5000000; // 50,000 rupees each

const transferTime = new Trend('transfer_time', true);
const moneyErrors = new Counter('money_errors');

export const options = {
  scenarios: {
    transfers: { executor: 'per-vu-iterations', vus: TRANSFERS, iterations: 1, maxDuration: '2m' },
  },
  setupTimeout: '90s',
  teardownTimeout: '60s',
  thresholds: {
    checks: ['rate==1'], // every single transfer must succeed
    money_errors: ['count==0'],
    transfer_time: ['p(95)<10000'],
  },
};

function request(token, idempotencyKey) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  if (idempotencyKey) {
    headers['Idempotency-Key'] = idempotencyKey;
  }
  return { headers };
}

const balance = (person) => http.get(`${WALLET}/api/wallet`, request(person.token)).json('balancePaise');

/** Runs once before the test: create the people and give them money. */
export function setup() {
  const run = Date.now().toString(36);
  const people = [];
  for (let i = 0; i < PEOPLE; i++) {
    const handle = `load_${run}_${i}`;
    const body = JSON.stringify({ handle, fullName: `Load Test ${i}`, password: 'load-test-password' });
    const response = http.post(`${USERS}/api/auth/register`, body, request(null));
    if (response.status !== 201) {
      fail(`register failed: ${response.status} ${response.body}`);
    }
    people.push({ handle, token: response.json('accessToken') });
  }
  people.forEach((person, i) => {
    const body = JSON.stringify({ amountPaise: START_PAISE });
    const response = http.post(`${PAYMENT}/api/topups`, body, request(person.token, `topup-${run}-${i}`));
    if (response.status !== 202) {
      fail(`top-up failed: ${response.status} ${response.body}`);
    }
  });
  // Top-ups travel through the bank and Kafka, so wait until the money has arrived.
  for (let second = 0; second < 60; second++) {
    if (people.every((person) => balance(person) === START_PAISE)) {
      return { run, people };
    }
    sleep(1);
  }
  fail('the top-ups did not arrive within 60 seconds');
}

/** Runs once per virtual user, all at the same time. */
export default function ({ run, people }) {
  const from = __VU % PEOPLE;
  const to = (from + 1 + (__VU % (PEOPLE - 1))) % PEOPLE;
  const body = JSON.stringify({ toHandle: people[to].handle, amountPaise: 100 + (__VU % 50) * 100 });
  const params = request(people[from].token, `transfer-${run}-${__VU}`);

  const response = http.post(`${WALLET}/api/transfers`, body, params);
  transferTime.add(response.timings.duration);
  check(response, { 'transfer completed': (r) => r.status === 201 });

  // One in ten clients "loses the answer" and sends the same request again. It must not pay twice.
  if (__VU % 10 === 0) {
    const retry = http.post(`${WALLET}/api/transfers`, body, params);
    check(retry, {
      'retry returns the first transfer': (r) => r.status === 201 && response.status === 201 && r.json('id') === response.json('id'),
    });
  }
}

/** Runs once afterwards: count the money. */
export function teardown({ people }) {
  const total = people.reduce((sum, person) => sum + balance(person), 0);
  const expected = START_PAISE * PEOPLE;
  const report = http.get(`${WALLET}/api/wallet/reconciliation`, request(people[0].token)).json();

  console.log(`Money before: ${expected / 100} rupees. After: ${total / 100} rupees.`);
  console.log(`Reconciliation: ${JSON.stringify(report)}`);
  if (total !== expected || report.ok !== true) {
    moneyErrors.add(1);
    console.error('MONEY WAS LOST OR CREATED');
  }
}
