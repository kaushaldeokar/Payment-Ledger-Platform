package com.fintech.paymentledger.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JwtService {
    private final SecretKey key;
    private final long accessTtlMs;
    private final long refreshTtlMs;

    public JwtService(@Value("${app.jwt.secret}") String secret,
                      @Value("${app.jwt.expiration-ms}") long accessTtlMs,
                      @Value("${app.jwt.refresh-expiration-ms}") long refreshTtlMs) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTtlMs = accessTtlMs;
        this.refreshTtlMs = refreshTtlMs;
    }

    public String accessToken(long userId, String tenantId, String merchantId, Role role) {
        return build(userId, tenantId, merchantId, role, "access", accessTtlMs);
    }

    public String refreshToken(long userId, String tenantId, String merchantId, Role role) {
        return build(userId, tenantId, merchantId, role, "refresh", refreshTtlMs);
    }

    public long accessTtlMs() { return accessTtlMs; }

    private String build(long userId, String tenantId, String merchantId, Role role, String type, long ttl) {
        Date now = new Date();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("tenant_id", tenantId)
                .claim("merchant_id", merchantId)
                .claim("roles", role.name())
                .claim("typ", type)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + ttl))
                .signWith(key)
                .compact();
    }

    /** Parses and validates a token of the expected type; throws JwtException otherwise. */
    public AuthPrincipal parse(String token, String expectedType) {
        Claims c = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        if (!expectedType.equals(c.get("typ", String.class))) {
            throw new JwtException("Wrong token type");
        }
        return new AuthPrincipal(Long.parseLong(c.getSubject()), c.get("tenant_id", String.class),
                c.get("merchant_id", String.class), Role.valueOf(c.get("roles", String.class)));
    }
}

