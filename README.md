# TaktPay

A digital wallet built from microservices, like a small UPI app. Add money from a bank, send it to a handle, withdraw
it, and ask an AI assistant where it went.

The interesting part is what happens when things go wrong: two payments at the same moment, a lost connection, a
service that dies halfway. **No money may be lost, created or paid twice, and the project proves it with tests you can
run.**

![Dashboard](docs/images/dashboard.png)

## Try it

You need Docker, Java 21, Maven, `make` and `jq`. It uses about 4 GB of memory.

```bash
make up             # build and start everything, then open http://localhost:8080
make smoke-test     # try every feature
make loadtest       # 1,000 transfers at the same moment
make failure-demo   # kill the wallet service in the middle of payments
make failure-bank   # break the connection to the bank during withdrawals
make failure-kafka  # kill Kafka during payments
make bank-reconciliation  # find what differs from the bank's file
```

An amount ending in 99 paise, such as ₹100.99, always fails at the pretend bank. That is how you see a refund.

## How it works

```mermaid
flowchart LR
    Browser --> GW[gateway]
    GW --> US[user-service]
    GW --> WS[wallet-service<br/>double-entry ledger]
    GW --> PS[payment-service<br/>withdrawal saga]
    GW --> NS[notification-service]
    GW --> AS[assistant-service]
    PS <--> MB[mock-bank]
    AS --> Gemini
    US & WS & PS <--> K{{Kafka}}
    K <--> FS[fraud-service]
    K --> NS & AS
```

| What could go wrong | What TaktPay does |
|---|---|
| Two payments spend the same rupee | One atomic SQL update per balance, always in the same lock order |
| The app retries after a lost connection | Idempotency keys: the second request returns the first result |
| A service crashes before telling the others | Transactional outbox: the event is saved together with the money |
| Kafka delivers an event twice | Inbox table: each event id takes effect once |
| The bank fails after the money was set aside | Saga with compensation: the money goes back |
| A webhook never arrives, or arrives twice | A recovery job asks the bank; repeated webhooks do nothing |
| The bank is slow or down | A circuit breaker stops calling it for a while; payments wait and continue later |
| The bank's records differ from ours | A daily reconciliation with the bank's file: repairs what is safe, asks a person about the rest |
| 500 people pay one shop at once | Its wallet can be split into shards, so payments don't queue for one row |
| Kafka is down | Payments go on; events wait in the outbox |
| A message can't be handled | Dead-letter topic, an alert, and `make replay-dead-letters` |
| A bug changes a balance anyway | An audit recomputes every balance from the ledger and raises an alert |
| The AI makes up an amount | Amounts that aren't in the data are caught, and the answer is thrown away |

**Stack:** Java 21, Spring Boot 4, Spring Cloud Gateway, PostgreSQL, Kafka, Redis, Docker, GitHub Actions, Prometheus,
Grafana, Zipkin, Terraform (AWS), Gemini.

## Measured

- 1,000 simultaneous transfers: all succeed, and the total stays exact.
- wallet-service killed during 100 payments: all complete after the restart, and nobody pays twice.
- The bank connection broken during 20 withdrawals: all end the same way on both sides. Kafka killed during 100
  payments: none fails, and every event arrives exactly once afterwards.
- About 30% more transfers per second after redesigning how the ledger changes balances, and 28% more from tracing 1
  request in 10. More database connections and virtual threads did not help, and we show why.
- One shop paid by everyone: 2.8 times the speed with 16 shards when commits are slow (simulated), little gain when they are fast.

[BENCHMARKS.md](docs/BENCHMARKS.md) has every number, its command and its limits.

![Grafana during a load test and the failure demo](docs/images/grafana.png)

## Read more

- [Architecture](docs/ARCHITECTURE.md): services, API, events, settings
- [Design decisions](docs/decisions): what we chose, what we gave up, and one bug that really lost money
- [The stack, and what to read](docs/STACK_AND_READING.md)
- [Deploying to AWS](docs/DEPLOY.md)

## Working on the code

```bash
make infra                                     # only databases, Kafka and monitoring
mvn -pl common install -DskipTests             # once, and again when common changes
mvn -pl wallet-service spring-boot:run         # run one service from the terminal or your IDE
make test                                      # all tests; they start real databases in Docker
```

Grafana is at http://localhost:3000 (admin / admin), Prometheus at http://localhost:9090, and Zipkin at
http://localhost:9411.

To use Gemini, copy `.env.example` to `.env` and set `GEMINI_API_KEY`. Without a key, a simple rules engine answers.
