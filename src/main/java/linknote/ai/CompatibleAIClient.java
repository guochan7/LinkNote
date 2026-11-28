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
    private static final int MAX_RESPONSE = 512 * 1024;
    private static final Duration DEADLINE = Duration.ofSeconds(25);
    private static final JsonMapper JSON = new JsonMapper();
    private final HttpClient http;
    private final URI endpoint;
    private final String key;
    private final String model;

    public CompatibleAIClient(URI endpoint, String key, String model) {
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
        final String payload;
        try {
            payload = JSON.writeValueAsString(Map.of("model", model, "max_tokens", maxTokens,
                    "stream", false, "messages", List.of(Map.of("role", "user", "content", prompt))));
        } catch (JsonProcessingException problem) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("无法编码 AI 请求。"));
        }
        var request = HttpRequest.newBuilder(endpoint).timeout(DEADLINE)
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(this::content);
    }

    private String content(HttpResponse<String> response) {
        int status = response.statusCode();
        if (status == 401 || status == 403) {
            throw new IllegalStateException("AI 服务拒绝认证或模型访问（HTTP " + status + "）。");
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
            throw new IllegalStateException("模型回答达到输出上限，内容被截断。");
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

    static String requireText(JsonNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isTextual() || value.textValue().isBlank()) {
            throw new IllegalStateException("AI 响应缺少文本字段 " + field + "。");
        }
        return value.textValue();
    }
}
