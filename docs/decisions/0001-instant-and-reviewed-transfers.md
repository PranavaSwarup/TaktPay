# 1. Small transfers are instant, large ones wait for a fraud check

**Problem.** Every transfer could go through fraud-service first. But then each ₹20 tea payment waits for
Kafka and another service, and nobody can pay when fraud-service is down.

**Decision.** Below ₹10,000 the money moves at once, in one database transaction. From ₹10,000 up, the money
first moves to a HOLDS account, and fraud-service approves or rejects it. fraud-service still sees the small
transfers afterwards, so it knows what is normal for each user.

**What we give up.** A thief can make many small payments before anyone looks. Real banks add daily limits
for this. We also have two paths to test instead of one.

**If fraud-service is down,** small payments continue and large ones wait. After 10 minutes the sender gets
the money back.
