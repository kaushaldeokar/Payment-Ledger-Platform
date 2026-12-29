package com.fintech.paymentledger.reconciliation.client;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class Feeds {
    private Feeds() {}

    public record PaymentRow(UUID id, String tenantId, String status, BigDecimal capturedAmount,
                             BigDecimal refundedAmount, BigDecimal pspNetAmount, Instant updatedAt) {}

    public record PaymentPage(List<PaymentRow> content, UUID nextCursor) {}

    public record PostingRow(UUID paymentId, String tenantId, BigDecimal capturedTotal, BigDecimal refundedTotal) {}

    public record PostingPage(List<PostingRow> content, UUID nextCursor) {}
}

