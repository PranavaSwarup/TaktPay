package com.taktpay.payment.topup;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface TopUpRepository extends JpaRepository<TopUp, UUID> {

    /**
     * Returns 1 when the row is new and 0 when this user already used the key. When two identical requests
     * arrive at the same moment, the database lets exactly one of them insert.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            insert into topups (id, user_id, idempotency_key, amount_paise, status, created_at, updated_at)
            values (:id, :userId, :key, :amountPaise, 'PENDING', now(), now())
            on conflict (user_id, idempotency_key) do nothing""")
    int insertIfNew(UUID id, UUID userId, String key, long amountPaise);

    Optional<TopUp> findByUserIdAndIdempotencyKey(UUID userId, String key);

    Optional<TopUp> findByIdAndUserId(UUID id, UUID userId);

    /** SELECT ... FOR UPDATE: if two webhooks arrive together, the second waits for the first to commit. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from TopUp p where p.id = :id")
    Optional<TopUp> findAndLock(UUID id);

    List<TopUp> findTop50ByStatusAndUpdatedAtBeforeOrderByUpdatedAt(TopUp.Status status, Instant cutoff);
}
