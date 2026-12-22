package com.taktpay.payment;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/** The body for both a top-up and a withdrawal: between ₹1 and ₹1,00,000. */
public record PaymentRequest(@Min(100) @Max(10_000_000) long amountPaise) {}
