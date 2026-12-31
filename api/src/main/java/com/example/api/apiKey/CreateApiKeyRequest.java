package com.example.api.apiKey;

import java.util.List;

// without a type it is a secret key
public record CreateApiKeyRequest(String name, String type, List<String> allowedOrigins) {
}
