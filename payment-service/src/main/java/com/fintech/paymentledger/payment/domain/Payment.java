package com.fintech.paymentledger.payment.domain;

import com.fintech.paymentledger.common.exception.ApiException;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "payments")
@Getter @Setter @NoArgsConstructor
public class Payment {
    @Id
    private UUID id;
    private String tenantId;
    private String orderId;
    private String merchantId;
    private BigDecimal amount;
    private BigDecimal capturedAmount = BigDecimal.ZERO;
    private BigDecimal refundedAmount = BigDecimal.ZERO;
    private String currency;
    private String paymentMethod;
    @Enumerated(EnumType.STRING)
    private PaymentStatus status = PaymentStatus.INITIATED;
    private String pspAuthCode;
    private String failureReason;
    @Version
    private long version;
    private Instant createdAt = Instant.now();
    private Instant updatedAt = Instant.now();

    public void transitionTo(PaymentStatus next) {
        if (!status.canTransitionTo(next)) {
            throw ApiException.conflict("INVALID_TRANSITION",
                    "Cannot move payment from " + status + " to " + next);
        }
        status = next;
        updatedAt = Instant.now();
    }

    public BigDecimal refundableAmount() {
        return capturedAmount.subtract(refundedAmount);
    }
}

