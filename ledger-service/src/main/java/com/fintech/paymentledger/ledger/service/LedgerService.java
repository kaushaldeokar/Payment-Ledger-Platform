package com.fintech.paymentledger.ledger.service;

import com.fintech.paymentledger.common.exception.ApiException;
import com.fintech.paymentledger.ledger.domain.*;
import com.fintech.paymentledger.ledger.repository.LedgerAccountRepository;
import com.fintech.paymentledger.ledger.repository.LedgerEntryRepository;
import com.fintech.paymentledger.ledger.repository.LedgerTransactionRepository;
import com.fintech.paymentledger.common.event.PaymentEvent;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService {
    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    public record Leg(Long accountId, BigDecimal amount) {}

    private final LedgerAccountRepository accounts;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final AccountService accountService;
    private final long snapshotThreshold;

    public LedgerService(LedgerAccountRepository accounts, LedgerTransactionRepository transactions,
                         LedgerEntryRepository entries, AccountService accountService,
                         @org.springframework.beans.factory.annotation.Value("${app.ledger.snapshot-threshold:500}") long snapshotThreshold) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entries = entries;
        this.accountService = accountService;
        this.snapshotThreshold = snapshotThreshold;
    }

    /**
     * Idempotent consumer entry point. Own transaction so the DB commit happens before the
     * message offset is acknowledged; a redelivered event resolves to a no-op.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void applyPaymentEvent(PaymentEvent e) {
        LedgerAccount receivable = accountService.getOrCreate(e.tenantId(), e.merchantId(), AccountType.MERCHANT_RECEIVABLE);
        LedgerAccount clearing = accountService.getOrCreate(e.tenantId(), e.merchantId(), AccountType.PSP_CLEARING);
        BigDecimal sign = e.type() == PaymentEvent.Type.CAPTURED ? BigDecimal.ONE : BigDecimal.ONE.negate();
        LedgerTransactionType type = e.type() == PaymentEvent.Type.CAPTURED
                ? LedgerTransactionType.CAPTURE : LedgerTransactionType.REFUND;
        post(e.tenantId(), e.transactionId(), type, e.paymentId(), List.of(
                new Leg(receivable.getId(), e.amount().multiply(sign)),
                new Leg(clearing.getId(), e.amount().multiply(sign).negate())));
    }

    /**
     * Posts a balanced set of signed legs atomically.
     * 1. validate sum == 0, 2. lock accounts in id order, 3. skip if already posted,
     * 4. recompute balances under lock and reject any non-negative account that would go below zero.
     */
    @Transactional
    public LedgerTransaction post(String tenantId, String transactionId, LedgerTransactionType type,
                                  UUID paymentId, List<Leg> legs) {
        if (legs.size() < 2) throw ApiException.badRequest("UNBALANCED", "At least two legs are required");
        if (legs.stream().anyMatch(l -> l.amount().signum() == 0)) {
            throw ApiException.badRequest("ZERO_LEG", "Legs must be non-zero");
        }
        if (legs.stream().map(Leg::amount).reduce(BigDecimal.ZERO, BigDecimal::add).signum() != 0) {
            throw ApiException.badRequest("UNBALANCED", "Entries must sum to zero");
        }

        Set<Long> ids = legs.stream().map(Leg::accountId).collect(Collectors.toCollection(TreeSet::new));
        Map<Long, LedgerAccount> locked = accounts.lockAllOrdered(ids).stream()
                .collect(Collectors.toMap(LedgerAccount::getId, a -> a));
        if (locked.size() != ids.size() || locked.values().stream().anyMatch(a -> !a.getTenantId().equals(tenantId))) {
            throw ApiException.notFound("Account");
        }

        Optional<LedgerTransaction> existing = transactions.findByTenantIdAndTransactionId(tenantId, transactionId);
        if (existing.isPresent()) {
            log.info("Ledger transaction {} already posted; ignoring duplicate", transactionId);
            return existing.get();
        }

        Map<Long, BigDecimal> delta = new HashMap<>();
        legs.forEach(l -> delta.merge(l.accountId(), l.amount(), BigDecimal::add));
        for (var d : delta.entrySet()) {
            LedgerAccount a = locked.get(d.getKey());
            if (!a.isAllowNegative() && d.getValue().signum() < 0) {
                BigDecimal after = entries.balanceOf(a.getId()).add(d.getValue());
                if (after.signum() < 0) {
                    throw ApiException.unprocessable("INSUFFICIENT_BALANCE",
                            "Account " + a.getId() + " would go negative (" + after + ")");
                }
            }
        }

        LedgerTransaction tx = new LedgerTransaction();
        tx.setTenantId(tenantId);
        tx.setTransactionId(transactionId);
        tx.setPaymentId(paymentId);
        tx.setType(type);
        tx = transactions.save(tx);

        Instant now = Instant.now();
        int n = 1;
        Map<Long, Long> lastEntryId = new HashMap<>();
        for (Leg l : legs) {
            LedgerEntry e = new LedgerEntry();
            e.setTenantId(tenantId);
            e.setTransaction(tx);
            e.setAccount(locked.get(l.accountId()));
            e.setAmount(l.amount());
            e.setEntryId(String.valueOf(n++));
            e.setCreatedAt(now);
            lastEntryId.merge(l.accountId(), entries.save(e).getId(), Math::max);
        }
        checkpoint(locked, lastEntryId);
        return tx;
    }

    /**
     * Folds old entries into the account checkpoint once enough have piled up. Safe because every
     * writer holds the account row lock, so no uncommitted entry with a lower id can exist.
     */
    private void checkpoint(Map<Long, LedgerAccount> locked, Map<Long, Long> lastEntryId) {
        for (var e : lastEntryId.entrySet()) {
            LedgerAccount a = locked.get(e.getKey());
            if (e.getValue() - a.getSnapshotEntryId() >= snapshotThreshold) {
                a.setBalanceSnapshot(entries.balanceOf(a.getId()));
                a.setSnapshotEntryId(e.getValue());
            }
        }
    }
}

