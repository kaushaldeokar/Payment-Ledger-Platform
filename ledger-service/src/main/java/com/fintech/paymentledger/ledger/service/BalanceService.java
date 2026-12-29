package com.fintech.paymentledger.ledger.service;

import com.fintech.paymentledger.common.exception.ApiException;
import com.fintech.paymentledger.ledger.domain.LedgerAccount;
import com.fintech.paymentledger.ledger.domain.LedgerEntry;
import com.fintech.paymentledger.ledger.domain.LedgerTransactionType;
import com.fintech.paymentledger.ledger.repository.LedgerAccountRepository;
import com.fintech.paymentledger.ledger.repository.LedgerEntryRepository;
import com.fintech.paymentledger.security.AuthPrincipal;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class BalanceService {

    public record RunningBalanceRow(Long entryId, String transactionId, BigDecimal amount,
                                    BigDecimal balanceAfter, Instant at) {}

    public record Summary(String tenantId, BigDecimal totalReceivables, BigDecimal totalRepayments,
                          BigDecimal outstanding) {}

    private final LedgerAccountRepository accounts;
    private final LedgerEntryRepository entries;

    public BalanceService(LedgerAccountRepository accounts, LedgerEntryRepository entries) {
        this.accounts = accounts;
        this.entries = entries;
    }

    public List<LedgerAccount> listAccounts(AuthPrincipal who, String tenantId) {
        if (who.isAdmin()) {
            return accounts.findAll().stream().filter(a -> tenantId == null || a.getTenantId().equals(tenantId)).toList();
        }
        return accounts.findByTenantIdAndCustomerId(who.tenantId(), who.merchantId());
    }

    /** Tenant/owner scoped lookup: other tenants' accounts are indistinguishable from missing ones (404). */
    public LedgerAccount accountFor(AuthPrincipal who, Long id) {
        return (who.isAdmin()
                ? accounts.findById(id)
                : accounts.findByIdAndTenantIdAndCustomerId(id, who.tenantId(), who.merchantId()))
                .orElseThrow(() -> ApiException.notFound("Account"));
    }

    public BigDecimal balance(Long accountId) { return entries.balanceOf(accountId); }

    public Page<LedgerEntry> entries(Long accountId, Pageable pageable) { return entries.pageByAccount(accountId, pageable); }

    public List<RunningBalanceRow> runningBalance(Long accountId, Instant from, Instant to) {
        BigDecimal running = entries.balanceBefore(accountId, from);
        List<RunningBalanceRow> rows = new ArrayList<>();
        for (LedgerEntry e : entries.findInRange(accountId, from, to)) {
            running = running.add(e.getAmount());
            rows.add(new RunningBalanceRow(e.getId(), e.getTransaction().getTransactionId(), e.getAmount(), running,
                    e.getCreatedAt()));
        }
        return rows;
    }

    public Summary summary(AuthPrincipal who, String tenantIdParam) {
        String tenant = who.isAdmin() ? tenantIdParam : who.tenantId();
        if (tenant == null) throw ApiException.badRequest("TENANT_REQUIRED", "tenantId query parameter is required for admins");
        String owner = who.isAdmin() ? "%" : who.merchantId();
        BigDecimal captured = entries.receivableSumByType(tenant, owner, LedgerTransactionType.CAPTURE);
        BigDecimal refunded = entries.receivableSumByType(tenant, owner, LedgerTransactionType.REFUND).negate();
        return new Summary(tenant, captured, refunded, entries.receivableBalance(tenant, owner));
    }
}

