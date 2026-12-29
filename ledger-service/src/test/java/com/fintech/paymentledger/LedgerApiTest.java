package com.fintech.paymentledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintech.paymentledger.common.event.PaymentEvent;
import com.fintech.paymentledger.security.JwtService;
import com.fintech.paymentledger.security.Role;
import com.fintech.paymentledger.ledger.service.LedgerService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LedgerApiTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    @Autowired LedgerService ledger;

    private JsonNode call(MockHttpServletRequestBuilder b, String token, Object body, int expected) throws Exception {
        b.accept(MediaType.APPLICATION_JSON);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        String s = mvc.perform(b).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return s.isBlank() ? null : json.readTree(s);
    }

    private PaymentEvent event(String tenant, String merchant, UUID paymentId, PaymentEvent.Type type, String amount, String txId) {
        return PaymentEvent.of(type, tenant, paymentId, "ORD", merchant, new BigDecimal(amount), "USD", txId);
    }

    @Test
    void capturePostsBalancedEntriesAndIsIdempotent() throws Exception {
        String tenant = "t-" + UUID.randomUUID();
        UUID pid = UUID.randomUUID();
        var cap = event(tenant, "M1", pid, PaymentEvent.Type.CAPTURED, "100", "CAP-" + pid);
        ledger.applyPaymentEvent(cap);
        ledger.applyPaymentEvent(cap); // redelivery

        String token = jwt.accessToken(1, tenant, "M1", Role.MERCHANT);
        JsonNode accounts = call(get("/api/v1/ledger/accounts"), token, null, 200);
        BigDecimal sum = BigDecimal.ZERO;
        for (JsonNode a : accounts) {
            sum = sum.add(a.get("balance").decimalValue());
            if ("MERCHANT_RECEIVABLE".equals(a.get("accountType").asText())) {
                assertThat(a.get("balance").decimalValue()).isEqualByComparingTo("100");
            }
        }
        assertThat(sum).isEqualByComparingTo("0"); // receivable + clearing = 0

        ledger.applyPaymentEvent(event(tenant, "M1", pid, PaymentEvent.Type.REFUNDED, "40", "REF-1"));
        JsonNode summary = call(get("/api/v1/ledger/summary"), token, null, 200);
        assertThat(summary.get("totalReceivables").decimalValue()).isEqualByComparingTo("100");
        assertThat(summary.get("totalRepayments").decimalValue()).isEqualByComparingTo("40");
        assertThat(summary.get("outstanding").decimalValue()).isEqualByComparingTo("60");
    }

    @Test
    void refundBeyondBalanceIsRejected() {
        String tenant = "t-" + UUID.randomUUID();
        UUID pid = UUID.randomUUID();
        ledger.applyPaymentEvent(event(tenant, "M1", pid, PaymentEvent.Type.CAPTURED, "10", "CAP-" + pid));
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, () ->
                ledger.applyPaymentEvent(event(tenant, "M1", pid, PaymentEvent.Type.REFUNDED, "50", "REF-big")));
    }

    @Test
    void tenantsAreIsolatedAndTransfersAreAdminOnly() throws Exception {
        String tenant = "t-" + UUID.randomUUID();
        UUID pid = UUID.randomUUID();
        ledger.applyPaymentEvent(event(tenant, "M1", pid, PaymentEvent.Type.CAPTURED, "10", "CAP-" + pid));

        String owner = jwt.accessToken(1, tenant, "M1", Role.MERCHANT);
        String otherTenant = jwt.accessToken(2, "other-" + tenant, "M1", Role.MERCHANT);
        String admin = jwt.accessToken(3, "system", null, Role.ADMIN);

        long accountId = call(get("/api/v1/ledger/accounts"), owner, null, 200).get(0).get("id").asLong();
        call(get("/api/v1/ledger/accounts/" + accountId + "/balance"), owner, null, 200);
        call(get("/api/v1/ledger/accounts/" + accountId + "/balance"), otherTenant, null, 404);
        call(get("/api/v1/ledger/accounts/" + accountId + "/entries"), otherTenant, null, 404);
        call(get("/api/v1/ledger/accounts/" + accountId + "/balance"), admin, null, 200);
        call(post("/api/v1/ledger/transfers"), owner, Map.of("transactionId", "x", "fromAccountId", accountId,
                "toAccountId", accountId + 1, "amount", "1"), 403);
        call(get("/api/v1/ledger/accounts"), null, null, 401);
    }

    @Test
    void internalPostingFeedRequiresServiceKeyAndAggregatesPerPayment() throws Exception {
        String tenant = "t-" + UUID.randomUUID();
        UUID pid = UUID.randomUUID();
        ledger.applyPaymentEvent(event(tenant, "M1", pid, PaymentEvent.Type.CAPTURED, "100", "CAP-" + pid));
        ledger.applyPaymentEvent(event(tenant, "M1", pid, PaymentEvent.Type.REFUNDED, "25", "REF-" + pid));

        call(get("/internal/ledger/postings"), jwt.accessToken(1, tenant, "M1", Role.MERCHANT), null, 403);
        String body = mvc.perform(get("/internal/ledger/postings?size=1000").header("X-Internal-Key", "dev-internal-key"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode row = null;
        for (JsonNode r : json.readTree(body).get("content")) {
            if (pid.toString().equals(r.get("paymentId").asText())) row = r;
        }
        assertThat(row).isNotNull();
        assertThat(row.get("capturedTotal").decimalValue()).isEqualByComparingTo("100");
        assertThat(row.get("refundedTotal").decimalValue()).isEqualByComparingTo("25");
    }
}

