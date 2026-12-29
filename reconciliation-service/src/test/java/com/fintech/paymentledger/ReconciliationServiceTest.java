package com.fintech.paymentledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.fintech.paymentledger.reconciliation.client.Feeds.PaymentRow;
import com.fintech.paymentledger.reconciliation.client.Feeds.PostingRow;
import com.fintech.paymentledger.reconciliation.client.LedgerFeedClient;
import com.fintech.paymentledger.reconciliation.client.PaymentFeedClient;
import com.fintech.paymentledger.reconciliation.domain.DiscrepancyType;
import com.fintech.paymentledger.reconciliation.domain.ReconciliationReport;
import com.fintech.paymentledger.reconciliation.repository.ReconciliationReportRepository;
import com.fintech.paymentledger.reconciliation.service.ReconciliationService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
class ReconciliationServiceTest {

    @Autowired ReconciliationService service;
    @Autowired ReconciliationReportRepository reports;
    @MockBean PaymentFeedClient paymentFeed;
    @MockBean LedgerFeedClient ledgerFeed;

    @BeforeEach
    void clean() { reports.deleteAll(); }

    private PaymentRow payment(UUID id, String captured, String refunded, String psp, Instant updated) {
        return new PaymentRow(id, "acme", "CAPTURED", new BigDecimal(captured), new BigDecimal(refunded),
                psp == null ? null : new BigDecimal(psp), updated);
    }

    private PostingRow posting(UUID id, String captured, String refunded) {
        return new PostingRow(id, "acme", new BigDecimal(captured), new BigDecimal(refunded));
    }

    private List<DiscrepancyType> openTypes() {
        return reports.findByResolvedFalse().stream().map(ReconciliationReport::getDiscrepancyType).toList();
    }

    @Test
    void cleanDataProducesNoDiscrepancies() {
        UUID id = UUID.randomUUID();
        when(paymentFeed.fetchAll()).thenReturn(List.of(payment(id, "100", "30", "70", Instant.EPOCH)));
        when(ledgerFeed.fetchAll()).thenReturn(List.of(posting(id, "100", "30")));
        assertThat(service.run(LocalDate.now()).open()).isZero();
    }

    @Test
    void detectsEveryDiscrepancyType() {
        UUID unposted = UUID.randomUUID(), mismatch = UUID.randomUUID(), over = UUID.randomUUID(),
                psp = UUID.randomUUID(), orphan = UUID.randomUUID();
        when(paymentFeed.fetchAll()).thenReturn(List.of(
                payment(unposted, "10", "0", null, Instant.EPOCH),
                payment(mismatch, "50", "0", null, Instant.EPOCH),
                payment(over, "20", "25", null, Instant.EPOCH),
                payment(psp, "40", "0", "39", Instant.EPOCH)));
        when(ledgerFeed.fetchAll()).thenReturn(List.of(
                posting(mismatch, "49", "0"), posting(over, "20", "25"), posting(psp, "40", "0"),
                posting(orphan, "5", "0")));

        service.run(LocalDate.now());

        assertThat(openTypes()).containsExactlyInAnyOrder(DiscrepancyType.CAPTURED_NOT_POSTED,
                DiscrepancyType.AMOUNT_MISMATCH, DiscrepancyType.REFUND_EXCEEDS_CAPTURE,
                DiscrepancyType.PSP_MISMATCH, DiscrepancyType.ORPHAN_LEDGER_POSTING);
    }

    @Test
    void reportsAreDeduplicatedAndAutoResolvedWhenFixed() {
        UUID id = UUID.randomUUID();
        when(paymentFeed.fetchAll()).thenReturn(List.of(payment(id, "10", "0", null, Instant.EPOCH)));
        when(ledgerFeed.fetchAll()).thenReturn(List.of());

        assertThat(service.run(LocalDate.now()).newDiscrepancies()).isEqualTo(1);
        assertThat(service.run(LocalDate.now()).newDiscrepancies()).isZero(); // same issue, no duplicate report

        when(ledgerFeed.fetchAll()).thenReturn(List.of(posting(id, "10", "0")));
        var result = service.run(LocalDate.now());
        assertThat(result.resolved()).isEqualTo(1);
        assertThat(openTypes()).isEmpty();
    }
}

