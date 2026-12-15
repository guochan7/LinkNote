package linknote.ai;

import java.net.http.HttpTimeoutException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class AIService implements AutoCloseable {
    public record Result<R>(UUID taskId, NoteSnapshot snapshot, boolean mock, R value) { }

    private final AIClient client;
    private final Executor executor;
    private final boolean mock;
    private final int timeoutSeconds;

    public AIService(AIClient client, Executor executor, boolean mock) {
        this(client, executor, mock, 30);
    }

    public AIService(AIClient client, Executor executor, boolean mock, int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
        this.client = client;
        this.executor = executor;
        this.mock = mock;
    }

    public <R> CompletableFuture<Result<R>> submit(AITask<R> task, NoteSnapshot snapshot) {
        UUID taskId = UUID.randomUUID();
        var reply = client.complete(task.instructions(), task.prompt(), task.maxTokens());
        var result = reply.thenApplyAsync(answer -> new Result<>(taskId, snapshot, mock, task.parse(answer)), executor)
                .orTimeout(timeoutSeconds, TimeUnit.SECONDS);
        result.whenComplete((value, failure) -> {
            if (failure != null && !reply.isDone()) {
                reply.cancel(true);
            }
        });
        return result;
    }

    public static String errorMessage(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return switch (cause) {
            case HttpTimeoutException ignored -> "AI 请求超时。";
            case TimeoutException ignored -> "AI 请求超时。";
            case IllegalStateException protocol -> protocol.getMessage();
            default -> "无法连接 AI 服务，请检查端点和网络。";
        };
    }

    @Override
    public void close() {
        client.close();
    }
}
