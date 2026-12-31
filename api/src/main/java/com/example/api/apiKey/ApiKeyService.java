package com.example.api.apiKey;

import com.example.api.helpers.ApiKeyGenerator;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class ApiKeyService {


    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyGenerator generator = new ApiKeyGenerator();
    public ApiKeyService(ApiKeyRepository apiKeyRepository) {
        this.apiKeyRepository = apiKeyRepository;
    }

    public CreatedApiKey create (UUID tenantId, String name)  {
        return create(tenantId, name, ApiKeyType.SECRET, List.of());
    }

    /** a key for the chat widget, which works only from these websites */
    public CreatedApiKey createPublic(UUID tenantId, String name, List<String> allowedOrigins) {
        return create(tenantId, name, ApiKeyType.PUBLIC, AllowedOrigins.check(allowedOrigins));
    }

    private CreatedApiKey create(UUID tenantId, String name, ApiKeyType type, List<String> allowedOrigins) {
        String key = generator.newKey(type.keyPrefix());
        String prefix = key.substring(0, 10);
        ApiKey saved = apiKeyRepository.create(tenantId, prefix, ApiKeyGenerator.hash(key), name, type, allowedOrigins);
        return new CreatedApiKey(saved.id(), saved.name(), saved.prefix(), saved.type(), saved.allowedOrigins(),
                saved.createdAt(), key);
    }

    public Optional<ApiKey> updateAllowedOrigins(UUID id, UUID tenantId, List<String> allowedOrigins) {
        return apiKeyRepository.updateAllowedOrigins(id, tenantId, AllowedOrigins.check(allowedOrigins));
    }


    public boolean revoke (UUID id, UUID tenantId){
        return apiKeyRepository.revoke(id,tenantId);
    }

    public List<ApiKey> getByTenant(UUID tenantId){
        return apiKeyRepository.getByTenant(tenantId);
    }
}
