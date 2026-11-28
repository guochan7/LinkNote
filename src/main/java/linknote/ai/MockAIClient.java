package linknote.ai;

import java.util.concurrent.CompletableFuture;

public final class MockAIClient implements AIClient {
    private final String response;

    public MockAIClient(String response) {
        this.response = response;
    }

    @Override
    public CompletableFuture<String> complete(String prompt, int maxTokens) {
        return CompletableFuture.completedFuture(response);
    }
}
