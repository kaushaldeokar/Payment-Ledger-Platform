package com.fintech.paymentledger.ledger.repository;

import com.fintech.paymentledger.ledger.domain.AccountType;
import com.fintech.paymentledger.ledger.domain.LedgerAccount;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerAccountRepository extends JpaRepository<LedgerAccount, Long> {

    Optional<LedgerAccount> findByTenantIdAndCustomerIdAndAccountType(String tenantId, String customerId, AccountType type);

    Optional<LedgerAccount> findByIdAndTenantIdAndCustomerId(Long id, String tenantId, String customerId);

    List<LedgerAccount> findByTenantIdAndCustomerId(String tenantId, String customerId);

    /** Row locks are taken in ascending id order everywhere, which rules out lock-order deadlocks. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from LedgerAccount a where a.id in :ids order by a.id asc")
    List<LedgerAccount> lockAllOrdered(@Param("ids") Collection<Long> ids);
}

