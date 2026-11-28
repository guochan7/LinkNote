package linknote.ai;

import java.util.concurrent.CompletableFuture;

public interface AIClient extends AutoCloseable {
    CompletableFuture<String> complete(String prompt, int maxTokens);

    @Override
    default void close() {
    }
}
