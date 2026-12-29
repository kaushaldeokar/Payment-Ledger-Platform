package com.fintech.paymentledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintech.paymentledger.payment.domain.PaymentStatus;
import org.junit.jupiter.api.Test;

class PaymentStatusTest {

    @Test
    void allowsHappyPath() {
        assertThat(PaymentStatus.INITIATED.canTransitionTo(PaymentStatus.AUTHORIZED)).isTrue();
        assertThat(PaymentStatus.AUTHORIZED.canTransitionTo(PaymentStatus.CAPTURED)).isTrue();
        assertThat(PaymentStatus.CAPTURED.canTransitionTo(PaymentStatus.REFUNDED)).isTrue();
        assertThat(PaymentStatus.REFUNDED.canTransitionTo(PaymentStatus.REFUNDED)).isTrue();
        assertThat(PaymentStatus.CAPTURED.canTransitionTo(PaymentStatus.SETTLED)).isTrue();
    }

    @Test
    void rejectsInvalidTransitions() {
        assertThat(PaymentStatus.INITIATED.canTransitionTo(PaymentStatus.CAPTURED)).isFalse();
        assertThat(PaymentStatus.AUTHORIZED.canTransitionTo(PaymentStatus.REFUNDED)).isFalse();
        assertThat(PaymentStatus.SETTLED.allowedNext()).isEmpty();
        assertThat(PaymentStatus.FAILED.allowedNext()).isEmpty();
    }
}

