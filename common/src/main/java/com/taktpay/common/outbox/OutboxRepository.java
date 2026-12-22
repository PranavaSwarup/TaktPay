package com.taktpay.common.outbox;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface OutboxRepository extends JpaRepository<OutboxMessage, Long> {

    List<OutboxMessage> findTop200BySentAtIsNullOrderById();

    long countBySentAtIsNull();

    /** Only one copy of a service may relay at a time, otherwise events could overtake each other. */
    @Query(value = "select pg_try_advisory_xact_lock(727001)", nativeQuery = true)
    boolean tryRelayLock();

    @Modifying
    @Query("update OutboxMessage m set m.sentAt = :now where m.id in :ids")
    void markSent(List<Long> ids, Instant now);

    @Modifying
    @Query("delete from OutboxMessage m where m.sentAt < :before")
    int deleteSentBefore(Instant before);
}
