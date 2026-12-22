# 3. Events go through an outbox table and an inbox table

**Problem.** After a transfer, wallet-service must save to PostgreSQL and send to Kafka. These are two
systems, so a crash in between leaves them disagreeing. Sending first is no better: then other services hear
about a transfer that was never saved.

**Decision.** Save the event in an `outbox` table in the same transaction as the money. A background job
sends it to Kafka and marks it sent. If the job crashes after sending but before marking, the event is sent
again. So each consumer writes the event id to a `processed_events` table, in the same transaction as its own
work, and skips ids it has already seen.

The result: delivered at least once, with the effect of exactly once.

**What we give up.** Events arrive up to 0.2 seconds later, and every event costs extra database writes.

**Other options.** Debezium reads the database's own log instead of polling a table. It is faster, but it is
one more system to run. Kafka transactions only cover Kafka, not PostgreSQL.
