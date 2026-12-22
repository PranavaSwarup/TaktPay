package com.taktpay.fraud;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** What a sender normally does. */
@Entity
@Table(name = "sender_stats")
public class SenderStats {

    @Id
    private UUID senderId;
    private long transferCount;
    private long totalPaise;

    protected SenderStats() {
        // JPA needs an empty constructor
    }

    public long getTransferCount() {
        return transferCount;
    }

    public long averagePaise() {
        return totalPaise / transferCount;
    }
}
