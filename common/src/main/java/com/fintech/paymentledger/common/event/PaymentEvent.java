package com.fintech.paymentledger.common.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Integration event emitted by the payment layer and consumed by the ledger layer. */
public record PaymentEvent(
        String eventId,
        Type type,
        String tenantId,
        UUID paymentId,
        String orderId,
        String merchantId,
        BigDecimal amount,
        String currency,
        /** Business key of the ledger transaction this event must produce; drives idempotency. */
        String transactionId,
        Instant occurredAt) {

    public enum Type { CAPTURED, REFUNDED }

    public static PaymentEvent of(Type type, String tenantId, UUID paymentId, String orderId, String merchantId,
                                  BigDecimal amount, String currency, String transactionId) {
        return new PaymentEvent(UUID.randomUUID().toString(), type, tenantId, paymentId, orderId, merchantId,
                amount, currency, transactionId, Instant.now());
    }
}

