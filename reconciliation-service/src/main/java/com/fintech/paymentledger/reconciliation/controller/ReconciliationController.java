package com.fintech.paymentledger.reconciliation.controller;

import com.fintech.paymentledger.reconciliation.domain.ReconciliationReport;
import com.fintech.paymentledger.reconciliation.repository.ReconciliationReportRepository;
import com.fintech.paymentledger.reconciliation.service.ReconciliationService;
import java.time.LocalDate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reconciliation")
@PreAuthorize("hasRole('ADMIN')")
public class ReconciliationController {
    private final ReconciliationService service;
    private final ReconciliationReportRepository reports;

    public ReconciliationController(ReconciliationService service, ReconciliationReportRepository reports) {
        this.service = service;
        this.reports = reports;
    }

    @PostMapping("/run")
    public ReconciliationService.RunResult run() { return service.run(LocalDate.now()); }

    @GetMapping("/reports")
    public Page<ReconciliationReport> list(@RequestParam(defaultValue = "false") boolean resolved,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "50") int size) {
        return reports.findByResolved(resolved,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200), Sort.by(Sort.Direction.DESC, "id")));
    }
}

