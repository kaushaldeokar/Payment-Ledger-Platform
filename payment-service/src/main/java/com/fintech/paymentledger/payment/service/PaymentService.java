package com.fintech.paymentledger.payment.service;

import com.fintech.paymentledger.common.Masking;
import com.fintech.paymentledger.common.exception.ApiException;
import com.fintech.paymentledger.payment.domain.Payment;
import com.fintech.paymentledger.payment.domain.PaymentRefund;
import com.fintech.paymentledger.payment.domain.PaymentStatus;
import com.fintech.paymentledger.common.event.PaymentEvent;
import com.fintech.paymentledger.payment.repository.PaymentRefundRepository;
import com.fintech.paymentledger.payment.repository.PaymentRepository;
import com.fintech.paymentledger.security.AuthPrincipal;
import java.math.BigDecimal;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PaymentService {
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    public record InitiateCommand(String orderId, BigDecimal amount, String currency, String paymentMethodToken) {}

    private final PaymentRepository payments;
    private final PaymentRefundRepository refunds;
    private final PspClient psp;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;

    public PaymentService(PaymentRepository payments, PaymentRefundRepository refunds, PspClient psp,
                          ApplicationEventPublisher events, PlatformTransactionManager tm) {
        this.payments = payments;
        this.refunds = refunds;
        this.psp = psp;
        this.events = events;
        this.tx = new TransactionTemplate(tm);
    }

    /**
     * Idempotent on (tenant, orderId). The INITIATED row is committed before the PSP call so that a
     * retry arriving mid-authorization finds the row instead of double-charging, and no DB
     * connection is held while waiting on the PSP.
     */
    public Payment initiate(AuthPrincipal who, InitiateCommand cmd) {
        requireMerchant(who);
        Payment existing = payments.findByTenantIdAndOrderId(who.tenantId(), cmd.orderId()).orElse(null);
        if (existing != null) return sameRequestOrConflict(existing, who, cmd);

        Payment created;
        try {
            created = tx.execute(s -> payments.saveAndFlush(newPayment(who, cmd)));
        } catch (DataIntegrityViolationException race) {
            Payment winner = payments.findByTenantIdAndOrderId(who.tenantId(), cmd.orderId()).orElseThrow(() -> race);
            return sameRequestOrConflict(winner, who, cmd);
        }

        PspClient.AuthResult auth = psp.authorize(cmd.orderId(), cmd.amount(), cmd.currency(), cmd.paymentMethodToken());
        log.info("PSP authorization for order {} method {} approved={}", cmd.orderId(),
                Masking.mask(cmd.paymentMethodToken()), auth.approved());
        return tx.execute(s -> {
            Payment p = payments.lockById(created.getId()).orElseThrow();
            if (auth.approved()) {
                p.setPspAuthCode(auth.authCode());
                p.transitionTo(PaymentStatus.AUTHORIZED);
            } else {
                p.setFailureReason(auth.declineReason());
                p.transitionTo(PaymentStatus.FAILED);
            }
            return p;
        });
    }

    @Transactional
    public Payment capture(AuthPrincipal who, UUID id, BigDecimal requested) {
        Payment p = lockOwned(who, id);
        BigDecimal amount = requested != null ? requested : p.getAmount();
        if (p.getStatus() != PaymentStatus.AUTHORIZED) {
            if (p.getCapturedAmount().signum() > 0
                    && (requested == null || p.getCapturedAmount().compareTo(requested) == 0)) {
                return p; // retry of an already-applied capture
            }
            throw ApiException.conflict("INVALID_TRANSITION", "Payment is " + p.getStatus() + ", cannot capture");
        }
        if (amount.signum() <= 0 || amount.compareTo(p.getAmount()) > 0) {
            throw ApiException.unprocessable("INVALID_AMOUNT", "Capture must be > 0 and <= authorized amount " + p.getAmount());
        }
        psp.capture(p.getPspAuthCode(), amount);
        p.setCapturedAmount(amount);
        p.transitionTo(PaymentStatus.CAPTURED);
        events.publishEvent(PaymentEvent.of(PaymentEvent.Type.CAPTURED, p.getTenantId(), p.getId(), p.getOrderId(),
                p.getMerchantId(), amount, p.getCurrency(), "CAP-" + p.getId()));
        return p;
    }

    @Transactional
    public Payment refund(AuthPrincipal who, UUID id, String refundId, BigDecimal amount) {
        Payment p = lockOwned(who, id);
        PaymentRefund prior = refunds.findByTenantIdAndRefundId(p.getTenantId(), refundId).orElse(null);
        if (prior != null) {
            if (prior.getPaymentId().equals(id) && prior.getAmount().compareTo(amount) == 0) return p;
            throw ApiException.conflict("REFUND_ID_REUSED", "refundId already used for a different refund");
        }
        if (!p.getStatus().canTransitionTo(PaymentStatus.REFUNDED)) {
            throw ApiException.conflict("INVALID_TRANSITION", "Payment is " + p.getStatus() + ", cannot refund");
        }
        if (amount.compareTo(p.refundableAmount()) > 0) {
            throw ApiException.unprocessable("REFUND_EXCEEDS_CAPTURE",
                    "Refund " + amount + " exceeds refundable amount " + p.refundableAmount());
        }
        psp.refund(p.getPspAuthCode(), refundId, amount);
        PaymentRefund r = new PaymentRefund();
        r.setPaymentId(p.getId());
        r.setTenantId(p.getTenantId());
        r.setRefundId(refundId);
        r.setAmount(amount);
        refunds.save(r);
        p.setRefundedAmount(p.getRefundedAmount().add(amount));
        p.transitionTo(PaymentStatus.REFUNDED);
        events.publishEvent(PaymentEvent.of(PaymentEvent.Type.REFUNDED, p.getTenantId(), p.getId(), p.getOrderId(),
                p.getMerchantId(), amount, p.getCurrency(), "REF-" + refundId));
        return p;
    }

    @Transactional
    public Payment settle(UUID id) {
        Payment p = payments.lockById(id).orElseThrow(() -> ApiException.notFound("Payment"));
        if (p.getStatus() == PaymentStatus.SETTLED) return p;
        p.transitionTo(PaymentStatus.SETTLED);
        return p;
    }

    @Transactional(readOnly = true)
    public Payment get(AuthPrincipal who, UUID id) {
        return who.isAdmin()
                ? payments.findById(id).orElseThrow(() -> ApiException.notFound("Payment"))
                : payments.findByIdAndTenantIdAndMerchantId(id, who.tenantId(), who.merchantId())
                        .orElseThrow(() -> ApiException.notFound("Payment"));
    }

    @Transactional(readOnly = true)
    public Page<Payment> search(AuthPrincipal who, PaymentStatus status, Pageable pageable) {
        return who.isAdmin()
                ? payments.searchAll(status, pageable)
                : payments.searchForMerchant(who.tenantId(), who.merchantId(), status, pageable);
    }

    private Payment lockOwned(AuthPrincipal who, UUID id) {
        Payment p = payments.lockById(id).orElseThrow(() -> ApiException.notFound("Payment"));
        boolean owned = who.isAdmin()
                || (p.getTenantId().equals(who.tenantId()) && p.getMerchantId().equals(who.merchantId()));
        if (!owned) throw ApiException.notFound("Payment"); // 404, not 403: don't reveal other tenants' ids
        return p;
    }

    private Payment sameRequestOrConflict(Payment p, AuthPrincipal who, InitiateCommand cmd) {
        boolean same = p.getMerchantId().equals(who.merchantId())
                && p.getAmount().compareTo(cmd.amount()) == 0
                && p.getCurrency().equals(cmd.currency());
        if (!same) {
            throw ApiException.conflict("ORDER_ID_REUSED", "orderId already used with different parameters");
        }
        return p;
    }

    private Payment newPayment(AuthPrincipal who, InitiateCommand cmd) {
        Payment p = new Payment();
        p.setId(UUID.randomUUID());
        p.setTenantId(who.tenantId());
        p.setMerchantId(who.merchantId());
        p.setOrderId(cmd.orderId());
        p.setAmount(cmd.amount());
        p.setCurrency(cmd.currency());
        p.setPaymentMethod(cmd.paymentMethodToken());
        return p;
    }

    private void requireMerchant(AuthPrincipal who) {
        if (who.isAdmin() || who.merchantId() == null) {
            throw ApiException.badRequest("MERCHANT_REQUIRED", "Only merchant users can initiate payments");
        }
    }
}

