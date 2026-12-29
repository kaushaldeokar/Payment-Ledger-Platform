package com.fintech.paymentledger.ledger.service;

import com.fintech.paymentledger.ledger.domain.AccountType;
import com.fintech.paymentledger.ledger.domain.LedgerAccount;
import com.fintech.paymentledger.ledger.repository.LedgerAccountRepository;
import java.time.Instant;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final LedgerAccountRepository accounts;
    private final AccountProvisioner provisioner;

    public AccountService(LedgerAccountRepository accounts, AccountProvisioner provisioner) {
        this.accounts = accounts;
        this.provisioner = provisioner;
    }

    public LedgerAccount getOrCreate(String tenantId, String owner, AccountType type) {
        return accounts.findByTenantIdAndCustomerIdAndAccountType(tenantId, owner, type).orElseGet(() -> {
            try {
                return provisioner.create(tenantId, owner, type);
            } catch (DataIntegrityViolationException raced) {
                return accounts.findByTenantIdAndCustomerIdAndAccountType(tenantId, owner, type).orElseThrow(() -> raced);
            }
        });
    }

    /** Separate bean so REQUIRES_NEW applies: a unique-violation must not poison the caller's transaction. */
    @Service
    public static class AccountProvisioner {
        private final LedgerAccountRepository accounts;

        public AccountProvisioner(LedgerAccountRepository accounts) { this.accounts = accounts; }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public LedgerAccount create(String tenantId, String owner, AccountType type) {
            LedgerAccount a = new LedgerAccount();
            a.setTenantId(tenantId);
            a.setCustomerId(owner);
            a.setAccountType(type);
            a.setAllowNegative(type == AccountType.PSP_CLEARING);
            a.setCreatedAt(Instant.now());
            return accounts.saveAndFlush(a);
        }
    }
}

