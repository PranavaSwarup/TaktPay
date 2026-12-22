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

The times are long because 1,000 requests arrive together and wait in line for 10 database connections. That is
the point of this test: correct under pressure, not fast.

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

k6 prints a rate that also counts the warm-up time. We divide the measured requests by the 30 measured seconds.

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
