package com.fintech.paymentledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fintech.paymentledger.common.event.PaymentEvent;
import com.fintech.paymentledger.ledger.domain.AccountType;
import com.fintech.paymentledger.ledger.repository.LedgerEntryRepository;
import com.fintech.paymentledger.ledger.service.AccountService;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/** Exercises the real Kafka path (embedded broker): duplicate delivery, and a poison event not blocking the partition. */
@SpringBootTest(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.listener.auto-startup=true"})
@ActiveProfiles("test")
@EmbeddedKafka(partitions = 1, topics = {"payment.events"})
@DirtiesContext
class KafkaConsumerTest {

    @Autowired KafkaTemplate<Object, Object> kafka;
    @Autowired AccountService accounts;
    @Autowired LedgerEntryRepository entries;

    private PaymentEvent event(String tenant, UUID pid, PaymentEvent.Type type, String amount, String txId) {
        return PaymentEvent.of(type, tenant, pid, "ORD-1", "M1", new BigDecimal(amount), "USD", txId);
    }

    @Test
    void duplicateIsPostedOnceAndRejectedRefundDoesNotBlockLaterEvents() {
        String tenant = "t-" + UUID.randomUUID();
        UUID pid = UUID.randomUUID();
        var capture = event(tenant, pid, PaymentEvent.Type.CAPTURED, "100", "CAP-" + pid);

        kafka.send("payment.events", "ORD-1", capture);
        kafka.send("payment.events", "ORD-1", capture); // redelivery
        kafka.send("payment.events", "ORD-1", event(tenant, pid, PaymentEvent.Type.REFUNDED, "500", "REF-too-big"));
        kafka.send("payment.events", "ORD-1", event(tenant, pid, PaymentEvent.Type.REFUNDED, "30", "REF-ok"));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Long id = accounts.getOrCreate(tenant, "M1", AccountType.MERCHANT_RECEIVABLE).getId();
            assertThat(entries.balanceOf(id)).isEqualByComparingTo("70"); // 100 once, minus the valid 30 refund
        });
    }
}

