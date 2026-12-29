package com.example.common.model.openrouter;

import com.example.common.model.ModelCall;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// OpenRouter-only request fields for chat calls (docs/decisions.md, Tasks 24 and 31).
// providers and reasoning were measured for the answer model (rag.models.chat) and are sent only with it; another
// model, like the evaluation's judge, gets only what its call asks for.
// providers: OpenRouter otherwise spreads requests over every provider of a model, and a prompt cache lives at one
// provider, so a repeat would miss it. The list is an order, not a lock: if the first is down the next one answers,
// unless chat-fallbacks is false: the benchmark wants one provider's prices and times, not a mix (Task 38).
// reasoning: the answer step needs no hidden reasoning; with it on, answers took 3 to 10 s and several times the tokens.
@Component
public class OpenRouterChatSettings {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String chatModel;
    private final List<String> providers;
    private final Boolean reasoning;
    private final boolean fallbacks;

    public OpenRouterChatSettings(@Value("${rag.models.chat:}") String chatModel,
                                  @Value("${rag.models.chat-providers:}") List<String> providers,
                                  @Value("${rag.models.chat-reasoning:#{null}}") Boolean reasoning,
                                  @Value("${rag.models.chat-fallbacks:true}") boolean fallbacks) {
        this.chatModel = chatModel;
        this.providers = providers.stream().map(String::trim).filter(p -> !p.isEmpty()).toList();
        this.reasoning = reasoning;
        this.fallbacks = fallbacks;
    }

    public static OpenRouterChatSettings none() {
        return new OpenRouterChatSettings("", List.of(), null, true);
    }

    Map<String, Object> extraBody(ModelCall call) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (call.model().equals(chatModel)) {
            if (!providers.isEmpty()) {
                body.put("provider", Map.of("order", providers, "allow_fallbacks", fallbacks));
            }
            if (reasoning != null) {
                body.put("reasoning", Map.of("enabled", reasoning));
            }
        }
        if (call.options().reasoningEffort() != null) {
            body.put("reasoning", Map.of("effort", call.options().reasoningEffort()));
        }
        if (call.options().jsonSchema() != null) {
            body.put("response_format", Map.of("type", "json_schema", "json_schema",
                    Map.of("name", "reply", "strict", true, "schema", JSON.readValue(call.options().jsonSchema(), Map.class))));
        }
        return body;
    }
}
