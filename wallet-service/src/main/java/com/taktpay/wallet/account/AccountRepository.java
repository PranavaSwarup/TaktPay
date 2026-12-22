package com.taktpay.wallet.account;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByUserId(UUID userId);

    Optional<Account> findByHandle(String handle);

    @Query("select a.id from Account a where a.userId = :userId")
    Optional<UUID> findIdByUserId(UUID userId);

    /**
     * Locks the rows until the transaction ends (SELECT ... FOR UPDATE). Anyone else who wants to change
     * the same balance has to wait, so two transfers can't both spend the same rupee.
     *
     * <p>"order by a.id" prevents deadlock. If A pays B while B pays A, both transactions lock the same
     * account first, so one waits for the other instead of each holding what the other needs.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id in :ids order by a.id")
    List<Account> lockAll(Collection<UUID> ids);
}
