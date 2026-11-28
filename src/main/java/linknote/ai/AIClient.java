package linknote.ai;

import java.util.concurrent.CompletableFuture;

public interface AIClient {
    CompletableFuture<String> complete(String prompt, int maxTokens);
}
