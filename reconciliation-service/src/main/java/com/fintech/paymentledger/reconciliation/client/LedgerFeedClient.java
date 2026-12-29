package com.fintech.paymentledger.reconciliation.client;

import com.fintech.paymentledger.reconciliation.client.Feeds.PostingPage;
import com.fintech.paymentledger.reconciliation.client.Feeds.PostingRow;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class LedgerFeedClient {
    private final RestClient http;

    public LedgerFeedClient(@Value("${app.services.ledger-url}") String baseUrl,
                            @Value("${app.internal.api-key}") String key) {
        this.http = RestClient.builder().baseUrl(baseUrl).defaultHeader("X-Internal-Key", key).build();
    }

    public List<PostingRow> fetchAll() {
        List<PostingRow> all = new ArrayList<>();
        UUID cursor = null;
        do {
            UUID after = cursor;
            PostingPage page = http.get().uri(b -> {
                b.path("/internal/ledger/postings").queryParam("size", 1000);
                if (after != null) b.queryParam("after", after);
                return b.build();
            }).retrieve().body(PostingPage.class);
            all.addAll(page.content());
            cursor = page.nextCursor();
        } while (cursor != null);
        return all;
    }
}

