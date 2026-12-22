package com.taktpay.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taktpay.common.events.Event;
import com.taktpay.common.web.ApiException;
import com.taktpay.wallet.events.WalletEventListener;
import com.taktpay.wallet.ledger.LedgerEntryView;
import com.taktpay.wallet.ledger.LedgerKind;
import com.taktpay.wallet.shard.WalletShards;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** One busy shop whose wallet is split into 16 shards. */
class WalletShardsTest extends WalletTestBase {

    @Autowired WalletShards shards;
    @Autowired WalletEventListener listener;

    private final String shopHandle = newHandle();
    private UUID shop;

    @BeforeEach
    void openShop() {
        shop = newUser(shopHandle, 0);
        shards.split(shopHandle, 16);
    }

    @Test
    void manyPeoplePayOneShopWhileTheSweepsRunAndTheShopSpends() throws Exception {
        List<UUID> payers = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            payers.add(newUser(newHandle(), 100_000));
        }
        String supplierHandle = newHandle();
        UUID supplier = newUser(supplierHandle, 0);

        try (ExecutorService pool = Executors.newFixedThreadPool(32)) {
            List<Future<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 500; i++) {
                UUID payer = payers.get(i % payers.size());
                tasks.add(pool.submit(() -> pay(payer, shopHandle, 1_000)));
                if (i % 25 == 0) {
                    tasks.add(pool.submit(() -> shards.sweepWalletOf(shop)));
                }
                if (i % 50 == 49) {
                    // Money flows both ways: the shop pays its supplier and refunds a customer.
                    tasks.add(pool.submit(() -> payIfPossible(shop, supplierHandle, 500)));
                    tasks.add(pool.submit(() -> payIfPossible(shop, handleOf(payer), 500)));
                }
            }
            for (Future<?> task : tasks) {
                task.get(); // a deadlock or any other error would surface here
            }
        }

        long everyone = payers.stream().mapToLong(this::balanceOf).sum() + balanceOf(supplier) + total(shop);
        assertThat(everyone).isEqualTo(100 * 100_000);
        long received = jdbc.sql("select sum(amount_paise) from transfers where receiver_id = ?").param(shop)
                .query(Long.class).single();
        assertThat(received).isEqualTo(500 * 1_000);
        assertThat(reconciliation.run().ok()).isTrue();
    }

    @Test
    void paymentsSpreadOverTheShardsAndTheBalanceIsTheirSum() {
        UUID payer = newUser(newHandle(), 100_000);
        for (int i = 0; i < 64; i++) {
            pay(payer, shopHandle, 100);
        }
        assertThat(balanceOf(shop)).as("main wallet").isZero();
        assertThat(total(shop)).isEqualTo(6_400);
        long used = jdbc.sql("select count(*) from accounts where parent_id = ? and balance_paise > 0")
                .param(accounts.findIdByUserId(shop).orElseThrow()).query(Long.class).single();
        assertThat(used).isGreaterThan(8);

        shards.sweepWalletOf(shop);
        assertThat(balanceOf(shop)).as("main wallet after the sweep").isEqualTo(6_400);
        assertThat(total(shop)).isEqualTo(6_400);

        List<LedgerEntryView> entries = shards.findLatestEntries(accounts.findByUserId(shop).orElseThrow(), 100);
        assertThat(entries).hasSize(64).allMatch(entry -> entry.kind() == LedgerKind.TRANSFER);
    }

    @Test
    void theShopCanSpendMoneyThatIsStillInShards() {
        UUID payer = newUser(newHandle(), 100_000);
        for (int i = 0; i < 10; i++) {
            pay(payer, shopHandle, 1_000);
        }
        pay(shop, handleOf(payer), 6_000);
        assertThat(total(shop)).isEqualTo(4_000);
        assertThatThrownBy(() -> pay(shop, handleOf(payer), 4_001)).isInstanceOf(ApiException.class)
                .hasMessageContaining("Not enough");
    }

    @Test
    void theShopCanWithdrawMoneyThatIsStillInShards() {
        UUID payer = newUser(newHandle(), 100_000);
        for (int i = 0; i < 10; i++) {
            pay(payer, shopHandle, 1_000);
        }
        UUID withdrawal = UUID.randomUUID();
        listener.onMessage(messageOf(new Event.WithdrawalRequested(withdrawal, shop, 10_000)));
        assertThat(eventCount("WithdrawalHeld", withdrawal)).isEqualTo(1);
        assertThat(total(shop)).isZero();
        assertThat(reconciliation.run().ok()).isTrue();
    }

    @Test
    void splittingAgainChangesNothing() {
        shards.split(shopHandle, 16);
        assertThat(jdbc.sql("select count(*) from accounts where parent_id = ?")
                .param(accounts.findIdByUserId(shop).orElseThrow()).query(Long.class).single()).isEqualTo(16);
        assertThatThrownBy(() -> shards.split(shopHandle, 8)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> shards.split(newHandle(), 8)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> shards.split(shopHandle, 1000)).isInstanceOf(ApiException.class);
    }

    private void pay(UUID from, String toHandle, long amountPaise) {
        transfers.send(from, toHandle, amountPaise, null, UUID.randomUUID().toString());
    }

    private void payIfPossible(UUID from, String toHandle, long amountPaise) {
        try {
            pay(from, toHandle, amountPaise);
        } catch (ApiException e) {
            assertThat(e.getCode()).isEqualTo("INSUFFICIENT_FUNDS");
        }
    }

    private String handleOf(UUID user) {
        return accounts.findByUserId(user).orElseThrow().getHandle();
    }

    private long total(UUID user) {
        return shards.totalBalance(accounts.findByUserId(user).orElseThrow());
    }
}
