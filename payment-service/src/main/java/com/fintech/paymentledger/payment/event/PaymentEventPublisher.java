package com.fintech.paymentledger.payment.event;

import com.fintech.paymentledger.common.event.PaymentEvent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Forwards events only after the payment transaction has committed, so the ledger never
 * sees a capture that was rolled back. A failed hand-off is logged and left to reconciliation.
 */
@Component
public class PaymentEventPublisher {
    private static final Logger log = LoggerFactory.getLogger(PaymentEventPublisher.class);
    private final EventTransport transport;

    public PaymentEventPublisher(EventTransport transport) {
        this.transport = transport;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPaymentEvent(PaymentEvent event) {
        try {
            transport.send(event);
        } catch (RuntimeException e) {
            log.error("Failed to deliver {} for payment {} (reconciliation will detect it)",
                    event.type(), event.paymentId(), e);
        }
    }
}

