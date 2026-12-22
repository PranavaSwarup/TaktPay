package com.taktpay.payment.bank;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Proves that a webhook really came from the bank. Only we and the bank know the secret, so nobody else can
 * compute the right HMAC for a body. Without this, anyone could post "your top-up succeeded".
 */
@Component
public class WebhookSignature {

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;

    public WebhookSignature(BankProperties properties) {
        this.key = new SecretKeySpec(properties.webhookSecret().getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    public boolean isValid(byte[] rawBody, String signature) {
        if (signature == null) {
            return false;
        }
        // isEqual always takes the same time. A normal equals() stops at the first wrong character, and
        // an attacker could measure that delay to guess the signature piece by piece.
        return MessageDigest.isEqual(
                sign(rawBody).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }

    public String sign(byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(rawBody));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Java must support " + ALGORITHM, e);
        }
    }
}
