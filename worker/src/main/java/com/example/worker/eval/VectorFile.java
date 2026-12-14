package com.example.worker.eval;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

// Vectors remembered between evaluation runs, so a chunk whose text didn't change is never embedded again
// (docs/decisions.md, Task 32). One file per model and dimension count; each record is the SHA-256 of the embedded text
// and its vector as 32-bit floats. The text itself isn't in it. New vectors are appended as they arrive, so a run that
// is cut off keeps what it paid for; keepUsed() then drops the rest and sorts, so the same chunks give the same file.
final class VectorFile {

    private static final int HASH_BYTES = 32;

    private final Path file;
    private final int dimensions;
    private final Map<String, float[]> vectors = new TreeMap<>();
    private final Set<String> used = new TreeSet<>();

    VectorFile(Path dir, String model, int dimensions) throws IOException {
        this.file = dir.resolve(model.replaceAll("[^A-Za-z0-9.]+", "-") + "-" + dimensions + ".bin");
        this.dimensions = dimensions;
        Files.createDirectories(dir);
        if (Files.exists(file)) {
            ByteBuffer in = ByteBuffer.wrap(Files.readAllBytes(file));
            while (in.remaining() >= recordBytes()) {
                byte[] hash = new byte[HASH_BYTES];
                in.get(hash);
                float[] vector = new float[dimensions];
                in.asFloatBuffer().get(vector);
                in.position(in.position() + dimensions * Float.BYTES);
                vectors.put(HexFormat.of().formatHex(hash), vector);
            }
            if (in.hasRemaining()) {
                write();   // cut off while appending: drop the incomplete record
            }
        }
    }

    float[] get(String text) {
        String hash = hash(text);
        float[] vector = vectors.get(hash);
        if (vector != null) {
            used.add(hash);
        }
        return vector;
    }

    void add(String text, float[] vector) throws IOException {
        if (vector.length != dimensions) {
            throw new IllegalStateException("expected " + dimensions + " dimensions, got " + vector.length);
        }
        String hash = hash(text);
        used.add(hash);
        if (vectors.put(hash, vector) == null) {
            Files.write(file, bytes(hash, vector), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }

    void keepUsed() throws IOException {
        vectors.keySet().retainAll(used);
        write();
    }

    private void write() throws IOException {
        Path next = file.resolveSibling(file.getFileName() + ".tmp");
        try (var out = Files.newOutputStream(next)) {
            for (Map.Entry<String, float[]> e : vectors.entrySet()) {
                out.write(bytes(e.getKey(), e.getValue()));
            }
        }
        Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private byte[] bytes(String hash, float[] vector) {
        ByteBuffer out = ByteBuffer.allocate(recordBytes());
        out.put(HexFormat.of().parseHex(hash));
        out.asFloatBuffer().put(vector);
        return out.array();
    }

    private int recordBytes() {
        return HASH_BYTES + dimensions * Float.BYTES;
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
