package com.fintech.paymentledger.payment.repository;

import com.fintech.paymentledger.payment.domain.PaymentRefund;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRefundRepository extends JpaRepository<PaymentRefund, Long> {
    Optional<PaymentRefund> findByTenantIdAndRefundId(String tenantId, String refundId);
}

