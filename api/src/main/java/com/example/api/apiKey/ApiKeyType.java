package com.example.api.apiKey;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Arrays;
import java.util.Optional;

// SECRET is for a client's server and reaches everything under /v1. PUBLIC is for the chat widget: any visitor can
// read it in the page, so it only asks questions, and only from its allowed websites (docs/decisions.md, Task 43).
public enum ApiKeyType {
    SECRET("secret", "rk_"),
    PUBLIC("public", "pk_");

    private final String value;
    private final String keyPrefix;

    ApiKeyType(String value, String keyPrefix) {
        this.value = value;
        this.keyPrefix = keyPrefix;
    }

    @JsonValue
    public String value() {        // as in the database and in JSON
        return value;
    }

    public String keyPrefix() {
        return keyPrefix;
    }

    public static Optional<ApiKeyType> of(String value) {
        return Arrays.stream(values()).filter(type -> type.value.equals(value)).findFirst();
    }
}
