package com.taktpay.wallet.transfer;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface TransferRepository extends JpaRepository<Transfer, UUID> {

    Optional<Transfer> findBySenderIdAndIdempotencyKey(UUID senderId, String idempotencyKey);

    @Query("select t from Transfer t where t.senderId = :userId or t.receiverId = :userId order by t.createdAt desc limit :limit")
    List<Transfer> findLatest(UUID userId, int limit);

    /** Locked, because a fraud decision and the timeout job could try to finish the same transfer. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transfer t where t.id = :id")
    Optional<Transfer> lockById(UUID id);

    @Query("select t.id from Transfer t where t.status = PENDING_REVIEW and t.createdAt < :before")
    List<UUID> findIdsWaitingSince(Instant before);
}
