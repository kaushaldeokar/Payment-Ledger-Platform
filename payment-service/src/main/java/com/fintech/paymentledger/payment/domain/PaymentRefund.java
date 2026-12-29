package com.fintech.paymentledger.payment.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "payment_refunds")
@Getter @Setter @NoArgsConstructor
public class PaymentRefund {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private UUID paymentId;
    private String tenantId;
    private String refundId;
    private BigDecimal amount;
    private String status = "COMPLETED";
    private Instant createdAt = Instant.now();
}

