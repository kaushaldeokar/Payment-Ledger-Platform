package com.fintech.paymentledger.ledger.controller;

import com.fintech.paymentledger.ledger.repository.LedgerEntryRepository;
import java.math.BigDecimal;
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
@RequestMapping("/internal/ledger")
@PreAuthorize("hasRole('SERVICE')")
public class InternalLedgerController {

    public record PostingRow(UUID paymentId, String tenantId, BigDecimal capturedTotal, BigDecimal refundedTotal) {}

    /** nextCursor is null on the last page; pass it back as {@code after} to continue. */
    public record PostingPage(List<PostingRow> content, UUID nextCursor) {}

    private static final UUID START = new UUID(0L, 0L);

    private final LedgerEntryRepository entries;

    public InternalLedgerController(LedgerEntryRepository entries) { this.entries = entries; }

    @GetMapping("/postings")
    public PostingPage postings(@RequestParam(required = false) UUID after, @RequestParam(defaultValue = "500") int size) {
        int limit = Math.min(Math.max(size, 1), 1000);
        List<PostingRow> rows = entries.postedTotalsByPayment(after == null ? START : after, PageRequest.of(0, limit))
                .stream().map(r -> new PostingRow((UUID) r[0], (String) r[1], (BigDecimal) r[2], (BigDecimal) r[3]))
                .toList();
        return new PostingPage(rows, rows.size() == limit ? rows.get(rows.size() - 1).paymentId() : null);
    }
}

