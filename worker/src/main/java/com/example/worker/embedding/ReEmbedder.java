package com.example.worker.embedding;

import com.example.common.model.ModelCall;
import com.example.common.model.ModelEmbedResponse;
import com.example.common.model.ModelGateway;
import com.example.common.profile.LanguageProfile;
import com.example.common.profile.LanguageProfiles;
import com.example.common.tenant.TenantTransactions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

// After a profile's embedding model changes (docs/decisions.md, Task 32): every chunk without a vector from its tenant's
// current model gets one, then the tenant's vectors from other models are deleted. Until then retrieval finds no vectors
// for the new model and answers from full-text search alone; nothing else breaks. Run once per change, with the
// worker's listener off: scripts/reembed.sh. Safe to run again: done chunks are skipped.
@Component
@ConditionalOnProperty(name = "rag.reembed", havingValue = "true")
public class ReEmbedder implements ApplicationRunner {

    private record Chunk(long id, String text) {}

    private final ModelGateway modelGateway;
    private final LanguageProfiles profiles;
    private final TenantTransactions tenantTransactions;
    private final JdbcClient jdbc;
    private final int batchSize;

    public ReEmbedder(ModelGateway modelGateway, LanguageProfiles profiles, TenantTransactions tenantTransactions,
                      JdbcClient jdbc, @Value("${rag.embedding.batch-size}") int batchSize) {
        this.modelGateway = modelGateway;
        this.profiles = profiles;
        this.tenantTransactions = tenantTransactions;
        this.jdbc = jdbc;
        this.batchSize = batchSize;
    }

    @Override
    public void run(ApplicationArguments args) {
        record Tenant(UUID id, String name, String profile) {}
        List<Tenant> tenants = jdbc.sql("select id, name, language_profile from tenants order by name")
                .query((rs, n) -> new Tenant(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("language_profile")))
                .list();
        for (Tenant tenant : tenants) {
            LanguageProfile profile = profiles.get(tenant.profile());
            int[] counts = reEmbed(tenant.id(), profile);
            System.out.printf("%s: %d chunks embedded with %s, %d vectors of other models deleted%n",
                    tenant.name(), counts[0], profile.embeddingModel(), counts[1]);
        }
    }

    // one tenant: {chunks embedded, vectors of other models deleted}
    public int[] reEmbed(UUID tenant, LanguageProfile profile) {
        int embedded = embedMissing(tenant, profile);
        int dropped = tenantTransactions.run(tenant, () -> jdbc.sql("delete from chunk_embeddings where model <> :model")
                .param("model", profile.embeddingModel()).update());
        return new int[]{embedded, dropped};
    }

    private int embedMissing(UUID tenant, LanguageProfile profile) {
        // the text ChunkEmbedder embeds at ingestion: heading path, a blank line, content
        List<Chunk> missing = tenantTransactions.run(tenant, () -> jdbc.sql("""
                        select c.id, case when coalesce(c.heading_path, '') = '' then c.content
                                          else c.heading_path || E'\\n\\n' || c.content end as text
                        from chunks c
                        where not exists (select 1 from chunk_embeddings e where e.chunk_id = c.id and e.model = :model)
                        order by c.id""")
                .param("model", profile.embeddingModel())
                .query((rs, n) -> new Chunk(rs.getLong("id"), rs.getString("text"))).list());
        ModelCall call = new ModelCall(tenant, "reembedding", profile.embeddingModel());
        for (int from = 0; from < missing.size(); from += batchSize) {
            List<Chunk> batch = missing.subList(from, Math.min(from + batchSize, missing.size()));
            ModelEmbedResponse response = modelGateway.embed(call, batch.stream().map(Chunk::text).toList());
            if (response.vectors().size() != batch.size()) {
                throw new IllegalStateException("expected " + batch.size() + " vectors, got " + response.vectors().size());
            }
            tenantTransactions.run(tenant, () -> {
                for (int i = 0; i < batch.size(); i++) {
                    float[] vector = response.vectors().get(i);
                    if (vector.length != profile.embeddingDimensions()) {
                        throw new IllegalStateException("expected " + profile.embeddingDimensions() + " dimensions, got " + vector.length);
                    }
                    jdbc.sql("""
                                    insert into chunk_embeddings (chunk_id, tenant_id, model, embedding)
                                    values (:chunk, :tenant, :model, cast(:embedding as vector))""")
                            .param("chunk", batch.get(i).id()).param("tenant", tenant).param("model", profile.embeddingModel())
                            .param("embedding", Arrays.toString(vector)).update();
                }
            });
        }
        return missing.size();
    }
}
