package com.fintech.paymentledger.payment.domain;

import java.util.EnumSet;
import java.util.Set;

/** Payment lifecycle state machine. Every status change must go through {@link #canTransitionTo}. */
public enum PaymentStatus {
    INITIATED, AUTHORIZED, CAPTURED, REFUNDED, SETTLED, FAILED, EXPIRED;

    public Set<PaymentStatus> allowedNext() {
        return switch (this) {
            case INITIATED -> EnumSet.of(AUTHORIZED, FAILED, EXPIRED);
            case AUTHORIZED -> EnumSet.of(CAPTURED, FAILED, EXPIRED);
            case CAPTURED -> EnumSet.of(REFUNDED, SETTLED);
            // REFUNDED -> REFUNDED models additional partial refunds
            case REFUNDED -> EnumSet.of(REFUNDED, SETTLED);
            case SETTLED, FAILED, EXPIRED -> EnumSet.noneOf(PaymentStatus.class);
        };
    }

    public boolean canTransitionTo(PaymentStatus next) {
        return allowedNext().contains(next);
    }
}

