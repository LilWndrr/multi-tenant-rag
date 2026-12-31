package com.example.api.apiKey;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// allowedOrigins is empty for a secret key
public record ApiKey(UUID id, String name, String prefix, ApiKeyType type, List<String> allowedOrigins,
                     OffsetDateTime createdAt, OffsetDateTime lastUsedAt, OffsetDateTime revokedAt) {}
