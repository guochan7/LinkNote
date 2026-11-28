package linknote.ai;

import java.util.concurrent.CompletableFuture;

public interface AIClient extends AutoCloseable {
    CompletableFuture<String> complete(String prompt, int maxTokens);

    default CompletableFuture<String> complete(String instructions, String prompt, int maxTokens) {
        return complete(instructions.isEmpty() ? prompt : instructions + "\n\n" + prompt, maxTokens);
    }

    @Override
    default void close() {
    }
}
