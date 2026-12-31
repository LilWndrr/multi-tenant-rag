package com.example.api.apiKey;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ApiKeyRepository {

    private static final String COLUMNS = "id, name, prefix, type, allowed_origins, created_at, last_used_at, revoked_at";

    private final JdbcClient jdbc;

    public ApiKeyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public ApiKey create(UUID tenantId, String prefix, byte[] keyHash, String name, ApiKeyType type,
                         List<String> allowedOrigins) {
        return jdbc.sql("""
                insert into api_keys (tenant_id, prefix, key_hash, name, type, allowed_origins)
                values (:tenantId, :prefix, :keyHash, :name, :type, cast(:allowedOrigins as text[]))
                returning\s""" + COLUMNS)
                .param("tenantId", tenantId).param("prefix", prefix)
                .param("keyHash", keyHash)
                .param("name", name)
                .param("type", type.value())
                .param("allowedOrigins", allowedOrigins.toArray(String[]::new))
                .query(ApiKeyRepository::apiKey)
                .single();
    }

    public List<ApiKey> getByTenant(UUID tenantId) {
        return jdbc.sql("select " + COLUMNS + " from api_keys where tenant_id = :tenantId order by created_at desc")
                .param("tenantId", tenantId)
                .query(ApiKeyRepository::apiKey).list();
    }

    // empty when the tenant has no such public key, or it is revoked
    public Optional<ApiKey> updateAllowedOrigins(UUID id, UUID tenantId, List<String> allowedOrigins) {
        return jdbc.sql("""
                update api_keys set allowed_origins = cast(:allowedOrigins as text[])
                where id = :id and tenant_id = :tenantId and type = 'public' and revoked_at is null
                returning\s""" + COLUMNS)
                .param("id", id).param("tenantId", tenantId)
                .param("allowedOrigins", allowedOrigins.toArray(String[]::new))
                .query(ApiKeyRepository::apiKey).optional();
    }

    public boolean revoke(UUID id, UUID tenantId) {
        return jdbc.sql("""
                update api_keys set revoked_at = coalesce(revoked_at,now())
                where id = :id and tenant_id = :tenantId
                """).param("id", id).param("tenantId", tenantId).update() == 1;
    }

    public Optional<AuthenticatedKey> getApiKeyByHash(byte[] hashKey) {
        return jdbc.sql("""
                select k.id as api_key_id, k.tenant_id, t.language_profile, k.type, k.allowed_origins
                from api_keys k
                join tenants t on t.id = k.tenant_id
                where k.key_hash = :hash and k.revoked_at is null
                """)
                .param("hash", hashKey)
                .query((rs, row) -> new AuthenticatedKey(rs.getObject("api_key_id", UUID.class),
                        rs.getObject("tenant_id", UUID.class), rs.getString("language_profile"),
                        type(rs), allowedOrigins(rs)))
                .optional();
    }

    private static ApiKey apiKey(ResultSet rs, int row) throws SQLException {
        return new ApiKey(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("prefix"),
                type(rs), allowedOrigins(rs), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("last_used_at", OffsetDateTime.class), rs.getObject("revoked_at", OffsetDateTime.class));
    }

    private static ApiKeyType type(ResultSet rs) throws SQLException {
        return ApiKeyType.of(rs.getString("type")).orElseThrow();
    }

    private static List<String> allowedOrigins(ResultSet rs) throws SQLException {
        return List.of((String[]) rs.getArray("allowed_origins").getArray());
    }
}
