package com.taktpay.payment.bank;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code taktpay.bank} settings from application.yml. */
@ConfigurationProperties("taktpay.bank")
public record BankProperties(String url, String webhookUrl, String webhookSecret) {}
