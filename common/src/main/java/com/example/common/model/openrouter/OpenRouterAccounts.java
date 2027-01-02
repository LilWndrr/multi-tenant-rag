package com.example.common.model.openrouter;

import com.example.common.providerkey.ClientKeys;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// Which OpenRouter account pays for a tenant's calls: its own, if it gave us a key, else the platform's
// (docs/decisions.md, Task 47). Each key gets its own models: Spring AI accepts an API key in a request's options but
// ignores it there, and the platform would pay.
@Component
public class OpenRouterAccounts {

    // clientKey is null for the platform's account
    record Account(ChatModel chatModel, EmbeddingModel embeddingModel, String clientKey) {

        boolean ownKey() {
            return clientKey != null;
        }

        @Override
        public String toString() {        // records print every field by default, the key too
            return "Account[ownKey=" + ownKey() + "]";
        }
    }

    private final Account platform;
    private final ClientKeys clientKeys;
    private final String baseUrl;
    // a model keeps its connections open, so it is reused while the key stays the same
    private final Map<UUID, Account> accounts = new ConcurrentHashMap<>();

    public OpenRouterAccounts(ChatModel chatModel, EmbeddingModel embeddingModel, ClientKeys clientKeys,
                              @Value("${spring.ai.openai.base-url:https://openrouter.ai/api/v1}") String baseUrl) {
        this.platform = new Account(chatModel, embeddingModel, null);
        this.clientKeys = clientKeys;
        this.baseUrl = baseUrl;
    }

    Account of(UUID tenantId) {
        Optional<String> key = clientKeys.find(tenantId);
        if (key.isEmpty()) {
            if (tenantId != null) {
                accounts.remove(tenantId);
            }
            return platform;
        }
        return accounts.compute(tenantId, (id, known) ->
                known != null && known.clientKey().equals(key.get()) ? known : create(key.get()));
    }

    // no retries here, as for the platform's models: OpenRouterRetry is the only retry layer
    private Account create(String key) {
        return new Account(
                OpenAiChatModel.builder()
                        .options(OpenAiChatOptions.builder().baseUrl(baseUrl).apiKey(key).maxRetries(0).build()).build(),
                OpenAiEmbeddingModel.builder()
                        .options(OpenAiEmbeddingOptions.builder().baseUrl(baseUrl).apiKey(key).maxRetries(0).build()).build(),
                key);
    }
}
