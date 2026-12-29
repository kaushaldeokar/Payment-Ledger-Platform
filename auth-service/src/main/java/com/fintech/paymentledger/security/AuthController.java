package com.fintech.paymentledger.security;

import com.fintech.paymentledger.common.exception.ApiException;
import io.jsonwebtoken.JwtException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
    public record RefreshRequest(@NotBlank String refreshToken) {}
    public record TokenResponse(String accessToken, String refreshToken, long expiresInMs) {}

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    public AuthController(UserRepository users, PasswordEncoder encoder, JwtService jwt) {
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest req) {
        AppUser u = users.findByUsername(req.username())
                .filter(x -> encoder.matches(req.password(), x.getPasswordHash()))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS", "Invalid credentials"));
        return tokens(u);
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest req) {
        try {
            AuthPrincipal p = jwt.parse(req.refreshToken(), "refresh");
            AppUser u = users.findById(p.userId())
                    .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "BAD_TOKEN", "Invalid token"));
            return tokens(u);
        } catch (JwtException | IllegalArgumentException e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "BAD_TOKEN", "Invalid token");
        }
    }

    private TokenResponse tokens(AppUser u) {
        return new TokenResponse(
                jwt.accessToken(u.getId(), u.getTenantId(), u.getMerchantId(), u.getRole()),
                jwt.refreshToken(u.getId(), u.getTenantId(), u.getMerchantId(), u.getRole()),
                jwt.accessTtlMs());
    }
}

