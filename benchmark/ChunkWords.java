import com.example.common.profile.LanguageProfile;
import com.example.worker.chunking.HeadingAwareChunker;
import com.example.worker.chunking.TextChunk;
import com.example.worker.chunking.TokenCounter;
import com.example.worker.document.DocumentParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

// Average words per chunk of the benchmark's articles at the given chunk sizes, cut by the worker's own parser and
// chunker with an overlap of an eighth. The equal-word sizes of variant 6 come from here (benchmark/DESIGN.md). Free.
//   unzip -q worker/target/worker-*.jar -d target/worker-classes      # after ./mvnw package
//   java -cp "target/worker-classes/BOOT-INF/classes:target/worker-classes/BOOT-INF/lib/*" benchmark/ChunkWords.java en 400
//   (Windows: ; instead of : in the class path)
public class ChunkWords {

    public static void main(String[] args) throws Exception {
        List<Path> files;
        try (var list = Files.list(Path.of("demo/data/parallel-" + args[0] + "/files"))) {
            files = list.sorted().toList();
        }
        // its two parts are package-private in the worker
        var parser = (DocumentParser) DocumentParser.class.getConstructors()[0].newInstance(part("Tika"), part("Markdown"));
        var chunker = new HeadingAwareChunker(new TokenCounter());
        for (int i = 1; i < args.length; i++) {
            int size = Integer.parseInt(args[i]);
            int chunks = 0;
            long words = 0;
            for (Path file : files) {
                try (var in = Files.newInputStream(file)) {
                    for (TextChunk chunk : chunker.chunk(parser.parse(in, "text/markdown"), new LanguageProfile.Chunk(size, size / 8))) {
                        chunks++;
                        words += chunk.content().strip().split("\\s+").length;
                    }
                }
            }
            System.out.printf("%s %d/%d: %d chunks, %.1f words each%n", args[0], size, size / 8, chunks, (double) words / chunks);
        }
    }

    private static Object part(String name) throws Exception {
        var constructor = Class.forName("com.example.worker.document." + name + "DocumentParser").getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }
}
