package com.fintech.paymentledger.ledger.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "ledger_transactions")
@Getter @Setter @NoArgsConstructor
public class LedgerTransaction {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String tenantId;
    /** Business key (e.g. CAP-<paymentId>); unique per tenant. */
    private String transactionId;
    private UUID paymentId;
    @Enumerated(EnumType.STRING)
    private LedgerTransactionType type;
    private Instant createdAt = Instant.now();
}

