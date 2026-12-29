package com.example.common.model.openrouter;

import com.example.common.model.ModelCall;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenRouterChatSettingsTest {

    @Test
    void providersBecomeAnOrderThatMayFallBack_andReasoningAFlag() {
        Map<String, Object> body = new OpenRouterChatSettings("m/chat", List.of(" CoreWeave", "DeepInfra "), false, true)
                .extraBody(new ModelCall(null, "answer", "m/chat"));

        assertThat(body).containsEntry("provider", Map.of("order", List.of("CoreWeave", "DeepInfra"), "allow_fallbacks", true));
        assertThat(body).containsEntry("reasoning", Map.of("enabled", false));
    }

    // nothing configured (the worker, tests): OpenRouter's own defaults
    @Test
    void nothingSet_sendsNothingExtra() {
        ModelCall call = new ModelCall(null, "answer", "m/chat");
        assertThat(OpenRouterChatSettings.none().extraBody(call)).isEmpty();
        assertThat(new OpenRouterChatSettings("m/chat", List.of(""), null, true).extraBody(call)).isEmpty();
    }

    // the answer model's providers and reasoning setting were measured for it, not for the judge
    @Test
    void anotherModel_getsOnlyWhatItsCallAsksFor() {
        OpenRouterChatSettings settings = new OpenRouterChatSettings("m/chat", List.of("DeepInfra"), false, true);

        assertThat(settings.extraBody(new ModelCall(null, "judge", "m/judge"))).isEmpty();
        Map<String, Object> body = settings.extraBody(new ModelCall(null, "judge", "m/judge",
                new ModelCall.Options(0.0, "{\"type\": \"object\"}", "low")));
        assertThat(body).doesNotContainKey("provider");
        assertThat(body).containsEntry("reasoning", Map.of("effort", "low"));
        assertThat(body).containsEntry("response_format", Map.of("type", "json_schema", "json_schema",
                Map.of("name", "reply", "strict", true, "schema", Map.of("type", "object"))));
    }

    // the benchmark's setting: one provider or none, so prices and times aren't a mix
    @Test
    void withoutFallbacks_noOtherProviderMayAnswer() {
        Map<String, Object> body = new OpenRouterChatSettings("m/chat", List.of("DeepInfra"), false, false)
                .extraBody(new ModelCall(null, "answer", "m/chat"));

        assertThat(body.get("provider")).isEqualTo(Map.of("order", List.of("DeepInfra"), "allow_fallbacks", false));
    }
}
