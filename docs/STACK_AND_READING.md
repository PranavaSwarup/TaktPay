# The stack, and what to read

What each tool does in TaktPay, and the order to learn it in. **Essential** means an interviewer will probably
ask. **Optional** means one sentence about it is enough.

## The stack

| Tool | What it does here | Where to look | Level |
|---|---|---|---|
| Java 21 | All eight services. We use records, sealed interfaces and `switch` on types | `common/.../events/Event.java` | Essential |
| Spring Boot 4 | Starts each service, connects its parts, serves HTTP | `wallet-service/.../TransferController.java` | Essential |
| PostgreSQL 17 | One database per service. Transactions and row locks protect the money | `wallet-service/.../V2__wallet.sql`, `Ledger.java` | Essential |
| Kafka | Carries events between services, such as "transfer completed" | `common/.../events/Topics.java`, `WalletEventListener.java` | Essential |
| Redis | Counts requests for the rate limit, and recent transfers for the fraud check | `RateLimitConfig.java`, `VelocityCounter.java` | Essential |
| Docker Compose | Starts all 14 containers with one command | `docker-compose.yml`, `Dockerfile` | Essential |
| GitHub Actions | Tests every push, builds images, deploys when AWS is ready | `.github/workflows/ci.yml` | Essential |
| JWT (RS256) | Proves who is calling | `user-service/.../auth`, `SecurityConfig.java` | Essential |
| Gemini API | Answers questions about spending, using function calling | `GeminiEngine.java`, `AmountCheck.java` | Essential |
| JPA / Hibernate | Turns rows into Java objects, everywhere except the ledger | any `...Repository.java` | Essential |
| Spring Cloud Gateway | The one entrance: routes, checks tokens, limits rates | `gateway/.../application.yml` | Essential |
| Resilience4j | The circuit breaker on calls to the bank | `CircuitBreakerConfiguration.java` | Essential |
| Flyway | Creates and upgrades the tables, in numbered steps | `db/migration/V*.sql` | Optional |
| Prometheus and Grafana | Collect numbers every few seconds, and draw them | `infra/prometheus`, `infra/grafana` | Optional |
| Zipkin | Shows one payment's path through all services | `TraceContext.java` | Optional |
| Testcontainers | Gives the tests a real PostgreSQL and Kafka | any `*Test.java` | Optional |
| k6 | Sends many transfers at once and measures the time | `loadtest/` | Optional |
| Toxiproxy | Breaks the connection to the bank on purpose | `scripts/failure-bank.sh` | Optional |
| Terraform and AWS | Describe the server as code. Not deployed yet | `infra/terraform`, `docs/DEPLOY.md` | Optional until the deploy |
| Caddy | HTTPS on the server | `infra/caddy` | Optional |

## Reading order

Each step is roughly one to three half-hour sessions. Do them in order: every step uses the one before.

### 1. See it work
Run `make up`, open http://localhost:8080, make two accounts and send money between them. Then open
http://localhost:9411 (Zipkin) and find your payment.
- Read: [ARCHITECTURE.md](ARCHITECTURE.md), the picture and the "Rules" only.
- You understand it when you can draw the services from memory.

### 2. Java and Spring basics
- Read the code: `TransferController`, then `AccountController`.
- Read about it: [Building a RESTful web service](https://spring.io/guides/gs/rest-service),
  [Accessing data with JPA](https://spring.io/guides/gs/accessing-data-jpa).
- Questions: What is dependency injection? What does `@Transactional` do? What happens on an exception?

### 3. One small transfer, line by line
`TransferController.send` → `TransferService.send` → `create` → `Ledger.move` → `Outbox.publish`.
- Read about it: [Stripe on idempotency](https://stripe.com/blog/idempotency).
- Questions: The phone loses its connection after paying. What happens on the retry? What if both requests
  arrive at the same moment?

### 4. The ledger, the most important part
- Read the code: `V2__wallet.sql`, `Ledger`, `ReconciliationService`, then `TransferTest`.
- Read: [decision 2](decisions/0002-changing-balances.md), which includes a bug that really lost money.
- Read about it: PostgreSQL docs, [Explicit locking](https://www.postgresql.org/docs/current/explicit-locking.html)
  (row locks and deadlocks) and [Transaction isolation](https://www.postgresql.org/docs/current/transaction-iso.html).
- Questions: Why two entries for each movement? Why always lock the smaller id first? Why does the audit need
  REPEATABLE READ?

### 5. Kafka, the outbox and the inbox
- Read the code: `Outbox`, `OutboxRelay`, `Inbox`, `KafkaConfig`, `DeadLetterEndpoint`.
- Read: [decision 3](decisions/0003-outbox-and-inbox.md).
- Read about it: [Kafka introduction](https://kafka.apache.org/intro),
  [the outbox pattern](https://microservices.io/patterns/data/transactional-outbox.html).
- Questions: Why not send to Kafka directly? What if the same event arrives twice? What is a partition key?

### 6. The two sagas
- Read the code: `Withdrawal` (the steps), `WithdrawalService` in both services, `RecoveryJob`.
- Read: decisions [1](decisions/0001-instant-and-reviewed-transfers.md) and
  [4](decisions/0004-saga-for-withdrawals.md).
- Read about it: [the saga pattern](https://microservices.io/patterns/data/saga.html).
- Questions: The service dies after the bank paid but before we saved it. What happens?

### 7. Security
- Read the code: `AuthService`, `JwtKeys`, `SecurityConfig`, `WebhookSignature`.
- Read: [decision 5](decisions/0005-tokens.md).
- Read about it: [Introduction to JWT](https://jwt.io/introduction).
- Questions: Why RS256 and not HS256? How do you log someone out? Why check the webhook's signature?

### 8. Rate limiter and fraud check
- Read the code: `RateLimitConfig`, `VelocityCounter`, `FraudService`.
- Questions: Token bucket or sliding window, and why did we use one of each? Why Redis and not a Java map?

### 9. The AI assistant
- Read the code: `GeminiEngine`, `GeminiTools`, `AmountCheck`, `GeminiEval`.
- Read: [decision 6](decisions/0006-ai-assistant.md).
- Read about it: [Function calling](https://ai.google.dev/gemini-api/docs/function-calling).
- Questions: What is prompt injection? How do you know that the answers are any good?

### 10. Docker, CI/CD and running it for real
- Read: `Dockerfile`, `docker-compose.yml`, `ci.yml`, [DEPLOY.md](DEPLOY.md).
- Run `make failure-demo` and `make loadtest`, and explain what you see.
- Questions: What happens between `git push` and the new version running? How do you go back?

## Part two: the advanced features

Start these when steps 1 to 10 are done. They build on the ledger (step 4) and the withdrawal saga (step 6). The
hours are a guess, and include answering the questions out loud.

### 11. The circuit breaker (about 2 hours)
- Read the code, in this order: `CircuitBreakerConfiguration` (the picture and seven settings), `BankClient`,
  `BankCaller`, the first lines of `RecoveryJob`, then `BankCircuitBreakerTest`.
- Read about it: [Circuit breaker](https://martinfowler.com/bliki/CircuitBreaker.html), and Resilience4j's
  [CircuitBreaker page](https://resilience4j.readme.io/docs/circuitbreaker).
- Questions: What does the user see while it is open? Where is their payment meanwhile? Why does a 404 not count as
  a failure? Why is there a breaker for the bank and none for fraud-service?

### 12. The two failure tests (about 2 hours)
- Run `make failure-bank` and `make failure-kafka`, and read the scripts next to the output.
- Read the code again: `BankCaller`, `RecoveryJob`, `OutboxRelay`.
- Questions: The bank got our request, but its answer was lost. Why is sending a new payout dangerous, and why is
  ours safe? Kafka is down: why do payments still work? How could an event be sent twice, and why does Bob still get one
  notification?

### 13. Bank reconciliation (about 7 hours)
- Run `make bank-reconciliation` first.
- Read, in this order: `Mishap` and `SettlementService` in mock-bank (how the file is made), `V3__settlement.sql` in
  payment-service, then `SettlementLine`, `Difference`, `SettlementService`, and `SettlementRepository` last. Then
  `SettlementTest`, which has one test for each kind of difference.
- Read: "Bank reconciliation" in [ARCHITECTURE.md](ARCHITECTURE.md).
- Questions: The audit is green. How can we still have lost money? Which differences do we repair by ourselves, and
  what is the rule? Why wait for a second file before worrying? What happens if we crash halfway through a file?

### 14. Splitting a busy wallet (about 7 hours, after you rewrote `Ledger.move`)
- Read, in this order: `V3__shards.sql`, `WalletShards` (slowly), `ShardSweepJob`, the parts of `TransferService`
  and `WithdrawalService` that use `shards`, then `WalletShardsTest`.
- Read: section 7 of [BENCHMARKS.md](BENCHMARKS.md), to see what it gains and when it gains nothing.
- Questions: Why do 500 payments to one shop queue, even with more servers? Why can a sweep and a payment never
  deadlock? The shop has ₹10,000, all of it in shards, and spends ₹6,000. What happens, step by step? Why isn't every
  wallet split?

### 15. The performance study (about 5 hours)
- Read [BENCHMARKS.md](BENCHMARKS.md) sections 5 to 8, then `scripts/benchmarks.sh` and `loadtest/throughput.js`.
- Run `make explain`, and find the difference between plans 5a and 5b.
- Run `./scripts/benchmarks.sh "normal pool-40" 1` on your laptop and compare with our numbers.
- Read about it: [About pool sizing](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing).
- Questions: Why don't more database connections make it faster? What was the real limit, and how do you know? What
  did you try that didn't help?

There are no decision records for steps 11 to 15 yet. Writing them is the best test of whether you understood: what was
the problem, what did we choose, what else was possible, what does it cost?

## Not in this project, on purpose

- **Kubernetes.** Compose is enough for one machine. Know what it would add: several machines, automatic
  replacement of dead containers, and scaling.
- **Service mesh, Kafka Streams, GraphQL.** They would solve problems this project doesn't have.
