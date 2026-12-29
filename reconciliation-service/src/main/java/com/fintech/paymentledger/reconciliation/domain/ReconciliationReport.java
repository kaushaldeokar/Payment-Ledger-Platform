package com.fintech.paymentledger.reconciliation.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "reconciliation_reports")
@Getter @Setter @NoArgsConstructor
public class ReconciliationReport {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String tenantId;
    private LocalDate runDate;
    @Enumerated(EnumType.STRING)
    private DiscrepancyType discrepancyType;
    private UUID paymentId;
    private String details;
    private boolean resolved;
    private Instant createdAt = Instant.now();

    public String key() {
        return discrepancyType + "|" + (paymentId != null ? paymentId : details);
    }
}

