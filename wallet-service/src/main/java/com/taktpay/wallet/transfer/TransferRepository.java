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

    /**
     * Two questions instead of one "sender = me or receiver = me". Each question has an index that already holds
     * the newest first, so PostgreSQL stops after a few rows. For the "or" it had to read and sort all transfers of
     * a busy shop. docs/BENCHMARKS.md has both plans.
     */
    @Query(nativeQuery = true, value = """
            select * from (
                (select * from transfers where sender_id = :userId order by created_at desc limit :limit)
                union all
                (select * from transfers where receiver_id = :userId order by created_at desc limit :limit)
            ) latest
            order by created_at desc limit :limit""")
    List<Transfer> findLatest(UUID userId, int limit);

    /** Locked, because a fraud decision and the timeout job could try to finish the same transfer. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transfer t where t.id = :id")
    Optional<Transfer> lockById(UUID id);

    @Query("select t.id from Transfer t where t.status = PENDING_REVIEW and t.createdAt < :before")
    List<UUID> findIdsWaitingSince(Instant before);
}
