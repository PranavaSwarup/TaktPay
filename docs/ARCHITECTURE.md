# TaktPay architecture

TaktPay is a digital wallet, like a small UPI app. Users add money from a bank, send it to each other by
handle, and withdraw it.

```mermaid
flowchart LR
    Browser --> GW[gateway :8080<br/>JWT check, rate limit, dashboard]
    GW --> US[user-service :8081]
    GW --> WS[wallet-service :8082<br/>double-entry ledger]
    GW --> PS[payment-service :8083<br/>withdrawal saga]
    GW --> NS[notification-service :8085]
    GW --> AS[assistant-service :8086]
    PS <-->|HTTP + signed webhook| MB[mock-bank :8090]
    AS --> Gemini
    US & WS & PS <--> K{{Kafka}}
    K <--> FS[fraud-service :8084]
    K --> NS & AS
```

Each service has its own PostgreSQL database and never reads another service's tables. Services tell each
other what happened through Kafka. Redis holds the rate limit counters and the fraud velocity counters.

## Rules every service follows

1. **Money is a whole number of paise** (`long amountPaise`). Never `double`.
2. **Who is calling comes from the JWT**, through `CurrentUser.from(jwt)`. Never from the request body.
3. **Events are published through `Outbox`**, inside the transaction that made the change.
4. **Events are consumed through `Inbox.handleOnce`**, so duplicates have no effect.
5. **Creating money movement needs an `Idempotency-Key` header.** The same key and body return the first
   result again; the same key with a different body is `422 IDEMPOTENCY_KEY_REUSED`.
6. **Errors** are RFC 9457 problem JSON with a `code` field. Throw `ApiException`.
7. The main class sits directly in `com.taktpay`, so Spring also finds the classes in `common`.
8. Flyway migrations in a service start at `V2`, because `V1` comes from `common`.

## HTTP API (all through the gateway)

| Method and path | Service | Request | Response |
|---|---|---|---|
| `POST /api/auth/register` | user | `{handle, fullName, password}` | `201 {accessToken, refreshToken, expiresInSeconds, user}` |
| `POST /api/auth/login` | user | `{handle, password}` | `200` same as register |
| `POST /api/auth/refresh` | user | `{refreshToken}` | `200` same; the old refresh token stops working |
| `POST /api/auth/logout` | user | `{refreshToken}` | `204` |
| `GET /api/users/me` | user | | `{id, handle, fullName}` |
| `GET /api/users/{handle}` | user | | `{handle, fullName}` or `404` |
| `GET /api/wallet` | wallet | | `{accountId, handle, balancePaise}` |
| `GET /api/wallet/entries?limit=20` | wallet | | `[{id, kind, amountPaise, balanceAfterPaise, createdAt}]`, newest first; negative is money out; `balanceAfterPaise` is null for a wallet with shards |
| `GET /api/wallet/reconciliation` | wallet | | `{ok, ledgerSumPaise, mismatchedAccounts, holdsDriftPaise, checkedAt}` |
| `POST /api/transfers` + `Idempotency-Key` | wallet | `{toHandle, amountPaise, note?}` | `201` when `COMPLETED`, `202` when `PENDING_REVIEW`; body is a transfer |
| `GET /api/transfers/{id}` | wallet | | transfer: `{id, senderHandle, receiverHandle, amountPaise, note, status, failureReason, createdAt}` |
| `GET /api/transfers?limit=20` | wallet | | list of transfers sent or received, newest first |
| `POST /api/topups` + `Idempotency-Key` | payment | `{amountPaise}` | `202` top-up: `{id, amountPaise, status, failureReason, createdAt}` |
| `GET /api/topups/{id}` | payment | | top-up |
| `POST /api/withdrawals` + `Idempotency-Key` | payment | `{amountPaise}` | `202` withdrawal: `{id, amountPaise, status, failureReason, createdAt}` |
| `GET /api/withdrawals/{id}` | payment | | withdrawal |
| `POST /api/webhooks/bank` | payment | called by the bank, HMAC signed | `204` |
| `GET /api/notifications?limit=20` | notification | | `[{id, title, body, createdAt}]`, newest first |
| `POST /api/assistant/chat` | assistant | `{message}` | `{answer, engine}`; engine is `gemini` or `rules` |

Statuses:

- Transfer: `PENDING_REVIEW`, `COMPLETED`, `REJECTED`
- Top-up: `PENDING`, `SUCCEEDED`, `FAILED`
- Withdrawal: `REQUESTED`, `PAYOUT_PENDING`, `CAPTURING`, `RELEASING`, `COMPLETED`, `FAILED`

Access token: RS256 JWT, 15 minutes, `sub` = user id, claim `handle`. The public key is at
`user-service/.well-known/jwks.json`. Handles match `[a-z0-9_]{3,20}`.

## Events

The full list, with fields, is in `common/.../events/Event.java`. Who reacts to what:

| Topic | Event | Consumed by |
|---|---|---|
| `user.events` | `UserRegistered` | wallet (opens the account), notification (welcome) |
| `payment.events` | `TopUpSucceeded` | wallet (credits the money) |
| `payment.events` | `WithdrawalRequested` | wallet (places a hold) |
| `payment.events` | `WithdrawalPayoutSucceeded` / `WithdrawalPayoutFailed` | wallet (captures / releases the hold) |
| `wallet.events` | `TransferReviewRequested` | fraud |
| `wallet.events` | `TransferCompleted` | fraud (velocity), notification, assistant |
| `wallet.events` | `TransferRejected` | notification |
| `wallet.events` | `TopUpCredited`, `WithdrawalCaptured`, `WithdrawalReleased` | notification, assistant; payment (withdrawals only) |
| `wallet.events` | `WithdrawalHeld` / `WithdrawalHoldRejected` | payment |
| `fraud.events` | `TransferReviewed` | wallet (completes or reverses the transfer) |

The event key is the id of the transfer, top-up, withdrawal or user it is about.

## The withdrawal saga

A withdrawal touches the wallet database and an outside bank, so one database transaction can't cover it.
Instead payment-service moves it forward step by step, and undoes the first step if a later one fails.

```mermaid
sequenceDiagram
    participant U as User
    participant P as payment-service
    participant W as wallet-service
    participant B as bank
    U->>P: POST /withdrawals (REQUESTED)
    P-->>W: WithdrawalRequested
    W->>W: move money: user to HOLDS
    W-->>P: WithdrawalHeld (PAYOUT_PENDING)
    P->>B: create payout
    alt payout works
        B->>P: webhook: succeeded (CAPTURING)
        P-->>W: WithdrawalPayoutSucceeded
        W->>W: move money: HOLDS to BANK
        W-->>P: WithdrawalCaptured (COMPLETED)
    else payout fails
        B->>P: webhook: failed (RELEASING)
        P-->>W: WithdrawalPayoutFailed
        W->>W: compensate: HOLDS back to user
        W-->>P: WithdrawalReleased (FAILED)
    end
```

### When the bank is in trouble

All calls to the bank go through one circuit breaker (`CircuitBreakerConfiguration`). When half of the last 10 calls
failed or took over 2 seconds, it opens: for 15 seconds we don't call the bank at all. Then three test calls
decide whether it closes again. Payments wait in the database meanwhile, and `RecoveryJob` continues them.

There is no circuit breaker between wallet-service and fraud-service, because there is no call to protect. They
only exchange Kafka events, so a dead fraud-service makes large transfers wait, and after 10 minutes the sender is
refunded.

## Bank reconciliation

The audit in wallet-service checks our books against themselves. This one checks them against the bank. Once a
day the bank writes a settlement file with all the money that really moved, and payment-service compares every line.

| What we find | What we do |
|---|---|
| We still wait, and the file says it moved (`MISSED_WEBHOOK`) | Ask the bank about this payment. If it confirms, finish it through the same code as a webhook |
| We say it worked, and no file mentions it (`NOT_IN_FILE`) | It may have finished around midnight, so wait for the next file. Still missing: a person looks |
| The bank took the money back (`REVERSED_BY_BANK`) | A person looks |
| The amounts differ (`WRONG_AMOUNT`) | A person looks |
| The bank moved money for a payment we don't have (`NOT_IN_OUR_RECORDS`) | A person looks |

"A person looks" means: nothing changes by itself, an alert fires, and the difference stays open until someone
resolves it with a note. Resolving only records the decision. It moves no money.

## Splitting a busy wallet into shards

Every payment locks the receiver's balance until it commits, so payments to one popular shop happen one after
the other. We can split such a wallet into 2 to 32 shards.

```mermaid
flowchart LR
    P[many payers] -->|each payment picks one by its id| S0[shard 0] & S1[shard 1] & S15[shard 15]
    S0 & S1 & S15 -->|sweep, every 15 s| W[main wallet]
    W --> O[the shop spends or withdraws]
```

- A shard is a normal account. `Ledger.move` doesn't know that shards exist.
- The balance is the sum over the main wallet and its shards.
- Spending uses the main wallet. If it is short, the shards are swept first and the payment is tried once more.
- Only small transfers go to shards. Top-ups, refunds and reviewed transfers go to the main wallet.

## Pages for the people who run TaktPay

The gateway doesn't forward `/actuator`, so these only work on the server itself, for example with
`docker compose exec payment-service wget -qO- http://localhost:8083/actuator/settlement`.

| Method and path | Service | What it does |
|---|---|---|
| `GET /actuator/settlement` | payment | The latest bank files and the open differences |
| `POST /actuator/settlement` | payment | Compares new files now instead of at 01:00 |
| `POST /actuator/settlement/{id}` with `{note}` | payment | Closes a difference that a person has dealt with |
| `GET /actuator/shards/{handle}` | wallet | The shards of a wallet and their balances |
| `POST /actuator/shards/{handle}` with `{count}` | wallet | Splits a wallet |
| `POST /actuator/deadletters` | all with a database | Sends parked messages again |

## The bank API (mock-bank)

mock-bank stands in for a provider such as Razorpay.

- `POST /v1/charges` and `POST /v1/payouts` with `{reference, amountPaise, webhookUrl}` return
  `202 {id, reference, kind, status}`. `reference` is our id and makes the call idempotent.
- `GET /v1/operations/{reference}` returns the same object, or `404`. Status is `PENDING`, `SUCCEEDED` or `FAILED`.
- About a second later it calls `webhookUrl` with `{id, reference, kind, status, failureReason}`; `kind` is
  `CHARGE` or `PAYOUT`. The header `X-Bank-Signature` is `hex(HMAC-SHA256(secret, raw body))`. It retries until it
  gets a 2xx, and sometimes sends the same webhook twice, as real providers do.
- At midnight it writes a settlement file: `GET /v1/settlements` lists them and `GET /v1/settlements/{id}` returns
  one as CSV with `bank_tx_id,reference,kind,amount_paise,status`. `POST /v1/settlements` ends the day at once.
- It keeps its memory in a file on its own volume, so it survives a restart. `make reset` clears it too.
- **The last two digits of an amount choose what goes wrong**, so every problem can be shown on demand:

| Ends in | What happens |
|---|---|
| 99 paise | The bank declines it |
| 98 paise | It works, but the webhook is never sent |
| 97 paise | It works, but the settlement file says `REVERSED` |
| 96 paise | The settlement file has ₹1 less |
| 95 paise | It is missing from the next settlement file, and comes in the one after |

## Settings

| Variable | Used by | Local default |
|---|---|---|
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | all with a database | `localhost`, `5432`, `users` / `wallet` / `payments` / `fraud` / `notifications` / `assistant`, `taktpay`, `taktpay` |
| `KAFKA_SERVERS` | all with a database | `localhost:9092` |
| `REDIS_HOST` | gateway, fraud | `localhost` |
| `JWKS_URI` | all except mock-bank | `http://localhost:8081/.well-known/jwks.json` |
| `ZIPKIN_URL` | all | `http://localhost:9411/api/v2/spans` |
| `JWT_PRIVATE_KEY` | user | base64 PKCS#8; when empty, a key is generated at startup |
| `USER_SERVICE_URL`, `WALLET_SERVICE_URL`, `PAYMENT_SERVICE_URL`, `NOTIFICATION_SERVICE_URL`, `ASSISTANT_SERVICE_URL` | gateway | `http://localhost:<port>` |
| `RATE_LIMIT_PER_SECOND`, `RATE_LIMIT_BURST` | gateway | `20`, `40` |
| `BANK_URL`, `BANK_WEBHOOK_URL`, `BANK_WEBHOOK_SECRET` | payment (mock-bank uses the secret) | `http://localhost:8090`, `http://localhost:8083/api/webhooks/bank`, `local-dev-secret` |
| `DB_POOL_SIZE` | all with a database | `10` connections |
| `REVIEW_THRESHOLD_PAISE` | wallet | `1000000` (₹10,000) |
| `GEMINI_API_KEY`, `GEMINI_MODEL` | assistant | empty (uses the rules engine), `gemini-3.8-flash` |
