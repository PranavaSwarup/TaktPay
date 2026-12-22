package com.taktpay.wallet.withdrawal;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface WithdrawalHoldRepository extends JpaRepository<WithdrawalHold, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from WithdrawalHold h where h.withdrawalId = :id")
    Optional<WithdrawalHold> lockById(UUID id);
}
