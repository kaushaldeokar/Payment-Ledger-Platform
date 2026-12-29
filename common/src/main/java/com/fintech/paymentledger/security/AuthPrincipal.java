package com.fintech.paymentledger.security;

/** Identity extracted from the JWT. All tenant scoping derives from this, never from request input. */
public record AuthPrincipal(long userId, String tenantId, String merchantId, Role role) {
    public boolean isAdmin() { return role == Role.ADMIN; }
}

