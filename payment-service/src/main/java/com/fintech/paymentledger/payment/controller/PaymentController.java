package com.fintech.paymentledger.payment.controller;

import com.fintech.paymentledger.common.Masking;
import com.fintech.paymentledger.payment.domain.Payment;
import com.fintech.paymentledger.payment.domain.PaymentStatus;
import com.fintech.paymentledger.payment.service.PaymentService;
import com.fintech.paymentledger.payment.service.PaymentService.InitiateCommand;
import com.fintech.paymentledger.security.AuthPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    public record InitiateRequest(
            @NotBlank String orderId,
            @NotNull @DecimalMin("0.01") BigDecimal amount,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
            @NotBlank String paymentMethodToken) {}

    public record CaptureRequest(@DecimalMin("0.01") BigDecimal amount) {}

    public record RefundRequest(@NotBlank String refundId, @NotNull @DecimalMin("0.01") BigDecimal amount) {}

    public record PaymentResponse(UUID id, String orderId, String merchantId, String tenantId, BigDecimal amount,
                                  BigDecimal capturedAmount, BigDecimal refundedAmount, String currency,
                                  String paymentMethod, PaymentStatus status, String pspAuthCode,
                                  String failureReason, Instant createdAt, Instant updatedAt) {
        static PaymentResponse from(Payment p) {
            return new PaymentResponse(p.getId(), p.getOrderId(), p.getMerchantId(), p.getTenantId(), p.getAmount(),
                    p.getCapturedAmount(), p.getRefundedAmount(), p.getCurrency(),
                    Masking.mask(p.getPaymentMethod()), p.getStatus(), p.getPspAuthCode(), p.getFailureReason(),
                    p.getCreatedAt(), p.getUpdatedAt());
        }
    }

    private final PaymentService service;

    public PaymentController(PaymentService service) { this.service = service; }

    @PostMapping
    @PreAuthorize("hasRole('MERCHANT')")
    public ResponseEntity<PaymentResponse> initiate(@AuthenticationPrincipal AuthPrincipal who,
                                                    @Valid @RequestBody InitiateRequest r) {
        Payment p = service.initiate(who, new InitiateCommand(r.orderId(), r.amount(), r.currency(), r.paymentMethodToken()));
        return ResponseEntity.ok(PaymentResponse.from(p));
    }

    @PostMapping("/{id}/capture")
    @PreAuthorize("hasRole('MERCHANT')")
    public PaymentResponse capture(@AuthenticationPrincipal AuthPrincipal who, @PathVariable UUID id,
                                   @Valid @RequestBody(required = false) CaptureRequest r) {
        return PaymentResponse.from(service.capture(who, id, r == null ? null : r.amount()));
    }

    @PostMapping("/{id}/refund")
    @PreAuthorize("hasRole('MERCHANT')")
    public PaymentResponse refund(@AuthenticationPrincipal AuthPrincipal who, @PathVariable UUID id,
                                  @Valid @RequestBody RefundRequest r) {
        return PaymentResponse.from(service.refund(who, id, r.refundId(), r.amount()));
    }

    @PostMapping("/{id}/settle")
    @PreAuthorize("hasRole('ADMIN')")
    public PaymentResponse settle(@PathVariable UUID id) {
        return PaymentResponse.from(service.settle(id));
    }

    @GetMapping("/{id}")
    public PaymentResponse get(@AuthenticationPrincipal AuthPrincipal who, @PathVariable UUID id) {
        return PaymentResponse.from(service.get(who, id));
    }

    @GetMapping
    public Page<PaymentResponse> search(@AuthenticationPrincipal AuthPrincipal who,
                                        @RequestParam(required = false) PaymentStatus status,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size) {
        var pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return service.search(who, status, pageable).map(PaymentResponse::from);
    }
}

