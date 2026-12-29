package com.fintech.paymentledger.payment.service;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * In-memory PSP simulator. Payment method tokens ending in "decline" are declined;
 * everything else is approved. It keeps a statement so reconciliation has something to compare.
 */
@Component
public class SimulatedPspClient implements PspClient {
    private final Map<String, BigDecimal> net = new ConcurrentHashMap<>();
    private final Map<String, Boolean> processedRefunds = new ConcurrentHashMap<>();

    @Override
    public AuthResult authorize(String orderId, BigDecimal amount, String currency, String token) {
        if (token.toLowerCase().endsWith("decline")) {
            return new AuthResult(false, null, "Card declined");
        }
        return new AuthResult(true, "AUTH-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(), null);
    }

    @Override
    public void capture(String authCode, BigDecimal amount) {
        net.merge(authCode, amount, BigDecimal::add);
    }

    @Override
    public void refund(String authCode, String refundId, BigDecimal amount) {
        // PSP-side idempotency on refund id
        if (processedRefunds.putIfAbsent(authCode + ":" + refundId, true) == null) {
            net.merge(authCode, amount.negate(), BigDecimal::add);
        }
    }

    @Override
    public Optional<BigDecimal> statementNetAmount(String authCode) {
        return Optional.ofNullable(net.get(authCode));
    }
}

