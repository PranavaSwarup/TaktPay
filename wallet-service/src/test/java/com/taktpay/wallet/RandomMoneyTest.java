package com.taktpay.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import com.taktpay.common.events.Event;
import com.taktpay.common.web.ApiException;
import com.taktpay.wallet.events.WalletEventListener;
import com.taktpay.wallet.transfer.Transfer;
import com.taktpay.wallet.transfer.TransferStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The other tests check cases we thought of. This one looks for cases we didn't: 8 threads do random things
 * at the same time, with every event delivered once or twice, and afterwards the money must still add up.
 *
 * <p>If it fails, the message contains the seed. Put that seed in the code to get the same random choices again.
 */
class RandomMoneyTest extends WalletTestBase {

    private static final int THREADS = 8;
    private static final int ACTIONS_PER_THREAD = 60;
    private static final long START = 3_000_000;

    @Autowired WalletEventListener listener;

    private final List<String> handles = new ArrayList<>();
    private final List<UUID> users = new ArrayList<>();
    private final AtomicLong paidOutToBank = new AtomicLong();
    private final AtomicLong toppedUp = new AtomicLong();

    @RepeatedTest(5)
    void moneyIsNeverLostOrCreated() throws Exception {
        long seed = System.nanoTime();
        for (int i = 0; i < 5; i++) {
            handles.add(newHandle());
            users.add(newUser(handles.get(i), START));
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            List<Future<?>> threads = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                Random random = new Random(seed + t);
                threads.add(pool.submit(() -> {
                    for (int i = 0; i < ACTIONS_PER_THREAD; i++) {
                        doSomething(random);
                    }
                }));
            }
            for (Future<?> thread : threads) {
                thread.get();
            }
        }

        long total = users.stream().mapToLong(this::balanceOf).sum();
        assertThat(total).as("total money, seed %d", seed)
                .isEqualTo(5 * START + toppedUp.get() - paidOutToBank.get());
        assertThat(users).as("no negative balance, seed %d", seed).allMatch(user -> balanceOf(user) >= 0);
        assertThat(reconciliation.run()).satisfies(report ->
                assertThat(report.ok()).as("%s, seed %d", report, seed).isTrue());
    }

    private void doSomething(Random random) {
        int from = random.nextInt(users.size());
        int to = (from + 1 + random.nextInt(users.size() - 1)) % users.size();
        switch (random.nextInt(4)) {
            case 0 -> transfer(random, from, to, 1 + random.nextInt(900_000));             // completes at once
            case 1 -> transfer(random, from, to, 1_000_000 + random.nextInt(1_000_000));   // needs a review
            case 2 -> withdraw(random, users.get(from), 1 + random.nextInt(1_500_000));
            default -> {
                long amount = 1 + random.nextInt(100_000);
                deliver(random, new Event.TopUpSucceeded(UUID.randomUUID(), users.get(from), amount));
                toppedUp.addAndGet(amount);
            }
        }
    }

    private void transfer(Random random, int from, int to, long amount) {
        String key = UUID.randomUUID().toString();
        Transfer transfer;
        try {
            transfer = transfers.send(users.get(from), handles.get(to), amount, null, key);
        } catch (ApiException e) {
            assertThat(e.getCode()).isEqualTo("INSUFFICIENT_FUNDS");
            return;
        }
        if (random.nextBoolean()) {
            transfers.send(users.get(from), handles.get(to), amount, null, key); // the client retries
        }
        if (transfer.getStatus() == TransferStatus.PENDING_REVIEW) {
            deliver(random, new Event.TransferReviewed(transfer.getId(), random.nextBoolean(), 50, "random"));
        }
    }

    private void withdraw(Random random, UUID user, long amount) {
        UUID id = UUID.randomUUID();
        deliver(random, new Event.WithdrawalRequested(id, user, amount));
        if (eventCount("WithdrawalHeld", id) == 0) {
            return; // refused: not enough money
        }
        if (random.nextBoolean()) {
            deliver(random, new Event.WithdrawalPayoutSucceeded(id));
            paidOutToBank.addAndGet(amount);
        } else {
            deliver(random, new Event.WithdrawalPayoutFailed(id, "random"));
        }
    }

    /** Kafka promises "at least once", so sometimes the same message arrives again. */
    private void deliver(Random random, Event event) {
        String message = messageOf(event);
        listener.onMessage(message);
        if (random.nextBoolean()) {
            listener.onMessage(message);
        }
    }
}
