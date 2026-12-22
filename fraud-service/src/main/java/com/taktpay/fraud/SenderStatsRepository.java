package com.taktpay.fraud;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface SenderStatsRepository extends JpaRepository<SenderStats, UUID> {

    /**
     * Adds one transfer in a single SQL statement. Reading, adding in Java and saving would lose an update
     * when two transfers of the same sender are handled at the same moment.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            insert into sender_stats (sender_id, transfer_count, total_paise)
            values (:senderId, 1, :amountPaise)
            on conflict (sender_id) do update
            set transfer_count = sender_stats.transfer_count + 1,
                total_paise = sender_stats.total_paise + excluded.total_paise
            """)
    void addTransfer(UUID senderId, long amountPaise);
}
