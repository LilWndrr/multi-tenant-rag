package com.example.worker.eval;

import com.example.common.eval.EvalSet;
import com.example.common.eval.EvalSets;
import com.example.common.profile.LanguageProfile;
import com.example.common.profile.LanguageProfiles;
import com.example.common.tenant.TenantTransactions;
import com.example.worker.chunking.ChunkRepository;
import com.example.worker.chunking.Chunker;
import com.example.worker.chunking.TextChunk;
import com.example.worker.document.DocumentParser;
import com.example.worker.embedding.ChunkEmbedder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

// Fills an empty database with the corpora of the given eval files, for the evaluation in CI (scripts/eval-seed.sh).
// The worker's own parser, chunker and chunk text, so a change to any of them shows in the scores; but straight from the
// files, without S3 and the queue, and embedding chunks of many documents per request (one request per document would
// be about 500). Vectors are remembered (VectorFile), so only new or changed chunks are embedded.
// Refuses a tenant that exists: it must never add to or replace the demo data of a developer's database.
@Component
@ConditionalOnProperty(name = "rag.eval.seed")
public class EvalSeeder implements ApplicationRunner {

    private final DocumentParser parser;
    private final Chunker chunker;
    private final ChunkEmbedder embedder;
    private final ChunkRepository chunkRepository;
    private final LanguageProfiles profiles;
    private final TenantTransactions tenantTransactions;
    private final JdbcClient jdbc;
    private final List<Path> evalFiles;
    private final Path dataRoot;
    private final Path vectorDir;
    private final int batchSize;
    private final long pauseMs;

    public EvalSeeder(DocumentParser parser, Chunker chunker, ChunkEmbedder embedder, ChunkRepository chunkRepository,
                      LanguageProfiles profiles, TenantTransactions tenantTransactions, JdbcClient jdbc,
                      @Value("${rag.eval.seed}") List<String> evalFiles,
                      @Value("${rag.eval.data-root:../demo/data}") Path dataRoot,
                      @Value("${rag.eval.vectors:../demo/data/vectors}") Path vectorDir,
                      @Value("${rag.embedding.batch-size}") int batchSize,
                      @Value("${rag.eval.pause-ms:0}") long pauseMs) {
        this.parser = parser;
        this.chunker = chunker;
        this.embedder = embedder;
        this.chunkRepository = chunkRepository;
        this.profiles = profiles;
        this.tenantTransactions = tenantTransactions;
        this.jdbc = jdbc;
        this.evalFiles = evalFiles.stream().map(String::strip).map(Path::of).toList();
        this.dataRoot = dataRoot;
        this.vectorDir = vectorDir;
        this.batchSize = batchSize;
        this.pauseMs = pauseMs;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        List<EvalSet> sets = evalFiles.stream().map(EvalSets::parse).toList();
        for (EvalSet set : sets) {
            if (jdbc.sql("select count(*) from tenants where name = :name").param("name", set.tenant()).query(Long.class).single() > 0) {
                throw new IllegalStateException("tenant " + set.tenant() + " exists: the eval seeder only fills an empty database");
            }
        }
        // opened once per model, so corpora that share a model share its file, and the last one drops nothing of the first
        Map<String, VectorFile> vectorFiles = new LinkedHashMap<>();
        for (EvalSet set : sets) {
            LanguageProfile profile = profiles.get(set.profile());
            String key = profile.embeddingModel() + " " + profile.embeddingDimensions();
            if (!vectorFiles.containsKey(key)) {
                vectorFiles.put(key, new VectorFile(vectorDir, profile.embeddingModel(), profile.embeddingDimensions()));
            }
            seed(set, profile, vectorFiles.get(key));
        }
        for (VectorFile vectors : vectorFiles.values()) {
            vectors.keepUsed();
        }
    }

    private record Document(Path file, List<TextChunk> chunks) {}

    private void seed(EvalSet set, LanguageProfile profile, VectorFile vectors) throws Exception {
        List<Path> files;
        try (Stream<Path> list = Files.list(dataRoot.resolve(set.corpus()).resolve("files"))) {
            files = list.sorted().toList();
        }
        List<Document> documents = new ArrayList<>();
        Map<String, TextChunk> missing = new LinkedHashMap<>();   // by embedded text, so a repeated chunk is sent once
        for (Path file : files) {
            List<TextChunk> chunks;
            try (var in = Files.newInputStream(file)) {
                chunks = chunker.chunk(parser.parse(in, "text/markdown"), profile.chunk());
            }
            documents.add(new Document(file, chunks));
            for (TextChunk chunk : chunks) {
                if (vectors.get(ChunkEmbedder.textFor(chunk)) == null) {
                    missing.put(ChunkEmbedder.textFor(chunk), chunk);
                }
            }
        }
        UUID tenant = jdbc.sql("insert into tenants (name, language_profile) values (:name, :profile) returning id")
                .param("name", set.tenant()).param("profile", set.profile()).query(UUID.class).single();
        embed(new ArrayList<>(missing.values()), profile, tenant, vectors);
        tenantTransactions.run(tenant, () -> documents.forEach(d -> save(tenant, d, profile, vectors)));
        System.out.printf("%s: %d documents, %d chunks, %d newly embedded%n", set.tenant(), documents.size(),
                documents.stream().mapToInt(d -> d.chunks().size()).sum(), missing.size());
    }

    private void embed(List<TextChunk> chunks, LanguageProfile profile, UUID tenant, VectorFile vectors)
            throws IOException, InterruptedException {
        for (int from = 0; from < chunks.size(); from += batchSize) {
            if (from > 0) {
                Thread.sleep(pauseMs);
            }
            List<TextChunk> batch = chunks.subList(from, Math.min(from + batchSize, chunks.size()));
            List<float[]> result = embedder.embed(batch, profile.embeddingModel(), tenant);
            for (int i = 0; i < batch.size(); i++) {
                vectors.add(ChunkEmbedder.textFor(batch.get(i)), result.get(i));
            }
        }
    }

    private void save(UUID tenant, Document document, LanguageProfile profile, VectorFile vectors) {
        byte[] content = read(document.file());
        UUID id = jdbc.sql("""
                        insert into documents (tenant_id, file_name, content_type, size_bytes, checksum, s3_key, status)
                        values (:tenant, :name, 'text/markdown', :size, :checksum, :key, 'ready') returning id""")
                .param("tenant", tenant).param("name", document.file().getFileName().toString())
                .param("size", content.length).param("checksum", sha256(content))
                .param("key", "eval-seed/" + document.file().getFileName())   // no object behind it: nothing reads it
                .query(UUID.class).single();
        for (TextChunk chunk : document.chunks()) {
            chunkRepository.insertChunkAndVectorRow(tenant, id, chunk, profile.textSearchConfig(), profile.embeddingModel(),
                    vectors.get(ChunkEmbedder.textFor(chunk)));
        }
    }

    private static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static byte[] sha256(byte[] content) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(content);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
