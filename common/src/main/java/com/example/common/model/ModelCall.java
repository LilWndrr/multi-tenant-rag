package com.example.common.model;

import java.util.UUID;

// Who a model call is for and why (both logged in model_calls), which model, and how to run it
public record ModelCall(UUID tenantId, String purpose, String model, Options options) {

    public ModelCall(UUID tenantId, String purpose, String model) {
        this(tenantId, purpose, model, Options.DEFAULT);
    }

    // For chat calls only; null leaves the provider's default.
    //   jsonSchema:      the reply must be JSON matching this schema (OpenRouter structured outputs)
    //   reasoningEffort: "low", "medium" or "high", for models that reason before answering
    public record Options(Double temperature, String jsonSchema, String reasoningEffort) {

        public static final Options DEFAULT = new Options(null, null, null);

        public static Options temperature(Double temperature) {
            return new Options(temperature, null, null);
        }
    }
}
