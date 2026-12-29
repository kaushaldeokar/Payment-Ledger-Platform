package com.fintech.paymentledger.payment.controller;

import com.fintech.paymentledger.payment.domain.Payment;
import com.fintech.paymentledger.payment.domain.PaymentStatus;
import com.fintech.paymentledger.payment.repository.PaymentRepository;
import com.fintech.paymentledger.payment.service.PspClient;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read-only feed for the reconciliation service; authenticated with the internal API key. */
@RestController
@RequestMapping("/internal/payments")
@PreAuthorize("hasRole('SERVICE')")
public class InternalPaymentController {

    public record ReconciliationRow(UUID id, String tenantId, PaymentStatus status, BigDecimal capturedAmount,
                                    BigDecimal refundedAmount, BigDecimal pspNetAmount, Instant updatedAt) {}

    /** nextCursor is null on the last page; pass it back as {@code after} to continue. */
    public record ReconciliationPage(List<ReconciliationRow> content, UUID nextCursor) {}

    private static final List<PaymentStatus> POSTED = List.of(PaymentStatus.CAPTURED, PaymentStatus.REFUNDED, PaymentStatus.SETTLED);
    private static final UUID START = new UUID(0L, 0L);

    private final PaymentRepository payments;
    private final PspClient psp;

    public InternalPaymentController(PaymentRepository payments, PspClient psp) {
        this.payments = payments;
        this.psp = psp;
    }

    @GetMapping("/reconciliation")
    public ReconciliationPage reconciliation(@RequestParam(required = false) UUID after,
                                             @RequestParam(defaultValue = "500") int size) {
        int limit = Math.min(Math.max(size, 1), 1000);
        List<Payment> page = payments.findByStatusInAndIdGreaterThanOrderById(POSTED,
                after == null ? START : after, PageRequest.of(0, limit));
        List<ReconciliationRow> rows = page.stream().map(p -> new ReconciliationRow(
                p.getId(), p.getTenantId(), p.getStatus(), p.getCapturedAmount(), p.getRefundedAmount(),
                p.getPspAuthCode() == null ? null : psp.statementNetAmount(p.getPspAuthCode()).orElse(null),
                p.getUpdatedAt())).toList();
        UUID next = page.size() == limit ? page.get(page.size() - 1).getId() : null;
        return new ReconciliationPage(rows, next);
    }
}

