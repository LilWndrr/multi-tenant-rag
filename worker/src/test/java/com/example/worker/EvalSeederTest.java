package com.example.worker;

import com.example.common.profile.LanguageProfiles;
import com.example.common.tenant.TenantTransactions;
import com.example.worker.chunking.ChunkRepository;
import com.example.worker.chunking.Chunker;
import com.example.worker.document.DocumentParser;
import com.example.worker.embedding.ChunkEmbedder;
import com.example.worker.eval.EvalSeeder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// The real parser, chunker and database, with a three-file corpus; only the model provider is fake
@SpringBootTest
@Import({TestcontainersConfiguration.class, FakeGatewayConfiguration.class})
class EvalSeederTest {

    @Autowired
    DocumentParser parser;
    @Autowired
    Chunker chunker;
    @Autowired
    ChunkEmbedder embedder;
    @Autowired
    ChunkRepository chunkRepository;
    @Autowired
    LanguageProfiles profiles;
    @Autowired
    TenantTransactions tenantTransactions;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    FakeModelGateway gateway;

    @TempDir
    Path data;

    @BeforeEach
    void corpus() throws IOException {
        gateway.reset();
        Path files = Files.createDirectories(data.resolve("sample/files"));
        Files.writeString(files.resolve("jobs.md"), "# Jobs\n\nA Job retries a failed Pod.\n");
        Files.writeString(files.resolve("pods.md"), "# Pods\n\nA Pod runs containers.\n");
        Files.writeString(files.resolve("services.md"), "# Services\n\nA Service has one address.\n");
    }

    // a fresh tenant name stands for CI's fresh database
    private String seed(String tenant) throws Exception {
        Path evalFile = data.resolve(tenant + ".yaml");
        Files.writeString(evalFile, """
                tenant: %s
                profile: en
                corpus: sample
                cases: [{id: a, type: unanswerable, language: en, question: q}]
                """.formatted(tenant));
        new EvalSeeder(parser, chunker, embedder, chunkRepository, profiles, tenantTransactions, jdbc,
                List.of(evalFile.toString()), data, data.resolve("vectors"), 2, 0).run(null);
        return tenant;
    }

    private long count(String tenant, String table) {
        UUID id = jdbc.sql("select id from tenants where name = :name").param("name", tenant).query(UUID.class).single();
        return tenantTransactions.run(id, () -> jdbc.sql("select count(*) from " + table).query(Long.class).single());
    }

    @Test
    void everyFile_becomesAReadyDocument_withChunksAndVectors() throws Exception {
        String tenant = seed("t-" + UUID.randomUUID());

        assertThat(count(tenant, "documents where status = 'ready'")).isEqualTo(3);
        assertThat(count(tenant, "chunks")).isEqualTo(3);
        assertThat(count(tenant, "chunk_embeddings")).isEqualTo(3);
        assertThat(gateway.embedCalls()).isEqualTo(2);   // three chunks of three documents, two to a request
    }

    @Test
    void theNextRun_embedsOnlyWhatChanged() throws Exception {
        seed("t-" + UUID.randomUUID());
        gateway.reset();
        seed("t-" + UUID.randomUUID());
        assertThat(gateway.embedCalls()).isZero();

        Files.writeString(data.resolve("sample/files/pods.md"), "# Pods\n\nA Pod runs one or more containers.\n");
        String tenant = seed("t-" + UUID.randomUUID());

        assertThat(gateway.embedCalls()).isEqualTo(1);
        assertThat(count(tenant, "chunk_embeddings")).isEqualTo(3);
    }

    // run by mistake on a developer's database, it must not touch the demo tenants
    @Test
    void aTenantThatExists_isLeftAlone() throws Exception {
        String tenant = seed("t-" + UUID.randomUUID());

        assertThatThrownBy(() -> seed(tenant)).hasMessageContaining("only fills an empty database");
        assertThat(count(tenant, "documents")).isEqualTo(3);
    }
}
