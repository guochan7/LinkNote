package linknote.ai;

import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** S2 protocol check. Uses a fixed, synthetic prompt and has no access to vault data. */
public final class AIProbe {
    private static final String PROMPT = """
            Synthetic LinkNote connectivity test. Complete the LaTeX expression x^2 + y^2 = with z^2.
            Reply only with a JSON object containing two nonempty strings: "text" (a short explanation)
            and "latex" (the complete expression, without dollar delimiters).
            """;
    private static final String SAMPLE = "{\"text\":\"Pythagorean theorem\",\"latex\":\"x^2+y^2=z^2\"}";

    record Result(String text, String latex) {
    }

    private AIProbe() {
    }

    static CompletableFuture<Result> run(AIClient client) {
        return client.complete(PROMPT, 512).thenApply(reply -> {
            String content = reply.strip().replace("\r\n", "\n");
            if ((content.startsWith("```json\n") || content.startsWith("```\n")) && content.endsWith("```")) {
                content = content.substring(content.indexOf('\n') + 1, content.length() - 3).strip();
            }
            var object = CompatibleAIClient.parseObject(content, "模型回答不是完整的 JSON 对象。");
            return new Result(CompatibleAIClient.requireText(object, "text"),
                    CompatibleAIClient.requireText(object, "latex"));
        });
    }

    public static void main(String[] arguments) {
        boolean mock = arguments.length == 1 && "--mock".equals(arguments[0]);
        String mode = mock ? "Mock" : "真实 API";
        if (!mock && (arguments.length != 1 || !"--live".equals(arguments[0]))) {
            System.err.println("用 --mock 执行本地验证，或用 --live 验证已配置的真实端点。");
            System.exit(2);
        }
        try {
            AIClient client = mock ? new MockAIClient(SAMPLE) : liveClient();
            long start = System.nanoTime();
            Result result = run(client).orTimeout(30, TimeUnit.SECONDS).join();
            System.out.printf("%s · 文本 %d 字符 · LaTeX %d 字符 · %d ms%n", mode,
                    result.text().length(), result.latex().length(), (System.nanoTime() - start) / 1_000_000L);
        } catch (IllegalArgumentException badConfig) {
            System.err.println("请检查 LINKNOTE_AI_ENDPOINT、LINKNOTE_AI_KEY、LINKNOTE_AI_MODEL。");
            System.exit(2);
        } catch (CompletionException failure) {
            Throwable cause = failure.getCause();
            String reason = switch (cause) {
                case HttpTimeoutException ignored -> "请求超时。";
                case TimeoutException ignored -> "请求超时。";
                case IllegalStateException protocol -> protocol.getMessage();
                default -> "连接失败，请检查网络和端点。";
            };
            System.err.println(mode + " · " + reason);
            System.exit(1);
        }
    }

    private static AIClient liveClient() {
        String endpoint = System.getenv("LINKNOTE_AI_ENDPOINT");
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException();
        }
        return new CompatibleAIClient(URI.create(endpoint), System.getenv("LINKNOTE_AI_KEY"),
                System.getenv("LINKNOTE_AI_MODEL"));
    }
}
