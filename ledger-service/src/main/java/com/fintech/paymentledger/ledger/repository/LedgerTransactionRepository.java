package com.fintech.paymentledger.ledger.repository;

import com.fintech.paymentledger.ledger.domain.LedgerTransaction;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerTransactionRepository extends JpaRepository<LedgerTransaction, Long> {
    Optional<LedgerTransaction> findByTenantIdAndTransactionId(String tenantId, String transactionId);
}

