package com.fintech.paymentledger.reconciliation.service;

import com.fintech.paymentledger.reconciliation.client.Feeds.PaymentRow;
import com.fintech.paymentledger.reconciliation.client.Feeds.PostingRow;
import com.fintech.paymentledger.reconciliation.client.LedgerFeedClient;
import com.fintech.paymentledger.reconciliation.client.PaymentFeedClient;
import com.fintech.paymentledger.reconciliation.domain.DiscrepancyType;
import com.fintech.paymentledger.reconciliation.domain.ReconciliationReport;
import com.fintech.paymentledger.reconciliation.repository.ReconciliationReportRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pulls the payment feed (with PSP statement amounts) and the ledger posting feed, then compares them.
 * Payments changed within the grace window are skipped for ledger checks because their Kafka event
 * may legitimately still be in flight. Reports are de-duplicated and auto-resolved once fixed.
 */
@Service
public class ReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    public record RunResult(int newDiscrepancies, int resolved, int open) {}

    private final PaymentFeedClient paymentFeed;
    private final LedgerFeedClient ledgerFeed;
    private final ReconciliationReportRepository reports;
    private final Duration grace;

    public ReconciliationService(PaymentFeedClient paymentFeed, LedgerFeedClient ledgerFeed,
                                 ReconciliationReportRepository reports,
                                 @Value("${app.reconciliation.grace-seconds:300}") long graceSeconds) {
        this.paymentFeed = paymentFeed;
        this.ledgerFeed = ledgerFeed;
        this.reports = reports;
        this.grace = Duration.ofSeconds(graceSeconds);
    }

    @Transactional
    public RunResult run(LocalDate runDate) {
        List<PaymentRow> payments = paymentFeed.fetchAll();
        Map<UUID, PostingRow> posted = ledgerFeed.fetchAll().stream()
                .collect(Collectors.toMap(PostingRow::paymentId, Function.identity(), (a, b) -> a));
        Instant cutoff = Instant.now().minus(grace);

        Map<String, ReconciliationReport> found = new LinkedHashMap<>();
        Set<UUID> known = new HashSet<>();
        for (PaymentRow p : payments) {
            known.add(p.id());
            checkPayment(found, runDate, p, posted.get(p.id()), p.updatedAt() != null && p.updatedAt().isAfter(cutoff));
        }
        for (PostingRow post : posted.values()) {
            if (!known.contains(post.paymentId())) {
                add(found, runDate, post.tenantId(), post.paymentId(), DiscrepancyType.ORPHAN_LEDGER_POSTING,
                        "Ledger has postings (captured " + post.capturedTotal() + ") but no captured payment exists");
            }
        }
        return persist(found);
    }

    private void checkPayment(Map<String, ReconciliationReport> found, LocalDate date, PaymentRow p, PostingRow post,
                              boolean recent) {
        if (!recent) {
            BigDecimal capPosted = post == null ? BigDecimal.ZERO : post.capturedTotal();
            BigDecimal refPosted = post == null ? BigDecimal.ZERO : post.refundedTotal();
            if (post == null || capPosted.signum() == 0) {
                add(found, date, p.tenantId(), p.id(), DiscrepancyType.CAPTURED_NOT_POSTED,
                        "Captured " + p.capturedAmount() + " but no ledger posting exists");
            } else if (capPosted.compareTo(p.capturedAmount()) != 0) {
                add(found, date, p.tenantId(), p.id(), DiscrepancyType.AMOUNT_MISMATCH,
                        "Captured " + p.capturedAmount() + " vs ledger " + capPosted);
            }
            if (refPosted.compareTo(p.refundedAmount()) != 0) {
                add(found, date, p.tenantId(), p.id(), DiscrepancyType.AMOUNT_MISMATCH,
                        "Refunded " + p.refundedAmount() + " vs ledger " + refPosted);
            }
        }
        if (p.refundedAmount().compareTo(p.capturedAmount()) > 0) {
            add(found, date, p.tenantId(), p.id(), DiscrepancyType.REFUND_EXCEEDS_CAPTURE,
                    "Refunded " + p.refundedAmount() + " > captured " + p.capturedAmount());
        }
        BigDecimal expectedNet = p.capturedAmount().subtract(p.refundedAmount());
        if (p.pspNetAmount() != null && p.pspNetAmount().compareTo(expectedNet) != 0) {
            add(found, date, p.tenantId(), p.id(), DiscrepancyType.PSP_MISMATCH,
                    "Payment net " + expectedNet + " vs PSP statement " + p.pspNetAmount());
        }
    }

    private RunResult persist(Map<String, ReconciliationReport> found) {
        Map<String, ReconciliationReport> open = new HashMap<>();
        reports.findByResolvedFalse().forEach(r -> open.put(r.key(), r));

        int created = 0;
        for (var f : found.entrySet()) {
            if (!open.containsKey(f.getKey())) {
                reports.save(f.getValue());
                created++;
            }
        }
        int resolved = 0;
        for (var o : open.entrySet()) {
            if (!found.containsKey(o.getKey())) {
                o.getValue().setResolved(true);
                resolved++;
            }
        }
        log.info("Reconciliation: {} new, {} resolved, {} open", created, resolved, found.size());
        return new RunResult(created, resolved, found.size());
    }

    private void add(Map<String, ReconciliationReport> found, LocalDate date, String tenant, UUID paymentId,
                     DiscrepancyType type, String details) {
        ReconciliationReport r = new ReconciliationReport();
        r.setRunDate(date);
        r.setTenantId(tenant);
        r.setPaymentId(paymentId);
        r.setDiscrepancyType(type);
        r.setDetails(details.length() > 500 ? details.substring(0, 500) : details);
        found.putIfAbsent(r.key(), r);
    }
}

