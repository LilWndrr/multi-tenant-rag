package com.example.api.apiKey;

import com.example.api.TestcontainersConfiguration;
import com.example.api.chat.ChatEvents;
import com.example.api.chat.ChatReply;
import com.example.api.chat.ChatService;
import com.example.api.tenant.TenantService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Keys for the chat widget (Task 43). The answer itself is replaced: this checks who may ask.
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PublicKeyTest {

    private static final String ADMIN = "Bearer test-token";
    private static final String SITE = "https://client.com";
    private static final String ALLOW_ORIGIN = "Access-Control-Allow-Origin";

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

    @BeforeEach
    void aTenant() {
        tenant = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        when(chatService.answer(any(), any(), any(), any()))
                .thenReturn(new ChatReply("No.", new ChatEvents.Citations(false, List.of()), false));
    }

    private CreatedApiKey publicKey() {
        return apiKeyService.createPublic(tenant, "widget", List.of(SITE));
    }

    private static MockHttpServletRequestBuilder ask(String key, String origin) {
        var request = post("/v1/chat").header("Authorization", "Bearer " + key)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\": \"q\"}");
        return origin == null ? request : request.header("Origin", origin);
    }

    private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request, String json) {
        return request.header("Authorization", ADMIN).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    // asking

    @Test
    void anAllowedWebsite_getsAnAnswerItsPageMayRead() throws Exception {
        mvc.perform(ask(publicKey().key(), SITE))
                .andExpect(status().isOk())
                .andExpect(header().string(ALLOW_ORIGIN, SITE))
                .andExpect(header().string("Vary", containsString("Origin")))
                .andReturn().getAsyncResult(5_000);
        verify(chatService).answer(eq(tenant), any(), any(), any());
    }

    @Test
    void anUnlistedWebsite_403_beforeAnythingRuns() throws Exception {
        String key = publicKey().key();
        for (String origin : List.of("https://other.com", "http://client.com", "https://client.com:8443",
                "https://www.client.com", "https://client.com.other.com", "null", "")) {
            mvc.perform(ask(key, origin))
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist(ALLOW_ORIGIN));
        }
        verifyNoInteractions(chatService);
    }

    @Test
    void withoutAnOrigin_403() throws Exception {
        mvc.perform(ask(publicKey().key(), null)).andExpect(status().isForbidden());
        verifyNoInteractions(chatService);
    }

    @Test
    void theWebsitesOfAnotherKey_dontCount() throws Exception {
        apiKeyService.createPublic(tenant, "second", List.of("https://second.com"));
        mvc.perform(ask(publicKey().key(), "https://second.com")).andExpect(status().isForbidden());
    }

    @Test
    void aBadQuestionFromAnAllowedWebsite_isAnErrorThePageMayRead() throws Exception {
        mvc.perform(post("/v1/chat").header("Authorization", "Bearer " + publicKey().key()).header("Origin", SITE)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(ALLOW_ORIGIN, SITE));
    }

    @Test
    void aRevokedKey_401() throws Exception {
        CreatedApiKey key = publicKey();
        apiKeyService.revoke(key.id(), tenant);
        mvc.perform(ask(key.key(), SITE)).andExpect(status().isUnauthorized());
        verifyNoInteractions(chatService);
    }

    // everything but asking

    @Test
    void aPublicKey_reachesNothingElse() throws Exception {
        String key = publicKey().key();
        UUID document = UUID.randomUUID();
        for (var request : List.of(get("/v1/documents"), post("/v1/documents"), get("/v1/documents/" + document),
                put("/v1/documents/" + document), request(HttpMethod.DELETE, "/v1/documents/" + document),
                get("/v1/usage"), get("/v1/context"), get("/v1/chat"), post("/v1/chat/"),
                post(URI.create("/v1/chat;x=1")), post(URI.create("/v1/chat/../documents")))) {
            mvc.perform(request.header("Authorization", "Bearer " + key).header("Origin", SITE))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(chatService);
    }

    // the browser's question before the question

    @Test
    void aPreflightForChat_isAnsweredWithoutAKey() throws Exception {
        mvc.perform(options("/v1/chat").header("Origin", "https://any.com")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "authorization,content-type"))
                .andExpect(status().isNoContent())
                .andExpect(header().string(ALLOW_ORIGIN, "*"))
                .andExpect(header().string("Access-Control-Allow-Methods", "POST"))
                .andExpect(header().string("Access-Control-Allow-Headers", "Authorization, Content-Type"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        verifyNoInteractions(chatService);
    }

    @Test
    void aPreflightForDocuments_401() throws Exception {
        mvc.perform(options("/v1/documents").header("Origin", SITE).header("Access-Control-Request-Method", "DELETE"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(ALLOW_ORIGIN));
    }

    // secret keys

    @Test
    void aSecretKey_worksAsBefore_andNoPageMayReadItsAnswers() throws Exception {
        String key = apiKeyService.create(tenant, "server").key();
        mvc.perform(get("/v1/context").header("Authorization", "Bearer " + key)).andExpect(status().isOk());
        mvc.perform(ask(key, SITE))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(ALLOW_ORIGIN))
                .andReturn().getAsyncResult(5_000);
    }

    @Test
    void bearerWithNothingAfterIt_401() throws Exception {
        mvc.perform(get("/v1/context").header("Authorization", "Bearer")).andExpect(status().isUnauthorized());
    }

    // the admin side

    @Test
    void create_returnsAPublicKey_andTheListShowsItsWebsites() throws Exception {
        mvc.perform(admin(post("/admin/tenants/{t}/api-keys", tenant),
                        "{\"name\": \"widget\", \"type\": \"public\", \"allowedOrigins\": [\"https://Client.com\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.key").value(startsWith("pk_")))
                .andExpect(jsonPath("$.type").value("public"))
                .andExpect(jsonPath("$.allowedOrigins[0]").value(SITE));

        mvc.perform(get("/admin/tenants/{t}/api-keys", tenant).header("Authorization", ADMIN))
                .andExpect(jsonPath("$[0].type").value("public"))
                .andExpect(jsonPath("$[0].allowedOrigins[0]").value(SITE))
                .andExpect(jsonPath("$[0].key").doesNotExist());
    }

    @Test
    void create_withoutGoodWebsites_400_andSaysWhy() throws Exception {
        for (String fields : List.of("\"type\": \"public\"", "\"type\": \"public\", \"allowedOrigins\": []",
                "\"type\": \"public\", \"allowedOrigins\": [\"*\"]")) {
            mvc.perform(admin(post("/admin/tenants/{t}/api-keys", tenant), "{\"name\": \"widget\", " + fields + "}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value(containsString("website")));
        }
        for (String fields : List.of("\"type\": \"other\"", "\"allowedOrigins\": [\"https://client.com\"]")) {
            mvc.perform(admin(post("/admin/tenants/{t}/api-keys", tenant), "{\"name\": \"widget\", " + fields + "}"))
                    .andExpect(status().isBadRequest());
        }
        assertThat(apiKeyService.getByTenant(tenant)).isEmpty();
    }

    @Test
    void aNewList_countsFromTheNextRequest() throws Exception {
        CreatedApiKey key = publicKey();
        String body = mvc.perform(admin(put("/admin/tenants/{t}/api-keys/{k}/allowed-origins", tenant, key.id()),
                        "{\"allowedOrigins\": [\"https://new.com\"]}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(body, "$.allowedOrigins")).containsExactly("https://new.com");

        mvc.perform(ask(key.key(), SITE)).andExpect(status().isForbidden());
        mvc.perform(ask(key.key(), "https://new.com")).andExpect(status().isOk());
    }

    @Test
    void theList_canOnlyBeChangedOnThisTenantsWorkingPublicKeys() throws Exception {
        UUID other = tenantService.create("t-" + UUID.randomUUID(), "en").id();
        CreatedApiKey key = publicKey();
        CreatedApiKey secret = apiKeyService.create(tenant, "server");
        CreatedApiKey revoked = publicKey();
        apiKeyService.revoke(revoked.id(), tenant);
        String json = "{\"allowedOrigins\": [\"https://new.com\"]}";

        mvc.perform(admin(put("/admin/tenants/{t}/api-keys/{k}/allowed-origins", other, key.id()), json))
                .andExpect(status().isNotFound());
        for (UUID id : List.of(secret.id(), revoked.id(), UUID.randomUUID())) {
            mvc.perform(admin(put("/admin/tenants/{t}/api-keys/{k}/allowed-origins", tenant, id), json))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(admin(put("/admin/tenants/{t}/api-keys/{k}/allowed-origins", tenant, key.id()),
                        "{\"allowedOrigins\": []}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.sql("select allowed_origins[1] from api_keys where id = :id").param("id", key.id())
                .query(String.class).single()).isEqualTo(SITE);
    }
}
