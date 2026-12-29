package com.fintech.paymentledger.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Demo users so the API can be exercised immediately. Disable with SEED_DEMO_DATA=false. */
@Component
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true")
public class DataSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);
    private final UserRepository users;
    private final PasswordEncoder encoder;

    public DataSeeder(UserRepository users, PasswordEncoder encoder) {
        this.users = users;
        this.encoder = encoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed("admin", "admin123", "system", Role.ADMIN, null);
        seed("merchant1", "merchant123", "acme", Role.MERCHANT, "M1");
        seed("merchant2", "merchant123", "globex", Role.MERCHANT, "M2");
    }

    private void seed(String username, String pw, String tenant, Role role, String merchantId) {
        if (users.findByUsername(username).isPresent()) return;
        AppUser u = new AppUser();
        u.setUsername(username);
        u.setPasswordHash(encoder.encode(pw));
        u.setTenantId(tenant);
        u.setRole(role);
        u.setMerchantId(merchantId);
        users.save(u);
        log.info("Seeded demo user {} ({})", username, role);
    }
}

