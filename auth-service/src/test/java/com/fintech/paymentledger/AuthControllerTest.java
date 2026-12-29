package com.fintech.paymentledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fintech.paymentledger.security.AuthPrincipal;
import com.fintech.paymentledger.security.JwtService;
import com.fintech.paymentledger.security.Role;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;

    private JsonNode login(String user, String pw, int expected) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", user, "password", pw))))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    @Test
    void loginIssuesTokenCarryingTenantAndRole() throws Exception {
        JsonNode t = login("merchant1", "merchant123", 200);
        AuthPrincipal p = jwt.parse(t.get("accessToken").asText(), "access");
        assertThat(p.tenantId()).isEqualTo("acme");
        assertThat(p.merchantId()).isEqualTo("M1");
        assertThat(p.role()).isEqualTo(Role.MERCHANT);
    }

    @Test
    void badPasswordIsRejected() throws Exception {
        login("merchant1", "nope", 401);
    }

    @Test
    void refreshTokenWorksButAccessTokenCannotBeUsedToRefresh() throws Exception {
        JsonNode t = login("admin", "admin123", 200);
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", t.get("refreshToken").asText()))))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("refreshToken", t.get("accessToken").asText()))))
                .andExpect(status().isUnauthorized());
    }
}

