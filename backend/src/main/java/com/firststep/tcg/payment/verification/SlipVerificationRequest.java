package com.firststep.tcg.payment.verification;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Internal-only input built from the locked server order and private slip. */
public record SlipVerificationRequest(long paymentId, long orderId, String requestKey,
        BigDecimal expectedAmount, String expectedReceiverId, String receiverConfigVersion,
        String contentType, byte[] slip) {
    public SlipVerificationRequest {
        if (paymentId <= 0 || orderId <= 0) throw new IllegalArgumentException("Positive IDs required");
        requestKey = BankTransactionKey.text(requestKey, 100);
        expectedReceiverId = BankTransactionKey.text(expectedReceiverId, 100);
        receiverConfigVersion = BankTransactionKey.text(receiverConfigVersion, 64);
        expectedAmount = money(expectedAmount);
        if (!"image/jpeg".equals(contentType) && !"image/png".equals(contentType)) {
            throw new IllegalArgumentException("Unsupported private slip type");
        }
        if (slip == null || slip.length == 0 || slip.length > 5 * 1024 * 1024) {
            throw new IllegalArgumentException("Invalid private slip size");
        }
        slip = slip.clone();
    }

    static BigDecimal money(BigDecimal amount) {
        if (amount == null || amount.signum() < 0) throw new IllegalArgumentException("Invalid amount");
        try { amount = amount.setScale(2, java.math.RoundingMode.UNNECESSARY); }
        catch (ArithmeticException ex) { throw new IllegalArgumentException("Invalid amount precision"); }
        if (amount.precision() > 30) throw new IllegalArgumentException("Invalid amount precision");
        return amount;
    }

    @Override public byte[] slip() { return slip.clone(); }
    public String slipSha256() { return hash(slip); }

    /** Same key must describe exactly the same payment, expected data and image. */
    public String fingerprint(String provider) {
        provider = BankTransactionKey.text(provider, 64);
        StringBuilder text = new StringBuilder();
        for (String part : new String[]{provider, Long.toString(paymentId), Long.toString(orderId),
                expectedAmount.toPlainString(), expectedReceiverId, receiverConfigVersion, contentType, slipSha256()}) {
            text.append(part.length()).append(':').append(part);
        }
        return hash(text.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException("SHA-256 unavailable", ex); }
    }

    @Override public String toString() { return "SlipVerificationRequest[redacted]"; }
}
