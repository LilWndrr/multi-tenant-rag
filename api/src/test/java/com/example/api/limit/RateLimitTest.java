package com.example.api.limit;

import com.example.api.TestcontainersConfiguration;
import com.example.api.apiKey.ApiKeyService;
import com.example.api.chat.ChatEvents;
import com.example.api.chat.ChatReply;
import com.example.api.chat.ChatService;
import com.example.api.tenant.TenantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Rate limits through the real filters and Redis (Task 45), with limits so low that no token comes back during a test:
// at 2 a minute that takes 30 seconds.
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = {"rag.limits.visitor-chat-per-minute=2", "rag.limits.key-chat-per-minute=3",
        "rag.limits.key-other-per-minute=4"})
class RateLimitTest {

    private static final String SITE = "https://client.com";

    @Autowired
    MockMvc mvc;
    @Autowired
    TenantService tenantService;
    @Autowired
    ApiKeyService apiKeyService;
    @Autowired
    StringRedisTemplate redis;
    @Autowired
    RateLimiter limiter;

    @MockitoBean
    ChatService chatService;

    UUID tenant;
    String publicKey;
    String secretKey;

    @BeforeEach
    void keys() {
        tenant = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        publicKey = apiKeyService.createPublic(tenant, "widget", List.of(SITE)).key();
        secretKey = apiKeyService.create(tenant, "server").key();
        when(chatService.answer(any(), any(), any(), any()))
                .thenReturn(new ChatReply("No.", new ChatEvents.Citations(false, List.of()), false));
    }

    private static MockHttpServletRequestBuilder ask(String key, String ip) {
        return ask(key, SITE, ip);
    }

    private static MockHttpServletRequestBuilder ask(String key, String origin, String ip) {
        return post("/v1/chat").header("Authorization", "Bearer " + key).header("Origin", origin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\": \"q\"}")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                });
    }

    // An allowed question is answered on another thread: without waiting, it could reach chatService during the next
    // test and be counted there
    private int statusOf(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mvc.perform(request).andReturn();
        int status = result.getResponse().getStatus();
        if (status == 200) {
            result.getAsyncResult(5_000);
        }
        return status;
    }

    @Test
    void aVisitorOverTheLimit_429_thatTheWidgetCanRead_andNothingRuns() throws Exception {
        assertThat(statusOf(ask(publicKey, "192.0.2.1"))).isEqualTo(200);
        assertThat(statusOf(ask(publicKey, "192.0.2.1"))).isEqualTo(200);
        var refused = mvc.perform(ask(publicKey, "192.0.2.1").header("X-Forwarded-For", "192.0.2.99"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Access-Control-Allow-Origin", SITE))
                .andExpect(header().string("Access-Control-Expose-Headers", "Retry-After"))
                .andReturn().getResponse();
        assertThat(Integer.parseInt(refused.getHeader("Retry-After"))).isBetween(20, 30);
        verify(chatService, after(200).times(2)).answer(any(), any(), any(), any());
    }

    @Test
    void aBlockedVisitor_doesNotUseUpTheKeysShare() throws Exception {
        for (int i = 0; i < 6; i++) {
            statusOf(ask(publicKey, "192.0.2.1"));
        }
        assertThat(statusOf(ask(publicKey, "192.0.2.2"))).isEqualTo(200);
        // the key's 3 are used now, so even a new visitor waits
        assertThat(statusOf(ask(publicKey, "192.0.2.3"))).isEqualTo(429);
    }

    @Test
    void aSecretKey_hasNoVisitorLimit_onlyItsOwn() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(statusOf(ask(secretKey, "192.0.2.1"))).isEqualTo(200);
        }
        assertThat(statusOf(ask(secretKey, "192.0.2.1"))).isEqualTo(429);
        // the public key of the same tenant has its own
        assertThat(statusOf(ask(publicKey, "192.0.2.1"))).isEqualTo(200);
    }

    @Test
    void otherRequests_areCountedApartFromChat() throws Exception {
        for (int i = 0; i < 4; i++) {
            mvc.perform(get("/v1/context").header("Authorization", "Bearer " + secretKey)).andExpect(status().isOk());
        }
        mvc.perform(get("/v1/context").header("Authorization", "Bearer " + secretKey))
                .andExpect(status().isTooManyRequests());
        assertThat(statusOf(ask(secretKey, "192.0.2.1"))).isEqualTo(200);
    }

    @Test
    void anotherSpellingOfTheChatAddress_isStillChat() throws Exception {
        for (int i = 0; i < 3; i++) {
            statusOf(ask(secretKey, "192.0.2.1"));
        }
        assertThat(statusOf(post(URI.create("/v1/chat;x=1")).header("Authorization", "Bearer " + secretKey)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\": \"q\"}"))).isEqualTo(429);
    }

    @Test
    void refusedRequestsAndPreflights_useNothing() throws Exception {
        for (int i = 0; i < 5; i++) {
            mvc.perform(ask(publicKey, "https://other.com", "192.0.2.1"))
                    .andExpect(status().isForbidden());
            mvc.perform(options("/v1/chat").header("Origin", SITE).header("Access-Control-Request-Method", "POST"))
                    .andExpect(status().isNoContent());
        }
        assertThat(statusOf(ask(publicKey, "192.0.2.1"))).isEqualTo(200);
    }

    @Test
    void requestsAtTheSameMoment_neverGetMoreThanTheLimit() throws Exception {
        Callable<Boolean> take = () -> limiter.take("rate:test:" + tenant, 10).isZero();
        try (var threads = Executors.newFixedThreadPool(200)) {
            long allowed = 0;
            for (var result : threads.invokeAll(Collections.nCopies(2000, take))) {
                allowed += result.get() ? 1 : 0;
            }
            assertThat(allowed).isEqualTo(10);
        }
    }

    @Test
    void aTokenComesBack_afterTheTimeItSaid() throws Exception {
        String bucket = "rate:test:" + tenant;
        for (int i = 0; i < 60; i++) {
            assertThat(limiter.take(bucket, 60)).isZero();
        }
        Duration wait = limiter.take(bucket, 60);
        assertThat(wait).isBetween(Duration.ofMillis(1), Duration.ofSeconds(1));
        Thread.sleep(wait.plusMillis(5));
        assertThat(limiter.take(bucket, 60)).isZero();
        assertThat(limiter.take(bucket, 60)).isPositive();
    }

    @Test
    void theAddressIsForgottenAfterTheWindow() throws Exception {
        statusOf(ask(publicKey, "192.0.2.77"));
        var keys = redis.keys("rate:visitor:*:192.0.2.77");
        assertThat(keys).hasSize(1);
        assertThat(redis.getExpire(keys.iterator().next())).isBetween(1L, 60L);
    }

    @Test
    void withoutRedis_requestsAreLetThroughQuickly() {
        var factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 1),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(200)).build());
        factory.afterPropertiesSet();
        factory.start();
        try {
            var unreachable = new RateLimiter(new StringRedisTemplate(factory));
            long start = System.nanoTime();
            for (int i = 0; i < 3; i++) {
                assertThat(unreachable.take("rate:test", 1)).isZero();
            }
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        } finally {
            factory.destroy();
        }
    }

    @Test
    void anIpv6Visitor_isTheWholeNetwork() {
        assertThat(RateLimitFilter.visitor("192.0.2.1")).isEqualTo("192.0.2.1");
        assertThat(RateLimitFilter.visitor("2001:db8:1:2:aaaa::1"))
                .isEqualTo(RateLimitFilter.visitor("2001:db8:1:2:bbbb::9%eth0"))
                .isNotEqualTo(RateLimitFilter.visitor("2001:db8:1:3:aaaa::1"));
    }
}
