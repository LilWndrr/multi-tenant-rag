package com.example.common.model.openrouter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

// Asks OpenRouter about a key (GET /key, free) before it is saved.
@Component
public class OpenRouterKeyCheck {

    public enum Result { USABLE, REFUSED, UNKNOWN }   // UNKNOWN: OpenRouter gave no clear answer

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final URI endpoint;

    public OpenRouterKeyCheck(@Value("${spring.ai.openai.base-url:https://openrouter.ai/api/v1}") String baseUrl) {
        this.endpoint = URI.create(baseUrl.replaceAll("/+$", "") + "/key");
    }

    public Result check(String key) {
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(endpoint).timeout(TIMEOUT)
                    .header("Authorization", "Bearer " + key).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 401 || response.statusCode() == 403) {
                return Result.REFUSED;
            }
            if (response.statusCode() != 200) {
                return Result.UNKNOWN;
            }
            // a management key is real but can't call models
            JsonNode data = JSON.readTree(response.body()).path("data");
            return data.path("is_management_key").asBoolean(false) ? Result.REFUSED : Result.USABLE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.UNKNOWN;
        } catch (IOException | RuntimeException e) {
            return Result.UNKNOWN;
        }
    }
}
