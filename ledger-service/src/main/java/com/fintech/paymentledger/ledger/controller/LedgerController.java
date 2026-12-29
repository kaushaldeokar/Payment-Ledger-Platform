package com.fintech.paymentledger.ledger.controller;

import com.fintech.paymentledger.common.exception.ApiException;
import com.fintech.paymentledger.ledger.domain.AccountType;
import com.fintech.paymentledger.ledger.domain.LedgerAccount;
import com.fintech.paymentledger.ledger.domain.LedgerEntry;
import com.fintech.paymentledger.ledger.domain.LedgerTransactionType;
import com.fintech.paymentledger.ledger.service.BalanceService;
import com.fintech.paymentledger.ledger.service.LedgerService;
import com.fintech.paymentledger.security.AuthPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ledger")
public class LedgerController {

    public record AccountResponse(Long id, String tenantId, String customerId, AccountType accountType,
                                  boolean allowNegative, BigDecimal balance) {}

    public record EntryResponse(Long id, String transactionId, LedgerTransactionType type, String entryId,
                                BigDecimal amount, Instant createdAt) {
        static EntryResponse from(LedgerEntry e) {
            return new EntryResponse(e.getId(), e.getTransaction().getTransactionId(), e.getTransaction().getType(),
                    e.getEntryId(), e.getAmount(), e.getCreatedAt());
        }
    }

    public record TransferRequest(@NotBlank String transactionId, @NotNull Long fromAccountId,
                                  @NotNull Long toAccountId, @NotNull @DecimalMin("0.0001") BigDecimal amount) {}

    private final BalanceService balances;
    private final LedgerService ledger;

    public LedgerController(BalanceService balances, LedgerService ledger) {
        this.balances = balances;
        this.ledger = ledger;
    }

    @GetMapping("/accounts")
    public List<AccountResponse> accounts(@AuthenticationPrincipal AuthPrincipal who,
                                          @RequestParam(required = false) String tenantId) {
        return balances.listAccounts(who, tenantId).stream().map(this::toResponse).toList();
    }

    @GetMapping("/accounts/{id}/balance")
    public AccountResponse balance(@AuthenticationPrincipal AuthPrincipal who, @PathVariable Long id) {
        return toResponse(balances.accountFor(who, id));
    }

    @GetMapping("/accounts/{id}/entries")
    public Page<EntryResponse> entries(@AuthenticationPrincipal AuthPrincipal who, @PathVariable Long id,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "50") int size) {
        balances.accountFor(who, id);
        return balances.entries(id, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200)))
                .map(EntryResponse::from);
    }

    @GetMapping("/accounts/{id}/running-balance")
    public List<BalanceService.RunningBalanceRow> running(
            @AuthenticationPrincipal AuthPrincipal who, @PathVariable Long id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        balances.accountFor(who, id);
        return balances.runningBalance(id, from == null ? Instant.EPOCH : from,
                to == null ? Instant.now().plusSeconds(1) : to);
    }

    @GetMapping("/summary")
    public BalanceService.Summary summary(@AuthenticationPrincipal AuthPrincipal who,
                                          @RequestParam(required = false) String tenantId) {
        return balances.summary(who, tenantId);
    }

    /** Manual balanced transfer between two accounts of one tenant (admin only); idempotent on transactionId. */
    @PostMapping("/transfers")
    @PreAuthorize("hasRole('ADMIN')")
    public AccountResponse transfer(@AuthenticationPrincipal AuthPrincipal who, @Valid @RequestBody TransferRequest r) {
        if (r.fromAccountId().equals(r.toAccountId())) {
            throw ApiException.badRequest("SAME_ACCOUNT", "Source and target must differ");
        }
        LedgerAccount from = balances.accountFor(who, r.fromAccountId());
        ledger.post(from.getTenantId(), r.transactionId(), LedgerTransactionType.ADJUSTMENT, null, List.of(
                new LedgerService.Leg(r.fromAccountId(), r.amount().negate()),
                new LedgerService.Leg(r.toAccountId(), r.amount())));
        return toResponse(from);
    }

    private AccountResponse toResponse(LedgerAccount a) {
        return new AccountResponse(a.getId(), a.getTenantId(), a.getCustomerId(), a.getAccountType(),
                a.isAllowNegative(), balances.balance(a.getId()));
    }
}

