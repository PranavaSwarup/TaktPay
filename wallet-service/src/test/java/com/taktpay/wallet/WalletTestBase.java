package com.taktpay.wallet;

import com.taktpay.common.events.Event;
import com.taktpay.common.events.EventCodec;
import com.taktpay.wallet.account.Account;
import com.taktpay.wallet.account.AccountRepository;
import com.taktpay.wallet.ledger.Ledger;
import com.taktpay.wallet.ledger.LedgerKind;
import com.taktpay.wallet.reconciliation.ReconciliationService;
import com.taktpay.wallet.transfer.TransferService;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Starts a real PostgreSQL and a real Kafka in Docker, once for all wallet tests. */
@SpringBootTest
abstract class WalletTestBase {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.1");

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @Autowired AccountRepository accounts;
    @Autowired TransferService transfers;
    @Autowired ReconciliationService reconciliation;
    @Autowired Ledger ledger;
    @Autowired EventCodec codec;
    @Autowired TransactionTemplate transaction;
    @Autowired JdbcClient jdbc;

    /** Opens a wallet with some money in it and returns the user id. */
    UUID newUser(String handle, long balancePaise) {
        Account account = accounts.save(Account.forUser(UUID.randomUUID(), handle));
        if (balancePaise > 0) {
            transaction.executeWithoutResult(tx -> ledger.move(
                    LedgerKind.TOP_UP, UUID.randomUUID(), Account.BANK, account.getId(), balancePaise));
        }
        return account.getUserId();
    }

    static String newHandle() {
        return "u" + UUID.randomUUID().toString().substring(0, 8);
    }

    long balanceOf(UUID userId) {
        return accounts.findByUserId(userId).orElseThrow().getBalancePaise();
    }

    String messageOf(Event event) {
        return codec.write(UUID.randomUUID(), event);
    }

    long eventCount(String type, UUID key) {
        return jdbc.sql("select count(*) from outbox where message_key = ? and body like ?")
                .params(key.toString(), "%\"" + type + "\"%").query(Long.class).single();
    }
}
