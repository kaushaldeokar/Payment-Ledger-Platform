package com.fintech.paymentledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintech.paymentledger.common.event.PaymentEvent;
import com.fintech.paymentledger.payment.event.EventTransport;
import com.fintech.paymentledger.security.JwtService;
import com.fintech.paymentledger.security.Role;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentFlowTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    @MockBean EventTransport transport;

    private String merchant1() { return jwt.accessToken(1, "acme", "M1", Role.MERCHANT); }
    private String merchant2() { return jwt.accessToken(2, "globex", "M2", Role.MERCHANT); }
    private String admin() { return jwt.accessToken(3, "system", null, Role.ADMIN); }

    private JsonNode call(MockHttpServletRequestBuilder b, String token, Object body, int expected) throws Exception {
        b.accept(MediaType.APPLICATION_JSON);
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        String s = mvc.perform(b).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return s.isBlank() ? null : json.readTree(s);
    }

    private JsonNode initiate(String token, String order, String amount) throws Exception {
        return call(post("/api/v1/payments"), token, Map.of("orderId", order, "amount", amount, "currency", "USD",
                "paymentMethodToken", "tok_4242424242424242"), 200);
    }

    private List<PaymentEvent> publishedEvents(int times) {
        ArgumentCaptor<PaymentEvent> c = ArgumentCaptor.forClass(PaymentEvent.class);
        verify(transport, times(times)).send(c.capture());
        return c.getAllValues();
    }

    @Test
    void initiateIsIdempotentAndMasksPaymentMethod() throws Exception {
        String order = "ORD-" + UUID.randomUUID();
        JsonNode a = initiate(merchant1(), order, "100.00");
        JsonNode b = initiate(merchant1(), order, "100.00");
        assertThat(b.get("id").asText()).isEqualTo(a.get("id").asText());
        assertThat(a.get("status").asText()).isEqualTo("AUTHORIZED");
        assertThat(a.get("paymentMethod").asText()).endsWith("4242").startsWith("*");
        call(post("/api/v1/payments"), merchant1(), Map.of("orderId", order, "amount", "11.00", "currency", "USD",
                "paymentMethodToken", "tok_1"), 409);
    }

    @Test
    void captureAndRefundEmitOneEventEachEvenOnRetry() throws Exception {
        String t = merchant1();
        String id = initiate(t, "ORD-" + UUID.randomUUID(), "100.00").get("id").asText();

        call(post("/api/v1/payments/" + id + "/refund"), t, Map.of("refundId", "R0", "amount", "1"), 409); // not captured
        call(post("/api/v1/payments/" + id + "/capture"), t, Map.of("amount", "80.00"), 200);
        call(post("/api/v1/payments/" + id + "/capture"), t, Map.of("amount", "80.00"), 200); // retry

        String refundId = "R-" + UUID.randomUUID();
        call(post("/api/v1/payments/" + id + "/refund"), t, Map.of("refundId", refundId, "amount", "30"), 200);
        call(post("/api/v1/payments/" + id + "/refund"), t, Map.of("refundId", refundId, "amount", "30"), 200); // retry
        call(post("/api/v1/payments/" + id + "/refund"), t, Map.of("refundId", "R-big", "amount", "60"), 422);

        List<PaymentEvent> events = publishedEvents(2);
        assertThat(events).extracting(PaymentEvent::transactionId).containsExactly("CAP-" + id, "REF-" + refundId);
        assertThat(events.get(0).amount()).isEqualByComparingTo("80");
        assertThat(events.get(1).amount()).isEqualByComparingTo("30");

        JsonNode p = call(get("/api/v1/payments/" + id), t, null, 200);
        assertThat(p.get("status").asText()).isEqualTo("REFUNDED");
        assertThat(p.get("refundedAmount").decimalValue()).isEqualByComparingTo("30");
    }

    @Test
    void declinedPaymentFailsAndCannotBeCaptured() throws Exception {
        JsonNode p = call(post("/api/v1/payments"), merchant1(), Map.of("orderId", "ORD-" + UUID.randomUUID(),
                "amount", "10", "currency", "USD", "paymentMethodToken", "tok_decline"), 200);
        assertThat(p.get("status").asText()).isEqualTo("FAILED");
        call(post("/api/v1/payments/" + p.get("id").asText() + "/capture"), merchant1(), null, 409);
        verify(transport, never()).send(any());
    }

    @Test
    void tenantsAreIsolatedAndRolesEnforced() throws Exception {
        String id = initiate(merchant1(), "ORD-" + UUID.randomUUID(), "20.00").get("id").asText();

        call(get("/api/v1/payments/" + id), merchant2(), null, 404);
        call(post("/api/v1/payments/" + id + "/capture"), merchant2(), null, 404);
        call(get("/api/v1/payments/" + id), admin(), null, 200);
        call(post("/api/v1/payments"), admin(), Map.of("orderId", "X", "amount", "1", "currency", "USD",
                "paymentMethodToken", "t"), 403);
        call(get("/api/v1/payments"), null, null, 401);
    }

    @Test
    void internalFeedRequiresServiceKey() throws Exception {
        call(get("/internal/payments/reconciliation"), merchant1(), null, 403);
        mvc.perform(get("/internal/payments/reconciliation").header("X-Internal-Key", "dev-internal-key"))
                .andExpect(status().isOk());
    }
}

