package com.fintech.paymentledger.reconciliation.scheduler;

import com.fintech.paymentledger.reconciliation.service.ReconciliationService;
import java.time.LocalDate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class ReconciliationScheduler {
    private final ReconciliationService service;

    public ReconciliationScheduler(ReconciliationService service) { this.service = service; }

    @Scheduled(cron = "${app.reconciliation.cron}")
    public void daily() {
        service.run(LocalDate.now());
    }
}

