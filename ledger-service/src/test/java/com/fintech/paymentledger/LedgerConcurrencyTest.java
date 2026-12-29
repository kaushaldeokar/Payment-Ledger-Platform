package com.fintech.paymentledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.fintech.paymentledger.ledger.domain.AccountType;
import com.fintech.paymentledger.ledger.domain.LedgerAccount;
import com.fintech.paymentledger.ledger.domain.LedgerTransactionType;
import com.fintech.paymentledger.ledger.repository.LedgerEntryRepository;
import com.fintech.paymentledger.ledger.service.AccountService;
import com.fintech.paymentledger.ledger.service.LedgerService;
import com.fintech.paymentledger.ledger.service.LedgerService.Leg;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
@org.springframework.test.context.ActiveProfiles("test")
class LedgerConcurrencyTest {

    @Autowired LedgerService ledger;
    @Autowired AccountService accounts;
    @Autowired LedgerEntryRepository entries;

    private LedgerAccount account(String tenant, String owner, AccountType type) {
        return accounts.getOrCreate(tenant, owner, type);
    }

    private <T> List<T> runAll(int threads, java.util.function.IntFunction<Callable<T>> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> fs = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<T> c = task.apply(i);
            fs.add(pool.submit(() -> { start.await(); return c.call(); }));
        }
        start.countDown();
        List<T> out = new ArrayList<>();
        for (Future<T> f : fs) out.add(f.get(60, TimeUnit.SECONDS));
        pool.shutdown();
        return out;
    }

    @Test
    void parallelDebitsNeverDriveBalanceNegative() throws Exception {
        String tenant = "t-" + UUID.randomUUID();
        LedgerAccount src = account(tenant, "src", AccountType.MERCHANT_RECEIVABLE);
        LedgerAccount dst = account(tenant, "dst", AccountType.MERCHANT_RECEIVABLE);
        LedgerAccount funding = account(tenant, "fund", AccountType.PSP_CLEARING);
        ledger.post(tenant, "fund-1", LedgerTransactionType.ADJUSTMENT, null, List.of(
                new Leg(funding.getId(), new BigDecimal("-100")), new Leg(src.getId(), new BigDecimal("100"))));

        AtomicInteger ok = new AtomicInteger();
        runAll(40, i -> () -> {
            try {
                ledger.post(tenant, "debit-" + i, LedgerTransactionType.ADJUSTMENT, null, List.of(
                        new Leg(src.getId(), new BigDecimal("-10")), new Leg(dst.getId(), new BigDecimal("10"))));
                ok.incrementAndGet();
            } catch (Exception rejected) {
                // expected for debits beyond the available balance
            }
            return null;
        });

        assertThat(ok.get()).isEqualTo(10);
        assertThat(entries.balanceOf(src.getId())).isEqualByComparingTo("0");
        assertThat(entries.balanceOf(dst.getId())).isEqualByComparingTo("100");
    }

    @Test
    void opposingTransfersDoNotDeadlock() throws Exception {
        String tenant = "t-" + UUID.randomUUID();
        LedgerAccount a = account(tenant, "a", AccountType.MERCHANT_RECEIVABLE);
        LedgerAccount b = account(tenant, "b", AccountType.MERCHANT_RECEIVABLE);
        LedgerAccount funding = account(tenant, "fund", AccountType.PSP_CLEARING);
        ledger.post(tenant, "fund-a", LedgerTransactionType.ADJUSTMENT, null, List.of(
                new Leg(funding.getId(), new BigDecimal("-1000")), new Leg(a.getId(), new BigDecimal("500")),
                new Leg(b.getId(), new BigDecimal("500"))));

        runAll(40, i -> () -> {
            LedgerAccount from = i % 2 == 0 ? a : b;
            LedgerAccount to = i % 2 == 0 ? b : a;
            ledger.post(tenant, "x-" + i, LedgerTransactionType.ADJUSTMENT, null, List.of(
                    new Leg(from.getId(), new BigDecimal("-5")), new Leg(to.getId(), new BigDecimal("5"))));
            return null;
        });

        assertThat(entries.balanceOf(a.getId()).add(entries.balanceOf(b.getId()))).isEqualByComparingTo("1000");
    }

    @Test
    void duplicateDeliveriesPostOnce() throws Exception {
        String tenant = "t-" + UUID.randomUUID();
        LedgerAccount a = account(tenant, "a", AccountType.MERCHANT_RECEIVABLE);
        LedgerAccount c = account(tenant, "c", AccountType.PSP_CLEARING);

        runAll(20, i -> () -> ledger.post(tenant, "dup-1", LedgerTransactionType.CAPTURE, null, List.of(
                new Leg(a.getId(), new BigDecimal("25")), new Leg(c.getId(), new BigDecimal("-25")))));

        assertThat(entries.balanceOf(a.getId())).isEqualByComparingTo("25");
    }

    @Test
    void checkpointNeverDriftsFromFullRecomputationUnderConcurrency() throws Exception {
        String tenant = "t-" + UUID.randomUUID();
        LedgerAccount a = account(tenant, "a", AccountType.MERCHANT_RECEIVABLE);
        LedgerAccount c = account(tenant, "c", AccountType.PSP_CLEARING);

        // 16 threads x 60 postings = 960 postings -> ~1900 entries, so the 500-entry checkpoint fires many times
        runAll(16, t -> () -> {
            for (int i = 0; i < 60; i++) {
                ledger.post(tenant, "cp-" + t + "-" + i, LedgerTransactionType.CAPTURE, null, List.of(
                        new Leg(a.getId(), new BigDecimal("2")), new Leg(c.getId(), new BigDecimal("-2"))));
            }
            return null;
        });

        assertThat(entries.rawBalanceOf(a.getId())).isEqualByComparingTo("1920");
        assertThat(entries.balanceOf(a.getId())).isEqualByComparingTo(entries.rawBalanceOf(a.getId()));
        assertThat(entries.balanceOf(c.getId())).isEqualByComparingTo("-1920");
    }

    @Test
    void unbalancedPostingIsRejected() {
        String tenant = "t-" + UUID.randomUUID();
        LedgerAccount a = account(tenant, "a", AccountType.MERCHANT_RECEIVABLE);
        LedgerAccount c = account(tenant, "c", AccountType.PSP_CLEARING);
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, () ->
                ledger.post(tenant, "bad", LedgerTransactionType.ADJUSTMENT, null, List.of(
                        new Leg(a.getId(), new BigDecimal("10")), new Leg(c.getId(), new BigDecimal("-9")))));
    }
}

