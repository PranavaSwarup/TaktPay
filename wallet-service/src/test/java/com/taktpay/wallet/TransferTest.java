package com.taktpay.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taktpay.common.events.Event;
import com.taktpay.wallet.transfer.Transfer;
import com.taktpay.wallet.transfer.TransferStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TransferTest extends WalletTestBase {

    private static final long LARGE = 1_000_000; // the review threshold

    @AfterEach
    void booksMustAlwaysBalance() {
        assertThat(reconciliation.run()).satisfies(report -> assertThat(report.ok()).as("%s", report).isTrue());
    }

    @Test
    void smallTransferCompletesAtOnce() {
        String bob = newHandle();
        UUID alice = newUser(newHandle(), 10_000);
        UUID bobId = newUser(bob, 0);

        Transfer transfer = transfers.send(alice, bob, 4_000, "lunch", "k1");

        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(balanceOf(alice)).isEqualTo(6_000);
        assertThat(balanceOf(bobId)).isEqualTo(4_000);
        assertThat(eventCount("TransferCompleted", transfer.getId())).isEqualTo(1);
    }

    @Test
    void cannotSpendMoreThanTheBalance() {
        String bob = newHandle();
        UUID alice = newUser(newHandle(), 100);
        newUser(bob, 0);

        assertThatThrownBy(() -> transfers.send(alice, bob, 101, null, "k1")).hasMessageContaining("Not enough");
        assertThat(balanceOf(alice)).isEqualTo(100);
        assertThat(transfers.findLatest(alice, 10)).isEmpty();
    }

    @Test
    void retryWithTheSameKeyPaysOnce() {
        String bob = newHandle();
        UUID alice = newUser(newHandle(), 10_000);
        newUser(bob, 0);

        Transfer first = transfers.send(alice, bob, 1_000, null, "k1");
        Transfer second = transfers.send(alice, bob, 1_000, null, "k1");

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(balanceOf(alice)).isEqualTo(9_000);
        assertThatThrownBy(() -> transfers.send(alice, bob, 2_000, null, "k1")).hasMessageContaining("already used");
    }

    @Test
    void sameKeyFromManyThreadsPaysOnce() throws Exception {
        String bob = newHandle();
        UUID alice = newUser(newHandle(), 10_000);
        UUID bobId = newUser(bob, 0);

        List<Transfer> results = inParallel(30, i -> transfers.send(alice, bob, 1_000, null, "same-key"));

        assertThat(results).extracting(Transfer::getId).containsOnly(results.getFirst().getId());
        assertThat(balanceOf(bobId)).isEqualTo(1_000);
    }

    /** Alice has money for 10 payments and 50 arrive together. Exactly 10 may succeed. */
    @Test
    void parallelTransfersCannotOverspend() throws Exception {
        String bob = newHandle();
        UUID alice = newUser(newHandle(), 10_000);
        UUID bobId = newUser(bob, 0);

        List<Boolean> succeeded = inParallel(50, i -> {
            try {
                transfers.send(alice, bob, 1_000, null, "k" + i);
                return true;
            } catch (RuntimeException e) {
                assertThat(e).hasMessageContaining("Not enough");
                return false;
            }
        });

        assertThat(succeeded).filteredOn(ok -> ok).hasSize(10);
        assertThat(balanceOf(alice)).isZero();
        assertThat(balanceOf(bobId)).isEqualTo(10_000);
    }

    /** Everyone pays everyone at the same time. Without the lock order this would deadlock. */
    @Test
    void transfersInAllDirectionsDoNotDeadlockOrLoseMoney() throws Exception {
        List<String> handles = List.of(newHandle(), newHandle(), newHandle(), newHandle());
        List<UUID> users = handles.stream().map(handle -> newUser(handle, 100_000)).toList();

        inParallel(500, i -> {
            int from = ThreadLocalRandom.current().nextInt(4);
            int to = (from + 1 + ThreadLocalRandom.current().nextInt(3)) % 4;
            return transfers.send(users.get(from), handles.get(to), 10, null, "k" + i);
        });

        assertThat(users.stream().mapToLong(this::balanceOf).sum()).isEqualTo(400_000);
    }

    @Test
    void largeTransferWaitsForApproval() {
        String bob = newHandle();
        UUID alice = newUser(newHandle(), LARGE);
        UUID bobId = newUser(bob, 0);

        Transfer transfer = transfers.send(alice, bob, LARGE, null, "k1");
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.PENDING_REVIEW);
        assertThat(balanceOf(alice)).isZero();
        assertThat(balanceOf(bobId)).isZero(); // the money is in HOLDS

        transfers.applyReview(new Event.TransferReviewed(transfer.getId(), true, 5, "ok"));
        assertThat(balanceOf(bobId)).isEqualTo(LARGE);
        assertThat(transfers.find(transfer.getId(), alice).getStatus()).isEqualTo(TransferStatus.COMPLETED);
    }

    @Test
    void rejectedTransferIsRefundedAndALateApprovalIsIgnored() {
        String bob = newHandle();
        UUID alice = newUser(newHandle(), LARGE);
        UUID bobId = newUser(bob, 0);
        Transfer transfer = transfers.send(alice, bob, LARGE, null, "k1");

        transfers.expireReview(transfer.getId());
        transfers.applyReview(new Event.TransferReviewed(transfer.getId(), true, 5, "ok"));

        assertThat(balanceOf(alice)).isEqualTo(LARGE);
        assertThat(balanceOf(bobId)).isZero();
        assertThat(transfers.find(transfer.getId(), alice).getStatus()).isEqualTo(TransferStatus.REJECTED);
    }

    private interface Task<T> {
        T run(int index) throws Exception;
    }

    private static <T> List<T> inParallel(int count, Task<T> task) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(32)) {
            List<Callable<T>> calls = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int index = i;
                calls.add(() -> task.run(index));
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : pool.invokeAll(calls)) {
                results.add(future.get());
            }
            return results;
        }
    }
}
