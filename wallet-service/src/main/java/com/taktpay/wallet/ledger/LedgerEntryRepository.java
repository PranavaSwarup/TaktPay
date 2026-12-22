package com.taktpay.wallet.ledger;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    @Query("""
            select new com.taktpay.wallet.ledger.LedgerEntryView(
                e.id, t.kind, e.amountPaise, e.balanceAfterPaise, e.createdAt)
            from LedgerEntry e join LedgerTransaction t on t.id = e.transactionId
            where e.accountId = :accountId
            order by e.id desc
            limit :limit
            """)
    List<LedgerEntryView> findLatest(UUID accountId, int limit);
}
