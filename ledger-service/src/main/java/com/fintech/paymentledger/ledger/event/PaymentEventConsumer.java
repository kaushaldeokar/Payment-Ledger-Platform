package com.fintech.paymentledger.ledger.event;

import com.fintech.paymentledger.common.event.PaymentEvent;
import com.fintech.paymentledger.ledger.service.LedgerService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Offsets are acknowledged by the container only after this method returns, i.e. after the
 * ledger transaction has committed. Redelivery is harmless because posting is idempotent.
 */
@Component
public class PaymentEventConsumer {
    private static final Logger log = LoggerFactory.getLogger(PaymentEventConsumer.class);
    private final LedgerService ledger;

    public PaymentEventConsumer(LedgerService ledger) { this.ledger = ledger; }

    @KafkaListener(topics = "${app.kafka.topic}")
    public void onEvent(PaymentEvent event) {
        try {
            ledger.applyPaymentEvent(event);
        } catch (DataIntegrityViolationException duplicate) {
            // unique(tenant_id, transaction_id) won a race with a concurrent delivery
            log.info("Duplicate delivery of {} ignored", event.transactionId());
        }
    }
}

