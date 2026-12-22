# 2. How we change a balance

This is the most important code in the project, and our first version was wrong.

**Problem.** Alice has ₹100. Two payments of ₹80 arrive at the same moment. If both read "₹100" before either one
writes, both succeed, and ₹60 appears from nowhere.

## Version 1: lost money

```java
Account sender = accounts.findByUserId(senderId);   // loads the account, balance 100
...
accounts.lockAll(ids);                              // SELECT ... FOR UPDATE: wait for our turn
sender.apply(-80);                                  // still calculates with the old 100
```

This looks right, because there is a lock. But Hibernate, the library behind JPA, keeps every loaded row in a
cache for the length of the transaction. The locking query did wait and did fetch the new balance. Then
Hibernate saw that it already had this account, and gave us **the old copy**. The lock worked, and we ignored what it
protected.

The test `transfersInAllDirectionsDoNotDeadlockOrLoseMoney` caught it: 500 transfers at once, and the total was
wrong afterwards. One transfer at a time, everything looked fine.

## Version 2: correct

We added `entityManager.refresh(account)` after taking the lock, which reads the row again.

## Version 3: correct, and about 30% faster

```sql
update accounts set balance_paise = balance_paise + :amount
where id = :id and balance_paise + :amount >= 0
returning balance_paise
```

Checking and changing are now one statement. PostgreSQL locks the row while it runs, and always calculates
with the newest value. There is no copy in Java that could be old. No row returned means "not enough money".
It also needs fewer trips to the database while holding the locks. Numbers: [BENCHMARKS.md](../BENCHMARKS.md).

**Deadlocks.** A transfer changes two rows. If Alice pays Bob while Bob pays Alice, each could lock one row and wait
forever for the other. So we always change the account with the smaller id first.

**If all of this fails,** the table itself refuses a negative balance, and a database trigger refuses entries that
don't add up to zero.

**What we give up.** The ledger is plain SQL while the rest uses JPA, so there are two styles to know.

**Other options.** *Optimistic locking* (a version number, and try again on conflict) is good when conflicts are
rare. A popular shop's account has conflicts all the time, and would mostly be retrying. *SERIALIZABLE* isolation is safe too,
but it also needs a retry loop around every transaction.
