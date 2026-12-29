package com.fintech.paymentledger.payment.event;

import com.fintech.paymentledger.common.event.PaymentEvent;

/** Delivery mechanism for payment events (Kafka, or in-process when Kafka is disabled). */
public interface EventTransport {
    void send(PaymentEvent event);
}

