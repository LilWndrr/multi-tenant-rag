import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingType;

import java.nio.file.Files;
import java.nio.file.Path;

// Prints the token count of each file given, as the worker's chunker counts them (TokenCounter). Run by token_cost.py.
public class ChunkerTokens {

    public static void main(String[] files) throws Exception {
        Encoding encoding = Encodings.newDefaultEncodingRegistry().getEncoding(EncodingType.CL100K_BASE);
        for (String file : files) {
            System.out.println(encoding.countTokensOrdinary(Files.readString(Path.of(file)).strip()));
        }
    }
}
