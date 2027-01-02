package com.example.common.providerkey;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

// Clients' own OpenRouter keys. Only the encrypted form reaches the database.
@Repository
public class ClientKeys {

    private final JdbcClient jdbc;
    private final KeyCipher cipher;

    public ClientKeys(JdbcClient jdbc, KeyCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    // read for every model call, so a replaced or removed key counts from the next one
    public Optional<String> find(UUID tenantId) {
        if (tenantId == null) {
            return Optional.empty();
        }
        return jdbc.sql("select encrypted_key from client_provider_keys where tenant_id = :tenant")
                .param("tenant", tenantId).query((rs, n) -> rs.getBytes(1)).optional()
                .map(stored -> cipher.decrypt(tenantId, stored));
    }

    public OffsetDateTime save(UUID tenantId, String key) {
        return jdbc.sql("""
                        insert into client_provider_keys (tenant_id, encrypted_key) values (:tenant, :key)
                        on conflict (tenant_id) do update set encrypted_key = excluded.encrypted_key, saved_at = now()
                        returning saved_at
                        """)
                .param("tenant", tenantId).param("key", cipher.encrypt(tenantId, key))
                .query(OffsetDateTime.class).single();
    }

    public boolean delete(UUID tenantId) {
        return jdbc.sql("delete from client_provider_keys where tenant_id = :tenant").param("tenant", tenantId).update() > 0;
    }

    public Optional<OffsetDateTime> savedAt(UUID tenantId) {
        return jdbc.sql("select saved_at from client_provider_keys where tenant_id = :tenant")
                .param("tenant", tenantId).query(OffsetDateTime.class).optional();
    }
}
