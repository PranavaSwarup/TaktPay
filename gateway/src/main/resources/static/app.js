'use strict';

// The dashboard. Plain JavaScript that calls the same HTTP API any other client would use.
// Server data is only ever put on the page with textContent, never innerHTML, so a transfer note
// such as "<script>..." is shown as text and can't run.

const $ = (id) => document.getElementById(id);

// ---------------------------------------------------------------- session

// The access token stays in memory. The refresh token is in sessionStorage, so a page reload keeps you
// logged in and closing the tab logs you out.
let accessToken = null;
let me = null;
let refreshing = null;

function startSession(auth) {
  accessToken = auth.accessToken;
  me = auth.user;
  sessionStorage.setItem('refreshToken', auth.refreshToken);
}

function endSession() {
  accessToken = null;
  me = null;
  inProgress.clear();
  sessionStorage.removeItem('refreshToken');
  showPage();
}

/**
 * Gets a new access token. A refresh token works only once, so when several requests find out together
 * that the access token expired, they must all share one refresh call.
 */
function refreshSession() {
  refreshing ??= (async () => {
    try {
      const refreshToken = sessionStorage.getItem('refreshToken');
      if (!refreshToken) return false;
      startSession(await send('POST', '/api/auth/refresh', { refreshToken }));
      return true;
    } catch (error) {
      if (error.status === 401) endSession();
      return false;
    } finally {
      refreshing = null;
    }
  })();
  return refreshing;
}

// ---------------------------------------------------------------- calling the API

async function send(method, path, body, headers = {}) {
  let response;
  try {
    response = await fetch(path, {
      method,
      headers: { ...(body && { 'Content-Type': 'application/json' }), ...headers },
      body: body && JSON.stringify(body),
    });
  } catch {
    throw Object.assign(new Error("Can't reach the server"), { status: 0 });
  }
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    const fallback = {
      429: 'Too many requests, wait a moment',
      503: 'This service is down right now, try again soon',
    }[response.status] ?? `Something went wrong (${response.status})`;
    throw Object.assign(new Error(data?.detail ?? fallback), { status: response.status });
  }
  return data;
}

/** Sends a request as the logged-in user, and refreshes the session once if the token has expired. */
async function api(method, path, body, headers = {}) {
  const attempt = () => send(method, path, body, { ...headers, Authorization: `Bearer ${accessToken}` });
  try {
    return await attempt();
  } catch (error) {
    if (error.status !== 401 || !(await refreshSession())) throw error;
    return attempt();
  }
}

/**
 * Starts a money movement. One click gets one Idempotency-Key. If the answer gets lost we can't know whether
 * the server did the work, so we ask again with the same key, and the server won't do it twice.
 */
async function moveMoney(path, body) {
  const key = crypto.randomUUID?.() ?? randomId();
  for (let attempt = 1; ; attempt++) {
    try {
      return await api('POST', path, body, { 'Idempotency-Key': key });
    } catch (error) {
      const outcomeUnknown = [0, 502, 503, 504].includes(error.status);
      if (!outcomeUnknown || attempt === 4) throw error;
      await sleep(1000 * attempt);
    }
  }
}

/** crypto.randomUUID only exists on https and localhost, so plain http servers need this. */
function randomId() {
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, '0')).join('');
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

// ---------------------------------------------------------------- money and dates

const rupees = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
const formatPaise = (paise) => rupees.format(paise / 100);
const formatTime = (iso) => new Date(iso).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' });

/** "12.5" becomes 1250. It works on the text, because 1.15 * 100 is 114.99999999999999 in JavaScript. */
function parseRupees(text) {
  const match = /^(\d{1,9})(?:\.(\d{1,2}))?$/.exec(text.trim().replaceAll(',', ''));
  const paise = match ? Number(match[1]) * 100 + Number((match[2] ?? '').padEnd(2, '0')) : 0;
  if (paise <= 0) throw new Error('Enter an amount such as 250 or 99.50');
  return paise;
}

// ---------------------------------------------------------------- building the page

function element(tag, text = '', className = '') {
  const node = document.createElement(tag);
  node.textContent = text;
  node.className = className;
  return node;
}

function row(title, detail, amount = '', amountClass = '') {
  const li = element('li');
  const left = element('div', title);
  left.append(element('small', detail));
  li.append(left, element('span', amount, `amount ${amountClass}`));
  return li;
}

function showList(id, items, toRow, emptyText) {
  $(id).replaceChildren(...(items.length ? items.map(toRow) : [element('li', emptyText, 'empty')]));
}

const words = (code) => {
  const text = String(code).toLowerCase().replaceAll('_', ' ');
  return text.charAt(0).toUpperCase() + text.slice(1);
};

// ---------------------------------------------------------------- money still moving

// Top-ups, withdrawals and large transfers finish later, so we ask for their status every second.
const FINAL = ['COMPLETED', 'SUCCEEDED', 'FAILED', 'REJECTED'];
const inProgress = new Map(); // path -> { label, status, failureReason }

function track(path, label, item) {
  inProgress.set(path, { ...item, label });
  showProgress();
}

function showProgress() {
  const items = [...inProgress.values()].reverse().slice(0, 8);
  showList('progress', items, (item) => {
    const failed = ['FAILED', 'REJECTED'].includes(item.status);
    const done = FINAL.includes(item.status);
    return row(item.label, item.failureReason ?? (done ? 'Done' : 'Working on it…'),
      words(item.status), failed ? 'bad' : done ? 'in' : '');
  }, 'Nothing is moving right now');
}

async function pollProgress() {
  const waiting = [...inProgress].filter(([, item]) => !FINAL.includes(item.status));
  let changed = false;
  await Promise.all(waiting.map(async ([path, old]) => {
    const item = await api('GET', path).catch(() => old); // the service may be down; keep asking
    if (item.status !== old.status && inProgress.has(path)) {
      inProgress.set(path, { ...item, label: old.label });
      changed = true;
    }
  }));
  if (changed) {
    showProgress();
    await refreshAll();
  }
}

// ---------------------------------------------------------------- refreshing the page

/** Entries of a wallet that is split into shards have no balance. */
function entryDetails(entry) {
  const time = formatTime(entry.createdAt);
  return entry.balanceAfterPaise === null ? time : `${time} · balance ${formatPaise(entry.balanceAfterPaise)}`;
}

/** Each section loads on its own, so one service being down doesn't blank the others. */
async function refreshAll() {
  if (!me) return;
  await Promise.allSettled([
    api('GET', '/api/wallet').then((wallet) => { $('balance').textContent = formatPaise(wallet.balancePaise); }),
    api('GET', '/api/transfers?limit=20').then(showTransfers),
    api('GET', '/api/wallet/entries?limit=20').then((entries) => showList('entries', entries, (e) =>
      row(words(e.kind), entryDetails(e),
        formatPaise(e.amountPaise), e.amountPaise > 0 ? 'in' : ''), 'No entries yet')),
    api('GET', '/api/notifications?limit=20').then((list) => showList('notifications', list, (n) =>
      row(n.title, `${n.body} · ${formatTime(n.createdAt)}`), 'No notifications yet')),
    api('GET', '/api/wallet/reconciliation').then(showLedgerCheck),
  ]);
}

function showTransfers(transfers) {
  showList('transfers', transfers, (t) => {
    const sent = t.senderHandle === me?.handle;
    const status = t.status === 'COMPLETED' ? '' : ` · ${words(t.status)}`;
    const note = t.note ? ` · ${t.note}` : '';
    return row(sent ? `To @${t.receiverHandle}` : `From @${t.senderHandle}`,
      formatTime(t.createdAt) + status + note,
      formatPaise(sent ? -t.amountPaise : t.amountPaise),
      t.status === 'REJECTED' ? 'bad' : sent ? '' : 'in');
  }, 'No transfers yet');
}

function showLedgerCheck(result) {
  $('ledger-badge').textContent = result.ok ? 'Ledger: balanced' : 'Ledger: MISMATCH';
  $('ledger-badge').className = `badge ${result.ok ? 'ok' : 'bad'}`;
}

function showPage() {
  $('login-page').hidden = Boolean(me);
  $('wallet-page').hidden = !me;
  $('who').hidden = !me;
  $('my-handle').textContent = me ? `@${me.handle}` : '';
  $('balance').textContent = '…';
  $('chat').replaceChildren();
  for (const id of ['transfers', 'entries', 'notifications']) $(id).replaceChildren();
  showProgress();
  refreshAll();
}

// ---------------------------------------------------------------- forms

/** Shared form behaviour: no double clicks, errors under the form, and clear it after success. */
function onSubmit(formId, action) {
  const form = $(formId);
  const message = form.querySelector('.message');
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const button = form.querySelector('button');
    if (button.disabled) return;
    button.disabled = true;
    message.className = 'message';
    message.textContent = '';
    try {
      message.textContent = (await action(Object.fromEntries(new FormData(form)))) ?? '';
      form.reset();
    } catch (error) {
      message.className = 'message error';
      message.textContent = error.message;
    } finally {
      button.disabled = false;
    }
  });
}

let registering = false;

$('auth-switch').addEventListener('click', () => {
  registering = !registering;
  const title = registering ? 'Create account' : 'Log in';
  $('auth-title').textContent = title;
  $('auth-submit').textContent = title;
  $('auth-switch').textContent = registering ? 'Have an account? Log in' : 'New here? Create an account';
  $('full-name-field').hidden = !registering;
  $('auth-form').elements.fullName.required = registering;
  $('auth-form').elements.password.autocomplete = registering ? 'new-password' : 'current-password';
});

onSubmit('auth-form', async ({ handle, fullName, password }) => {
  startSession(registering
    ? await send('POST', '/api/auth/register', { handle, fullName, password })
    : await send('POST', '/api/auth/login', { handle, password }));
  showPage();
});

onSubmit('send-form', async ({ toHandle, amount, note }) => {
  const amountPaise = parseRupees(amount);
  const transfer = await moveMoney('/api/transfers', { toHandle, amountPaise, note: note || null });
  track(`/api/transfers/${transfer.id}`, `Send ${formatPaise(amountPaise)} to @${toHandle}`, transfer);
  refreshAll();
  return transfer.status === 'PENDING_REVIEW' ? 'Large transfer: checking it for fraud first' : 'Sent';
});

onSubmit('topup-form', async ({ amount }) => {
  const amountPaise = parseRupees(amount);
  const topUp = await moveMoney('/api/topups', { amountPaise });
  track(`/api/topups/${topUp.id}`, `Add ${formatPaise(amountPaise)}`, topUp);
});

onSubmit('withdraw-form', async ({ amount }) => {
  const amountPaise = parseRupees(amount);
  const withdrawal = await moveMoney('/api/withdrawals', { amountPaise });
  track(`/api/withdrawals/${withdrawal.id}`, `Withdraw ${formatPaise(amountPaise)}`, withdrawal);
});

onSubmit('chat-form', async ({ message }) => {
  const { answer } = await api('POST', '/api/assistant/chat', { message });
  $('chat').append(element('p', message, 'question'), element('p', answer));
  $('chat').scrollTop = $('chat').scrollHeight;
});

$('logout').addEventListener('click', async () => {
  const refreshToken = sessionStorage.getItem('refreshToken');
  await send('POST', '/api/auth/logout', { refreshToken }).catch(() => {});
  endSession();
});

// ---------------------------------------------------------------- start

async function repeat(everyMs, action) {
  for (;;) {
    await sleep(everyMs);
    if (me && !document.hidden) await action();
  }
}

refreshSession().finally(() => {
  showPage();
  repeat(1000, pollProgress);
  repeat(5000, refreshAll);
});
