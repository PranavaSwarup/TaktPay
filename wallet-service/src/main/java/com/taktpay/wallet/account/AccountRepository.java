package com.taktpay.wallet.account;

import jakarta.persistence.LockModeType;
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
     * Locks the row until the transaction ends (SELECT ... FOR UPDATE), so that nobody can change the balance
     * between our check and what we do next.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.userId = :userId")
    Optional<Account> lockByUserId(UUID userId);
}
