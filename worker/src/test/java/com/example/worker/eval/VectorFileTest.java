package com.example.worker.eval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VectorFileTest {

    @TempDir
    Path dir;

    private VectorFile open() throws IOException {
        return new VectorFile(dir, "vendor/model:free", 3);
    }

    private Path file() throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.toList().getFirst();
        }
    }

    @Test
    void aVector_isFoundAgainByItsText_afterReopening() throws IOException {
        VectorFile vectors = open();
        vectors.add("one", new float[]{0.1f, -2.5f, 3f});
        vectors.add("two", new float[]{4f, 5f, 6f});

        assertThat(open().get("one")).containsExactly(0.1f, -2.5f, 3f);
        assertThat(open().get("two")).containsExactly(4f, 5f, 6f);
        assertThat(open().get("three")).isNull();
    }

    // it is cached on GitHub: the corpus text must not be in it
    @Test
    void theFile_holdsNoText() throws IOException {
        open().add("a secret sentence", new float[]{1, 2, 3});

        assertThat(new String(Files.readAllBytes(file()), StandardCharsets.ISO_8859_1)).doesNotContain("secret");
    }

    // the cache's key is the file's hash, so the same chunks must give the same file, whatever was embedded when
    @Test
    void keepUsed_dropsTheRest_andDoesNotDependOnTheOrder() throws IOException {
        for (String text : List.of("old", "b", "a")) {
            open().add(text, new float[]{text.length(), 0, 0});
        }
        VectorFile vectors = open();
        vectors.get("a");
        vectors.get("b");
        vectors.keepUsed();
        byte[] first = Files.readAllBytes(file());
        assertThat(open().get("old")).isNull();

        Files.delete(file());
        VectorFile again = open();
        again.add("a", new float[]{1, 0, 0});
        again.add("b", new float[]{1, 0, 0});
        again.keepUsed();

        assertThat(Files.readAllBytes(file())).isEqualTo(first);
    }

    @Test
    void aRecordCutOffWhileWriting_isDropped_andTheRestKept() throws IOException {
        VectorFile vectors = open();
        vectors.add("one", new float[]{1, 2, 3});
        vectors.add("two", new float[]{4, 5, 6});
        byte[] whole = Files.readAllBytes(file());
        Files.write(file(), Arrays.copyOf(whole, whole.length - 5));

        VectorFile reopened = open();
        assertThat(reopened.get("one")).containsExactly(1, 2, 3);
        assertThat(reopened.get("two")).isNull();
        reopened.add("two", new float[]{4, 5, 6});
        assertThat(open().get("two")).containsExactly(4, 5, 6);
    }

    @Test
    void aVectorOfAnotherSize_isRefused() {
        assertThatThrownBy(() -> open().add("one", new float[]{1, 2})).hasMessageContaining("expected 3 dimensions");
    }
}
