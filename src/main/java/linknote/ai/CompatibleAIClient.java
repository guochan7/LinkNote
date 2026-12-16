package linknote.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class CompatibleAIClient implements AIClient {
    public static final class Truncated extends IllegalStateException {
        public final String partial;

        public Truncated(String partial) {
            super("模型回答达到输出上限，内容被截断。");
            this.partial = partial;
        }
    }

    private static final int MAX_RESPONSE = 512 * 1024;
    private final Duration deadline;
    private static final JsonMapper JSON = new JsonMapper();
    private final HttpClient http;
    private final URI endpoint;
    private final String key;
    private final String model;

    public CompatibleAIClient(URI endpoint, String key, String model) {
        this(endpoint, key, model, 25);
    }

    public CompatibleAIClient(URI endpoint, String key, String model, int seconds) {
        if (seconds < 5 || seconds > 120) throw new IllegalArgumentException("超时须在 5 到 120 秒之间。");
        deadline = Duration.ofSeconds(seconds);
        String host = endpoint.getHost();
        boolean loopback = List.of("localhost", "127.0.0.1", "[::1]").contains(host == null ? "" : host);
        if (host == null || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null
                || !endpoint.getPath().endsWith("/chat/completions")
                || !("https".equalsIgnoreCase(endpoint.getScheme())
                || (loopback && "http".equalsIgnoreCase(endpoint.getScheme())))) {
            throw new IllegalArgumentException("请配置 HTTPS 的 /chat/completions 端点，本机服务可以使用 HTTP。");
        }
        if (key == null || key.isBlank() || key.chars().anyMatch(Character::isISOControl)
                || model == null || model.isBlank()) {
            throw new IllegalArgumentException("请设置 AI Key 和模型名。");
        }
        this.endpoint = endpoint;
        this.key = key;
        this.model = model;
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    }

    @Override
    public CompletableFuture<String> complete(String prompt, int maxTokens) {
        return complete("", prompt, maxTokens);
    }

    @Override
    public CompletableFuture<String> complete(String instructions, String prompt, int maxTokens) {
        final String payload;
        try {
            var user = Map.of("role", "user", "content", prompt);
            var messages = instructions.isEmpty() ? List.of(user)
                    : List.of(Map.of("role", "system", "content", instructions), user);
            payload = JSON.writeValueAsString(Map.of("model", model, "max_tokens", maxTokens,
                    "stream", false, "messages", messages));
        } catch (JsonProcessingException problem) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("无法编码 AI 请求。"));
        }
        var request = HttpRequest.newBuilder(endpoint).timeout(deadline)
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        var response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        var result = response.thenApply(this::content);
        result.whenComplete((value, failure) -> {
            if (result.isCancelled()) {
                response.cancel(true);
            }
        });
        return result;
    }

    @Override
    public void close() {
        http.shutdownNow();
    }

    private String content(HttpResponse<String> response) {
        int status = response.statusCode();
        if (status == 401 || status == 403) {
            throw new IllegalStateException("AI 服务拒绝认证或模型访问（HTTP " + status + "）。");
        }
        if (status == 402) {
            throw new IllegalStateException("AI 服务额度不足（HTTP 402）。");
        }
        if (status == 429) {
            throw new IllegalStateException("AI 服务限流或额度不足（HTTP 429）。");
        }
        if (status < 200 || status >= 300) {
            throw new IllegalStateException("AI 服务返回 HTTP " + status + "。");
        }
        if (response.body().length() > MAX_RESPONSE) {
            throw new IllegalStateException("AI 响应过长。");
        }
        JsonNode choice = parseObject(response.body(), "AI 服务的 HTTP 响应不是有效的 JSON 对象。")
                .path("choices").path(0);
        if ("length".equals(choice.path("finish_reason").asText())) {
            var content = choice.path("message").path("content");
            throw new Truncated(content.isTextual() ? content.textValue() : "");
        }
        return requireText(choice.path("message"), "content");
    }

    static JsonNode parseObject(String content, String errorMessage) {
        try {
            var tree = JSON.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(content);
            if (tree != null && tree.isObject()) {
                return tree;
            }
        } catch (JsonProcessingException problem) {
            // Provider output may contain arbitrary material. The error message stays local.
        }
        throw new IllegalStateException(errorMessage);
    }

    static JsonNode parseAnswerObject(String answer) {
        String content = answer.strip().replace("\r\n", "\n");
        if ((content.startsWith("```json\n") || content.startsWith("```\n")) && content.endsWith("```")) {
            content = content.substring(content.indexOf('\n') + 1, content.length() - 3).strip();
        }
        return parseObject(content, "模型回答不是完整的 JSON 对象。");
    }

    static String requireText(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isTextual() || value.textValue().isBlank()) {
            throw new IllegalStateException("AI 响应缺少文本字段 " + field + "。");
        }
        return value.textValue();
    }
}
