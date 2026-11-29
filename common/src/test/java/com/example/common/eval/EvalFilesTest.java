package com.example.common.eval;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

// The repo's own eval/*.yaml files: a broken case fails the build, not the next evaluation run.
// Against the corpus only where it has been downloaded (./demo/seed.sh); CI has no demo/data, so there it parses only.
class EvalFilesTest {

    // Maven runs tests from the module folder, some IDE setups from the repo root
    private static Path repoPath(String path) {
        Path fromModule = Path.of("..", path);
        return Files.exists(fromModule) ? fromModule : Path.of(path);
    }

    private static List<Path> evalFiles() throws IOException {
        Path dir = repoPath("eval");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(f -> f.getFileName().toString().endsWith(".yaml")).sorted().toList();
        }
    }

    @Test
    void everyEvalFile_parses() throws IOException {
        // every broken file reported, not only the first
        List<Path> files = evalFiles();
        SoftAssertions.assertSoftly(soft -> {
            for (Path file : files) {
                soft.assertThatCode(() -> EvalSets.parse(file)).as(file.toString()).doesNotThrowAnyException();
            }
        });
    }

    @Test
    void everyEvalFile_matchesItsCorpus_whereTheCorpusIsDownloaded() throws IOException {
        Path data = repoPath("demo/data");
        List<Path> files = evalFiles();
        SoftAssertions.assertSoftly(soft -> {
            for (Path file : files) {
                EvalSet set = EvalSets.parse(file);
                if (Files.isDirectory(data.resolve(set.corpus()).resolve("files"))) {
                    soft.assertThatCode(() -> EvalSets.load(file, data)).as(file.toString()).doesNotThrowAnyException();
                }
            }
        });
    }
}
