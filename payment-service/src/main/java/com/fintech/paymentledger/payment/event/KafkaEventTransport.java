package com.fintech.paymentledger.payment.event;

import com.fintech.paymentledger.common.event.PaymentEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Publishes keyed by orderId, so a capture and its later refunds are consumed in the order they happened. */
@Component
public class KafkaEventTransport implements EventTransport {
    private static final Logger log = LoggerFactory.getLogger(KafkaEventTransport.class);
    private final KafkaTemplate<String, Object> kafka;
    private final String topic;

    public KafkaEventTransport(KafkaTemplate<String, Object> kafka, @Value("${app.kafka.topic}") String topic) {
        this.kafka = kafka;
        this.topic = topic;
    }

    @Override
    public void send(PaymentEvent event) {
        kafka.send(topic, event.orderId(), event).whenComplete((r, ex) -> {
            if (ex != null) {
                log.error("Kafka publish failed for payment {}", event.paymentId(), ex);
            }
        });
    }
}

