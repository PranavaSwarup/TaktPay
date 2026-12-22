package com.taktpay.common.events;

/** Kafka topic names. Each topic is written by exactly one service. */
public final class Topics {
    public static final String USER_EVENTS = "user.events";       // written by user-service
    public static final String WALLET_EVENTS = "wallet.events";   // written by wallet-service
    public static final String PAYMENT_EVENTS = "payment.events"; // written by payment-service
    public static final String FRAUD_EVENTS = "fraud.events";     // written by fraud-service

    private Topics() {
    }
}
