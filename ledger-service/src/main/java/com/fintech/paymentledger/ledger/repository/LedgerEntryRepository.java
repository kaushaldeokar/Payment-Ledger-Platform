package com.fintech.paymentledger.ledger.repository;

import com.fintech.paymentledger.ledger.domain.LedgerEntry;
import com.fintech.paymentledger.ledger.domain.LedgerTransactionType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    /** Balance = checkpoint + entries after it, in ONE statement so it is consistent with concurrent compaction. */
    @Query("""
            select a.balanceSnapshot + coalesce((select sum(e.amount) from LedgerEntry e
                                                 where e.account.id = a.id and e.id > a.snapshotEntryId), 0)
            from LedgerAccount a where a.id = :accountId""")
    BigDecimal balanceOf(@Param("accountId") Long accountId);

    /** Full recomputation from every entry; used to verify the checkpoint never drifts. */
    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e where e.account.id = :accountId")
    BigDecimal rawBalanceOf(@Param("accountId") Long accountId);

    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e where e.account.id = :accountId and e.createdAt < :before")
    BigDecimal balanceBefore(@Param("accountId") Long accountId, @Param("before") Instant before);

    @Query("select e from LedgerEntry e join fetch e.transaction where e.account.id = :accountId order by e.id desc")
    Page<LedgerEntry> pageByAccount(@Param("accountId") Long accountId, Pageable pageable);

    @Query("""
            select e from LedgerEntry e join fetch e.transaction
            where e.account.id = :accountId and e.createdAt >= :from and e.createdAt < :to
            order by e.id asc""")
    List<LedgerEntry> findInRange(@Param("accountId") Long accountId, @Param("from") Instant from, @Param("to") Instant to);

    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e where e.transaction.id = :txId")
    BigDecimal sumByTransaction(@Param("txId") Long txId);

    /** Sum of entries on receivable accounts for one transaction type, scoped by tenant and owner pattern. */
    @Query("""
            select coalesce(sum(e.amount), 0) from LedgerEntry e
            where e.tenantId = :tenantId and e.account.customerId like :owner
              and e.account.accountType = com.fintech.paymentledger.ledger.domain.AccountType.MERCHANT_RECEIVABLE
              and e.transaction.type = :type""")
    BigDecimal receivableSumByType(@Param("tenantId") String tenantId, @Param("owner") String ownerPattern,
                                   @Param("type") LedgerTransactionType type);

    @Query("""
            select coalesce(sum(e.amount), 0) from LedgerEntry e
            where e.tenantId = :tenantId and e.account.customerId like :owner
              and e.account.accountType = com.fintech.paymentledger.ledger.domain.AccountType.MERCHANT_RECEIVABLE""")
    BigDecimal receivableBalance(@Param("tenantId") String tenantId, @Param("owner") String ownerPattern);

    /** One grouped query per page (keyset on payment id) instead of one query per payment. */
    @Query("""
            select t.paymentId, t.tenantId,
                   coalesce(sum(case when t.type = com.fintech.paymentledger.ledger.domain.LedgerTransactionType.CAPTURE
                                      and e.amount > 0 then e.amount end), 0),
                   coalesce(sum(case when t.type = com.fintech.paymentledger.ledger.domain.LedgerTransactionType.REFUND
                                      and e.amount > 0 then e.amount end), 0)
            from LedgerEntry e join e.transaction t
            where t.paymentId > :after
            group by t.paymentId, t.tenantId
            order by t.paymentId""")
    List<Object[]> postedTotalsByPayment(@Param("after") java.util.UUID after, Pageable pageable);
}

