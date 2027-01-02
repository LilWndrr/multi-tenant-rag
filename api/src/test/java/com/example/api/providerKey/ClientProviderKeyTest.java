package com.example.api.providerKey;

import com.example.api.TestcontainersConfiguration;
import com.example.api.apiKey.ApiKeyService;
import com.example.api.tenant.TenantService;
import com.example.common.profile.LanguageProfiles;
import com.example.common.tenant.TenantTransactions;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// A client's own OpenRouter key (Task 47) through the real endpoints, gateway and Spring AI. A local server plays
// OpenRouter and writes down which key each request carried: that decides who pays.
@SpringBootTest(properties = {"rag.client-keys.master-key=00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff",
        "spring.ai.openai.api-key=platform-key", "logging.level.org.springframework.web=DEBUG",
        "logging.level.com.example=TRACE", "logging.level.org.springframework.ai=TRACE"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ClientProviderKeyTest {

    private static final HttpServer OPENROUTER = openRouter();
    private static final Map<String, List<String>> KEYS_BY_PATH = new ConcurrentHashMap<>();
    private static final Map<String, Integer> REFUSALS = new ConcurrentHashMap<>();   // key -> status for model calls

    @DynamicPropertySource
    static void openRouterAddress(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.openai.base-url", () -> "http://127.0.0.1:" + OPENROUTER.getAddress().getPort() + "/api/v1");
    }

    @AfterAll
    static void stop() {
        OPENROUTER.stop(0);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    TenantService tenantService;
    @Autowired
    ApiKeyService apiKeyService;
    @Autowired
    TenantTransactions tenantTransactions;
    @Autowired
    LanguageProfiles profiles;
    @Autowired
    JdbcClient jdbc;

    UUID tenant;
    String apiKey;
    String clientKey;

    @BeforeEach
    void aClientWithADocument() {
        KEYS_BY_PATH.clear();
        tenant = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        apiKey = apiKeyService.create(tenant, "server").key();
        clientKey = "sk-or-client-" + UUID.randomUUID();
        tenantTransactions.run(tenant, () -> {
            UUID document = jdbc.sql("""
                            insert into documents (tenant_id, file_name, content_type, size_bytes, checksum, s3_key, status)
                            values (:t, 'ports.md', 'text/markdown', 1, decode(md5(random()::text), 'hex'), 'k', 'ready') returning id
                            """)
                    .param("t", tenant).query(UUID.class).single();
            long chunk = jdbc.sql("""
                            insert into chunks (tenant_id, document_id, ordinal, content, token_count, ts_config)
                            values (:t, :d, 0, 'The kubelet port is 10250.', 8, cast(:config as regconfig)) returning id
                            """)
                    .param("t", tenant).param("d", document).param("config", profiles.get("en").textSearchConfig()).query(Long.class).single();
            jdbc.sql("insert into chunk_embeddings (chunk_id, tenant_id, model, embedding) values (:c, :t, :m, cast(:v as vector))")
                    .param("c", chunk).param("t", tenant).param("m", profiles.get("en").embeddingModel())
                    .param("v", vector()).update();
        });
    }

    private ResultActions admin(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer test-token"));
    }

    private ResultActions save(UUID tenant, String key) throws Exception {
        return admin(put("/admin/tenants/{t}/provider-key", tenant).contentType(MediaType.APPLICATION_JSON)
                .content("{\"key\": \"" + key + "\"}"));
    }

    private String ask(String question) throws Exception {
        var result = mvc.perform(post("/v1/chat").header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\": \"" + question + "\"}")).andReturn();
        result.getAsyncResult(20_000);
        return result.getResponse().getContentAsString();
    }

    private static void assertEveryModelCallUsed(String key) {
        for (String path : List.of("/api/v1/embeddings", "/api/v1/rerank", "/api/v1/chat/completions")) {
            assertThat(KEYS_BY_PATH.get(path)).as(path).isNotEmpty().containsOnly("Bearer " + key);
        }
    }

    @Test
    void allModelCallsUseTheClientsKey_untilItIsReplacedOrRemoved() throws Exception {
        assertThat(ask("Which port does the kubelet use?")).contains("event:citations").doesNotContain("event:error");
        assertEveryModelCallUsed("platform-key");

        save(tenant, clientKey).andExpect(status().isOk());
        KEYS_BY_PATH.clear();
        assertThat(ask("What is the kubelet port?")).contains("event:citations");
        assertEveryModelCallUsed(clientKey);

        String second = clientKey + "-2";
        save(tenant, second).andExpect(status().isOk());
        KEYS_BY_PATH.clear();
        ask("Kubelet port number?");
        assertEveryModelCallUsed(second);

        // what each paid for is counted apart
        mvc.perform(get("/v1/usage").header("Authorization", "Bearer " + apiKey))
                .andExpect(jsonPath("$.days[?(@.purpose == 'answer' && @.ownKey == true)].requests").value(hasItem(2)))
                .andExpect(jsonPath("$.days[?(@.purpose == 'answer' && @.ownKey == false)].requests").value(hasItem(1)));

        admin(delete("/admin/tenants/{t}/provider-key", tenant)).andExpect(status().isNoContent());
        KEYS_BY_PATH.clear();
        ask("The port of the kubelet?");
        assertEveryModelCallUsed("platform-key");
    }

    @Test
    void oneClientsKey_isNeverUsedForAnother() throws Exception {
        save(tenant, clientKey).andExpect(status().isOk());
        aClientWithADocument();
        ask("What is the kubelet port?");
        assertEveryModelCallUsed("platform-key");
    }

    @Test
    void aRefusedKey_isAnError_andThePlatformNeverPaysInstead() throws Exception {
        save(tenant, clientKey).andExpect(status().isOk());
        for (int status : List.of(401, 402, 403)) {
            REFUSALS.put("Bearer " + clientKey, status);
            KEYS_BY_PATH.clear();
            assertThat(ask("What is the kubelet port, take " + status + "?")).contains("event:error").doesNotContain("event:token");
            assertThat(KEYS_BY_PATH.values().stream().flatMap(List::stream)).containsOnly("Bearer " + clientKey);
        }
    }

    @Test
    void theKeyIsStoredEncrypted_andNeverReturnedOrLogged(CapturedOutput log) throws Exception {
        String saved = save(tenant, clientKey).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String read = admin(get("/admin/tenants/{t}/provider-key", tenant)).andExpect(status().isOk())
                .andExpect(jsonPath("$.savedAt").isNotEmpty()).andReturn().getResponse().getContentAsString();
        String list = admin(get("/admin/tenants")).andReturn().getResponse().getContentAsString();
        ask("What is the kubelet port?");
        REFUSALS.put("Bearer " + clientKey, 401);
        ask("What is the kubelet port now?");

        byte[] stored = jdbc.sql("select encrypted_key from client_provider_keys where tenant_id = :t").param("t", tenant)
                .query((rs, n) -> rs.getBytes(1)).single();
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("sk-or");
        assertThat(saved + read + list).doesNotContain("sk-or");
        assertThat(log.getAll()).contains("ProviderKeyRequest[key=***]").doesNotContain(clientKey);
    }

    @Test
    void onlyAUsableKeyIsSaved() throws Exception {
        for (String bad : List.of("", "short", "sk-or-with space", "sk-or-refused", "sk-or-management")) {
            save(tenant, bad).andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").isNotEmpty());
        }
        save(tenant, "sk-or-unclear").andExpect(status().isBadGateway());
        save(UUID.randomUUID(), clientKey).andExpect(status().isNotFound());
        admin(get("/admin/tenants/{t}/provider-key", tenant)).andExpect(status().isNotFound());
        admin(delete("/admin/tenants/{t}/provider-key", tenant)).andExpect(status().isNotFound());
        mvc.perform(get("/admin/tenants/{t}/provider-key", tenant)).andExpect(status().isUnauthorized());
    }

    private static String vector() {
        return "[" + String.join(",", Collections.nCopies(1024, "0.01")) + "]";
    }

    private static HttpServer openRouter() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String key = exchange.getRequestHeaders().getFirst("Authorization");
                exchange.getRequestBody().readAllBytes();
                int status = 200;
                String type = "application/json";
                String body;
                if (path.endsWith("/key")) {
                    status = key.contains("refused") ? 401 : key.contains("unclear") ? 500 : 200;
                    body = "{\"data\": {\"is_management_key\": " + key.contains("management") + "}}";
                } else {
                    KEYS_BY_PATH.computeIfAbsent(path, p -> new CopyOnWriteArrayList<>()).add(key);
                    if (REFUSALS.containsKey(key)) {
                        status = REFUSALS.get(key);
                        body = "{\"error\": {\"message\": \"refused\", \"code\": " + status + "}}";
                    } else if (path.endsWith("/embeddings")) {
                        body = "{\"object\": \"list\", \"model\": \"m/embed\", \"data\": [{\"object\": \"embedding\", \"index\": 0,"
                                + " \"embedding\": " + vector() + "}], \"usage\": {\"prompt_tokens\": 5, \"total_tokens\": 5}}";
                    } else if (path.endsWith("/rerank")) {
                        body = "{\"results\": [{\"index\": 0, \"relevance_score\": 0.9}], \"usage\": {\"total_tokens\": 9}}";
                    } else {
                        type = "text/event-stream";
                        String chunk = "data: {\"id\": \"1\", \"object\": \"chat.completion.chunk\", \"created\": 1, \"model\": \"m/chat\","
                                + " \"choices\": [%s]%s}\n\n";
                        body = chunk.formatted("{\"index\": 0, \"delta\": {\"role\": \"assistant\", \"content\": \"10250 [1].\"},"
                                + " \"finish_reason\": \"stop\"}", "")
                                + chunk.formatted("", ", \"usage\": {\"prompt_tokens\": 20, \"completion_tokens\": 4,"
                                + " \"total_tokens\": 24, \"cost\": 0.001}") + "data: [DONE]\n\n";
                    }
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", type);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
