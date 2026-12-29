package com.fintech.paymentledger.reconciliation.repository;

import com.fintech.paymentledger.reconciliation.domain.ReconciliationReport;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReconciliationReportRepository extends JpaRepository<ReconciliationReport, Long> {
    List<ReconciliationReport> findByResolvedFalse();

    Page<ReconciliationReport> findByResolved(boolean resolved, Pageable pageable);
}

