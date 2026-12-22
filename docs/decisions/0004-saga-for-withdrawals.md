# 4. A saga for withdrawals, but not for transfers

**Problem.** A withdrawal changes our wallet database and the bank. No single database transaction covers
both.

**Decision.** payment-service leads the withdrawal through steps: hold the money, ask the bank, then either
finish or give the money back. Giving it back is the *compensation*. The current step is saved in the
`withdrawals` table, so after a crash a recovery job asks the bank what happened and continues.

A small transfer between two users needs no saga. Both balances are in the same database, so an ordinary
transaction does the job and is simpler. Splitting it into steps would only create problems to solve.

**What we give up.** For a second or two the money is in neither place the user can see. We show it as
"in progress".

**Why one service leads.** The other style, where each service reacts to the previous one, has no single place
that knows how far a withdrawal is. We use that style for the fraud check, which has just two steps.

**Two-phase commit** would need the bank to join our database transaction and to keep locks while waiting for
us. No bank offers that.
