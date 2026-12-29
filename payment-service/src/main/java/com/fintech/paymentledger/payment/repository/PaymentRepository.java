package com.fintech.paymentledger.payment.repository;

import com.fintech.paymentledger.payment.domain.Payment;
import com.fintech.paymentledger.payment.domain.PaymentStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByTenantIdAndOrderId(String tenantId, String orderId);

    /** Keyset pagination: cost per page is independent of how deep we are (unlike OFFSET). */
    List<Payment> findByStatusInAndIdGreaterThanOrderById(Collection<PaymentStatus> statuses, UUID after, Pageable pageable);

    Optional<Payment> findByIdAndTenantIdAndMerchantId(UUID id, String tenantId, String merchantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.id = :id")
    Optional<Payment> lockById(@Param("id") UUID id);

    @Query("""
            select p from Payment p
            where p.tenantId = :tenantId and p.merchantId = :merchantId
              and (:status is null or p.status = :status)""")
    Page<Payment> searchForMerchant(@Param("tenantId") String tenantId, @Param("merchantId") String merchantId,
                                    @Param("status") PaymentStatus status, Pageable pageable);

    @Query("select p from Payment p where (:status is null or p.status = :status)")
    Page<Payment> searchAll(@Param("status") PaymentStatus status, Pageable pageable);
}

