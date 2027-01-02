package com.example.api.limit;

import com.example.api.TestcontainersConfiguration;
import com.example.api.apiKey.ApiKeyService;
import com.example.api.chat.ChatEvents;
import com.example.api.chat.ChatReply;
import com.example.api.chat.ChatService;
import com.example.api.tenant.TenantService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// The daily quota and the spending cap (Task 46), from usage written the way the gateway writes it.
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = {"rag.limits.tenant-tokens-per-day=1000", "rag.limits.platform-usd-per-day=0.5"})
class DailyLimitsTest {

    private static final String SITE = "https://client.com";

    @Autowired
    MockMvc mvc;
    @Autowired
    TenantService tenantService;
    @Autowired
    ApiKeyService apiKeyService;
    @Autowired
    JdbcClient jdbc;

    @MockitoBean
    ChatService chatService;

    UUID tenant;
    String key;

    @BeforeEach
    void aTenant() {
        tenant = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        key = apiKeyService.createPublic(tenant, "widget", List.of(SITE)).key();
        when(chatService.answer(any(), any(), any(), any()))
                .thenReturn(new ChatReply("No.", new ChatEvents.Citations(false, List.of()), false));
    }

    @AfterEach
    void forgetUsage() {
        jdbc.sql("delete from usage_daily").update();
    }

    private void used(UUID tenant, String purpose, int input, int output, String usd, OffsetDateTime at) {
        jdbc.sql("""
                        insert into model_calls (tenant_id, purpose, provider, model, status, input_tokens, output_tokens,
                                                 cost_usd, latency_ms, created_at)
                        values (:tenant, :purpose, 'p', 'm', 'ok', :input, :output, :usd, 1, :at)
                        """)
                .param("tenant", tenant).param("purpose", purpose).param("input", input).param("output", output)
                .param("usd", new BigDecimal(usd)).param("at", at).update();
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private ResultActions ask() throws Exception {
        return mvc.perform(post("/v1/chat").header("Authorization", "Bearer " + key).header("Origin", SITE)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\": \"q\"}"));
    }

    // The answer is written on another thread: without waiting, it could reach chatService after the test has moved on
    private void askAndWaitForTheAnswer() throws Exception {
        ask().andExpect(status().isOk()).andReturn().getAsyncResult(5_000);
    }

    private ResultActions admin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer test-token"));
    }

    private ResultActions setQuota(UUID tenant, String json) throws Exception {
        return admin(put("/admin/tenants/{t}/quota", tenant).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void theQuota_countsInputAndOutput_andTheErrorSaysWhyAndUntilWhen() throws Exception {
        used(tenant, "answer", 900, 99, "0.001", now());
        askAndWaitForTheAnswer();

        used(tenant, "answer", 0, 1, "0.001", now());
        clearInvocations(chatService);
        String wait = ask().andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("daily_quota_reached"))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(header().string("Access-Control-Allow-Origin", SITE))
                .andExpect(header().string("Access-Control-Expose-Headers", "Retry-After"))
                .andReturn().getResponse().getHeader("Retry-After");
        OffsetDateTime opens = now().plusSeconds(Long.parseLong(wait));
        assertThat(opens.getHour()).isZero();
        assertThat(opens.getMinute()).isZero();
        verifyNoInteractions(chatService);
    }

    @Test
    void yesterday_uploads_andOtherClients_dontCountTowardTheQuota() throws Exception {
        UUID other = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        used(tenant, "answer", 5000, 0, "0.001", now().minusDays(1));
        used(tenant, "ingestion-embedding", 5000, 0, "0.001", now());
        used(other, "answer", 5000, 0, "0.001", now());
        askAndWaitForTheAnswer();
    }

    @Test
    void theSpendingCap_countsEveryone_alsoCallsForNoClient() throws Exception {
        UUID other = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        used(other, "ingestion-embedding", 1, 0, "0.3", now());
        used(null, "judge", 1, 0, "0.1", now());
        used(other, "answer", 1, 0, "5", now().minusDays(1));
        askAndWaitForTheAnswer();

        used(other, "rerank", 0, 0, "0.1", now());
        ask().andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("spending_limit_reached"));
    }

    // Task 47; only the row matters here, not what it decrypts to
    @Test
    void aClientWithItsOwnProviderKey_hasNeitherLimit_andItsSpendingIsNotOurs() throws Exception {
        UUID payer = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        used(payer, "answer", 1, 0, "9", now());
        jdbc.sql("update usage_daily set own_key = true where tenant_id = :t").param("t", payer).update();
        used(tenant, "answer", 5000, 0, "0.001", now());
        ask().andExpect(jsonPath("$.code").value("daily_quota_reached"));   // not the spending cap

        used(null, "judge", 1, 0, "1", now());
        jdbc.sql("insert into client_provider_keys (tenant_id, encrypted_key) values (:t, '\\x00')").param("t", tenant).update();
        askAndWaitForTheAnswer();

        jdbc.sql("delete from client_provider_keys").update();
        ask().andExpect(status().isTooManyRequests());
    }

    @Test
    void oneClientsQuota_canBeChanged_stoppedAndReset() throws Exception {
        used(tenant, "answer", 1500, 0, "0.001", now());
        ask().andExpect(status().isTooManyRequests());

        setQuota(tenant, "{\"dailyTokens\": 2000}").andExpect(status().isOk())
                .andExpect(jsonPath("$.dailyTokenQuota").value(2000));
        askAndWaitForTheAnswer();
        admin(get("/admin/tenants"))
                .andExpect(jsonPath("$[?(@.id == '" + tenant + "')].dailyTokenQuota").value(2000));

        admin(delete("/admin/tenants/{t}/quota", tenant)).andExpect(status().isOk())
                .andExpect(jsonPath("$.dailyTokenQuota").isEmpty());
        ask().andExpect(status().isTooManyRequests());

        forgetUsage();
        setQuota(tenant, "{\"dailyTokens\": 0}").andExpect(status().isOk());
        ask().andExpect(status().isTooManyRequests());
    }

    @Test
    void aBadQuota_400_andAnUnknownClient_404() throws Exception {
        setQuota(tenant, "{}").andExpect(status().isBadRequest());
        setQuota(tenant, "{\"dailyTokens\": -1}").andExpect(status().isBadRequest());
        setQuota(UUID.randomUUID(), "{\"dailyTokens\": 1}").andExpect(status().isNotFound());
        admin(delete("/admin/tenants/{t}/quota", UUID.randomUUID())).andExpect(status().isNotFound());
        mvc.perform(put("/admin/tenants/{t}/quota", tenant).contentType(MediaType.APPLICATION_JSON)
                .content("{\"dailyTokens\": 1}")).andExpect(status().isUnauthorized());
    }
}
