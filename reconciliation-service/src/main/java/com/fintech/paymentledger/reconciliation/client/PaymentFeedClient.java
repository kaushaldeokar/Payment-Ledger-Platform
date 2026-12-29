package com.fintech.paymentledger.reconciliation.client;

import com.fintech.paymentledger.reconciliation.client.Feeds.PaymentPage;
import com.fintech.paymentledger.reconciliation.client.Feeds.PaymentRow;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class PaymentFeedClient {
    private final RestClient http;

    public PaymentFeedClient(@Value("${app.services.payment-url}") String baseUrl,
                             @Value("${app.internal.api-key}") String key) {
        this.http = RestClient.builder().baseUrl(baseUrl).defaultHeader("X-Internal-Key", key).build();
    }

    public List<PaymentRow> fetchAll() {
        List<PaymentRow> all = new ArrayList<>();
        UUID cursor = null;
        do {
            UUID after = cursor;
            PaymentPage page = http.get().uri(b -> {
                b.path("/internal/payments/reconciliation").queryParam("size", 1000);
                if (after != null) b.queryParam("after", after);
                return b.build();
            }).retrieve().body(PaymentPage.class);
            all.addAll(page.content());
            cursor = page.nextCursor();
        } while (cursor != null);
        return all;
    }
}

