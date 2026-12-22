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
| `GET /api/wallet/entries?limit=20` | wallet | | `[{id, kind, amountPaise, balanceAfterPaise, createdAt}]`, newest first; negative is money out |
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

## The bank API (mock-bank)

mock-bank stands in for a provider such as Razorpay.

- `POST /v1/charges` and `POST /v1/payouts` with `{reference, amountPaise, webhookUrl}` return
  `202 {id, reference, kind, status}`. `reference` is our id and makes the call idempotent.
- `GET /v1/operations/{reference}` returns the same object, or `404`. Status is `PENDING`, `SUCCEEDED` or `FAILED`.
- About a second later it calls `webhookUrl` with `{id, reference, kind, status, failureReason}`; `kind` is
  `CHARGE` or `PAYOUT`. The header `X-Bank-Signature` is `hex(HMAC-SHA256(secret, raw body))`. It retries until it
  gets a 2xx, and sometimes sends the same webhook twice, as real providers do.
- **Amounts ending in 99 paise always fail**, so failures can be demonstrated on demand.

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
| `REVIEW_THRESHOLD_PAISE` | wallet | `1000000` (₹10,000) |
| `GEMINI_API_KEY`, `GEMINI_MODEL` | assistant | empty (uses the rules engine), `gemini-3.8-flash` |
