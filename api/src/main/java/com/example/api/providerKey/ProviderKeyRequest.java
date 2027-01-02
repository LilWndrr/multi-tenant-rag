package com.example.api.providerKey;

public record ProviderKeyRequest(String key) {
    // Spring's DEBUG logging prints the request body object; the key must never reach a log
    @Override
    public String toString() {
        return "ProviderKeyRequest[key=" + (key == null ? "null" : "***") + "]";
    }
}
