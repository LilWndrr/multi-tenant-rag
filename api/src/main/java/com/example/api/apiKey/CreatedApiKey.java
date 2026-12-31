package com.example.api.apiKey;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record CreatedApiKey(UUID id, String name, String prefix, ApiKeyType type, List<String> allowedOrigins,
                            OffsetDateTime createdAt, String key) {
    @Override
    public String toString() {        // records print every field by default, the key too
        return "CreatedApiKey[id=" + id + ", prefix=" + prefix + "]";
    }
}
