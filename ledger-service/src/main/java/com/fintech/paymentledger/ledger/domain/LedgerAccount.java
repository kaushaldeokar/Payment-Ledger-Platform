package com.fintech.paymentledger.ledger.domain;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "ledger_accounts")
@Getter @Setter @NoArgsConstructor
public class LedgerAccount {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String tenantId;
    /** Owner reference (merchant id in this model). */
    private String customerId;
    @Enumerated(EnumType.STRING)
    private AccountType accountType;
    private boolean allowNegative;
    /** Checkpoint: balance as of entry id {@link #snapshotEntryId}; later entries are summed on read. */
    private java.math.BigDecimal balanceSnapshot = java.math.BigDecimal.ZERO;
    private long snapshotEntryId;
    private Instant createdAt = Instant.now();
}

