package com.fintech.paymentledger.payment.service;

import java.math.BigDecimal;
import java.util.Optional;

/** Port to the payment service provider. */
public interface PspClient {

    record AuthResult(boolean approved, String authCode, String declineReason) {}

    AuthResult authorize(String orderId, BigDecimal amount, String currency, String paymentMethodToken);

    void capture(String authCode, BigDecimal amount);

    void refund(String authCode, String refundId, BigDecimal amount);

    /** Net captured amount (captures - refunds) according to the PSP statement, if the PSP knows the auth code. */
    Optional<BigDecimal> statementNetAmount(String authCode);
}

