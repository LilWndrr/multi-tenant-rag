package com.example.worker;

import com.example.common.profile.LanguageProfiles;
import com.example.common.tenant.TenantTransactions;
import com.example.worker.embedding.ReEmbedder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

// A tenant whose chunks have vectors from an old model, and one already done; only the provider is fake
@SpringBootTest
@Import({TestcontainersConfiguration.class, FakeGatewayConfiguration.class})
class ReEmbedderTest {

    @Autowired
    FakeModelGateway gateway;
    @Autowired
    LanguageProfiles profiles;
    @Autowired
    TenantTransactions tenantTransactions;
    @Autowired
    JdbcClient jdbc;

    private UUID tenant;

    @BeforeEach
    void tenantWithOldVectors() {
        gateway.reset();
        tenant = jdbc.sql("insert into tenants (name, language_profile) values (:name, 'en') returning id")
                .param("name", "t-" + UUID.randomUUID()).query(UUID.class).single();
        tenantTransactions.run(tenant, () -> {
            UUID doc = jdbc.sql("""
                            insert into documents (tenant_id, file_name, content_type, size_bytes, checksum, s3_key, status)
                            values (:tenant, 'a.md', 'text/markdown', 1, decode(md5(random()::text), 'hex'), 'k', 'ready')
                            returning id""").param("tenant", tenant).query(UUID.class).single();
            for (int i = 0; i < 3; i++) {
                long chunk = jdbc.sql("""
                                insert into chunks (tenant_id, document_id, ordinal, content, heading_path, token_count, ts_config)
                                values (:tenant, :doc, :i, 'text', 'Heading', 1, 'simple') returning id""")
                        .param("tenant", tenant).param("doc", doc).param("i", i).query(Long.class).single();
                float[] old = new float[16];
                Arrays.fill(old, 0.5f);
                jdbc.sql("insert into chunk_embeddings (chunk_id, tenant_id, model, embedding) values (:c, :t, 'old/model', cast(:v as vector))")
                        .param("c", chunk).param("t", tenant).param("v", Arrays.toString(old)).update();
            }
        });
    }

    private List<String> models() {
        return tenantTransactions.run(tenant, () -> jdbc.sql("select model from chunk_embeddings order by model").query(String.class).list());
    }

    @Test
    void everyChunk_getsAVectorFromTheProfilesModel_andTheOldOnesGo() throws Exception {
        int[] counts = new ReEmbedder(gateway, profiles, tenantTransactions, jdbc, 2).reEmbed(tenant, profiles.get("en"));

        assertThat(counts).containsExactly(3, 3);
        String model = profiles.get("en").embeddingModel();
        assertThat(models()).containsExactly(model, model, model);
        assertThat(gateway.embedCalls()).isGreaterThanOrEqualTo(2);   // three chunks, two to a request
    }

    @Test
    void runningItAgain_embedsNothing() throws Exception {
        ReEmbedder reEmbedder = new ReEmbedder(gateway, profiles, tenantTransactions, jdbc, 2);
        reEmbedder.reEmbed(tenant, profiles.get("en"));
        gateway.reset();

        assertThat(reEmbedder.reEmbed(tenant, profiles.get("en"))).containsExactly(0, 0);

        assertThat(gateway.embedCalls()).isZero();
    }
}
