package com.example.api.apiKey;

import java.util.List;
import java.util.UUID;

public record AuthenticatedKey(UUID apiKeyId, UUID tenantId, String languageProfile, ApiKeyType type,
                               List<String> allowedOrigins) {
}
