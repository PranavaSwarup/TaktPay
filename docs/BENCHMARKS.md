# Benchmarks

Every number we quote about TaktPay, with the command that produced it.

**Machine:** a cloud server with 4 virtual CPUs (Intel Xeon, 2.1 GHz) and 15 GB of memory, on December 22, 2026. PostgreSQL, Kafka, all eight services, the monitoring and the load generator shared it, so
these are "everything on one small machine" numbers. On your machine they will differ: run the commands yourself, and quote
your own.

## 1. 1,000 transfers at the same moment

Command: `make loadtest`, run twice after a restart.

| | First run (just started) | Second run (warmed up) |
|---|---|---|
| Transfers that succeeded | 1,000 of 1,000 | 1,000 of 1,000 |
| Repeated requests that paid twice | 0 of 100 | 0 of 100 |
| Money before and after | ₹5,00,000 and ₹5,00,000 | ₹5,00,000 and ₹5,00,000 |
| Time per transfer, median / p95 | 9.6 s / 15.1 s | 4.7 s / 8.8 s |

The times are long because 1,000 requests arrive together and wait in line. That is the point of this test:
correct under pressure, not fast. Section 5 looks at what exactly they wait for.

**What it found.** The first attempt crashed wallet-service. It had 448 MB of memory and up to 200 request
threads. We raised the limit to 768 MB and lowered the threads to 50: with 10 database connections, the other
150 threads could only wait.

## 2. Sustained speed, before and after the ledger change

Command: `make throughput`: 50 clients, 200 people, 45 seconds of warm-up, then 30 seconds measured. The two versions took
turns (before, after, before, after), each freshly started, on the same machine.

| | Before | After |
|---|---|---|
| Transfers per second, round 1 / round 2 | 210 / 229 | 253 / 320 |
| **Transfers per second, average** | **220** | **287 (+31%)** |
| p95 time, round 1 / round 2 | 506 / 462 ms | 428 / 334 ms |
| Median time, round 1 / round 2 | 217 / 200 ms | 182 / 144 ms |

"Before" loaded and locked the accounts with JPA, read them again, and wrote each row separately. "After" changes
each balance with one SQL statement and writes both ledger entries together, so locks are held for a shorter time.
[Decision 2](decisions/0002-changing-balances.md) has the details.

**How sure are we?** After beat before in both rounds, but the rounds differ by up to 25% from each other. So say
"about 30%", not "31.0%".

The script has been rewritten since. It still does the same thing, but ends with the audit and prints one line.

## 3. Killing wallet-service in the middle

Command: `make failure-demo`.

| | Result |
|---|---|
| Payments sent | 100, plus one withdrawal |
| Payments answered when it was killed | 41 |
| Payments that had to be repeated | 5 |
| Money lost or paid twice | ₹0 |

## 4. Memory

Command: `docker stats --no-stream`, right after `make up`: 3.3 to 3.7 GB for all 14 containers. The limits in
`docker-compose.yml` add up to about 6.3 GB, which is the most it can take.

---

# The performance study

Section 1 left a question: why did a transfer take 8.8 seconds (p95) when 1,000 arrived at once, and what would make it
faster? The obvious answer was "only 10 database connections, so allow more". It was wrong.

**How we measured.** `make benchmarks` changes one setting at a time and restarts wallet-service before each measurement.
It tries every setting once per round, for three rounds. A measurement is 25 seconds of warm-up, 20 seconds of 50 clients
sending without a pause, and then a burst of 1,000 transfers at once. Every table shows the middle value of the three rounds,
with the lowest and highest in brackets. After every measurement the audit had to be green, and it always was. Same kind of
machine as above, on the same day.

## 5. What are the requests waiting for?

**For the processor, not for the database.** During a run, `docker stats` showed about 400% in total, which is all four
CPUs. PostgreSQL used 56% and wallet-service 102%. Most of its database connections were "idle in transaction": they
had done their work and waited until Java got a turn on the CPU.

**A part of the 8.8 seconds was Java warming up.** Java compiles busy code while it runs, so the first burst after a
start is the slowest. `make loadtest` four times in a row after a restart:

| Burst after the start | 1st | 2nd | 3rd | 4th |
|---|---|---|---|---|
| p95, every request traced | 7.7 s | 4.2 s | 4.2 s | 4.0 s |
| p95, 1 in 10 requests traced | 5.5 s | 3.7 s | 2.8 s | 2.8 s |

The second burst took 8.8 s in section 1 and 4.2 s here, although nothing in between was meant to speed it up. We rent a
part of a shared machine, and its speed changes. **So only compare numbers from the same session**, never 8.8 with 4.2.

## 6. One setting at a time

| Setting | Transfers per second | p95 | p95 in the burst |
|---|---|---|---|
| **Normal:** 10 connections, every request traced | 290 (287 to 294) | 370 ms | 3.0 s |
| 5 connections | 292 (285 to 297) | 388 ms | 2.9 s |
| 20 connections | 302 (278 to 313) | 313 ms | 3.0 s |
| 40 connections | 323 (305 to 340) | 303 ms | 3.9 s |
| Virtual threads | 322 (290 to 336) | 410 ms | 3.7 s |
| **Trace 1 request in 10** | **372 (372 to 395)** | **280 ms** | **2.4 s** |

**What worked: tracing less.** About 28% more transfers per second and a 24% lower p95. A trace costs work in every
service the event passes through, and the CPU was what we were short of. In production the gateway now traces 1 request
in 10. Locally we still trace everything, because there you want to find *your* payment.

**What didn't work:**

- **More connections.** Even 5 were as good as 10. 40 gave about 11% more steady speed, but the burst got 30% worse,
  probably because 40 transactions then fight for 4 CPUs and hold their locks longer. They would also take 40 of
  PostgreSQL's 100 connections for one service. We stay at 10.
- **Virtual threads.** The median got better (119 instead of 161 ms) and the slowest requests got worse. Virtual threads
  help when threads are scarce. Here the CPU is scarce, and they don't add any. They did run correctly:
  `-Djdk.tracePinnedThreads=short` reported only 10 cases of a virtual thread blocking its carrier, 9 of them in the
  tracing library. We leave them off.

**How to calculate a pool size.** Little's law says: connections in use = transactions per second x seconds per transaction.
If each transaction needed the database for 10 ms, 300 a second would keep just 3 connections busy.

## 7. Everybody pays one shop

`SHARDS=0` against `SHARDS=16` in `loadtest/throughput.js`: 200 people pay the same shop.

| | Normal wallet | 16 shards | |
|---|---|---|---|
| Our database, on the same machine | 257 (241 to 320) per second, p95 397 ms | 347 (266 to 365) per second, p95 306 ms | the ranges overlap |
| **Commits that take 5 ms longer** | **138 (129 to 139) per second, p95 676 ms** | **392 (387 to 392) per second, p95 277 ms** | **2.8 times as many** |

A payment locks the shop's balance until it has committed. Our database writes to a disk right next to it, so a commit
is quick, the queue is short, and splitting the wallet helps only a little. We can't even be sure of the gain, because
the ranges overlap.

Production databases often copy every commit to a second machine first. We imitated that with PostgreSQL's
`commit_delay` setting, 5 ms. **This is a simulation, not a measurement of a real replica.** Now all payments
to the normal wallet queue behind each other's commit, while 16 shards let them commit side by side.

So: split a wallet when many payments per second meet a slow commit. Otherwise it only adds complexity.

(The 392 is higher than the 347 above it. Probably because, with a delay, PostgreSQL writes many commits to disk
together, which saves work.)

## 8. One slow query

Command: `make explain`. It fills a copy of the tables with 500,000 transfers, 200,000 of them to one shop, and prints
how PostgreSQL finds the rows. Four of the five queries were fine: each used an index and took under 1 ms. The list of
a shop's latest 20 transfers wasn't:

| | Before | After |
|---|---|---|
| Condition | `sender = me or receiver = me` | one query for each, combined with `union all` |
| Plan | Parallel Seq Scan of the whole table, then a sort | two Index Scans that stop after 20 rows |
| Pages read (8 kB each) | 8,705 | 7 |
| Time | 48 ms | 0.9 ms |

The right indexes were there all along. But no single index has "sender or receiver" in order of time, so PostgreSQL chose to
read everything. The fix was a different question and not another index.

## 9. Breaking the bank connection, and killing Kafka

Commands: `make failure-bank` and `make failure-kafka`.

| The connection to the bank breaks during 20 withdrawals | Result |
|---|---|
| First 10: the bank's answers get lost | The circuit breaker opened. All 10 still finished, because the bank's webhooks arrived |
| Next 10: the connection is refused | They waited in our database |
| All 20 finished | 26 seconds after the repair. A payment is retried when it has waited 30 seconds |
| Paid out / declined and refunded / different on both sides | 15 / 5 / 0 |

| Kafka is dead for 15 seconds during 100 transfers | Result |
|---|---|
| Transfers that failed | 0 |
| Events waiting when Kafka came back | 100 |
| Time until all were delivered | about 1 second after Kafka was healthy |
| Notifications Bob got | exactly 100 |

**What it found.** When payment-service was recreated, the gateway answered 503 for more than 2 minutes, although
the service was healthy. A recreated container can get a new IP address, and the gateway remembered the old one, for as long as Docker
allows: 10 minutes. Every deploy would have had this problem. Now it asks again after 5 seconds (`DnsConfig`).
