package linknote.ai;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AIProbeTest {
    private static final String OUTPUT = "{\"text\":\"Pythagorean theorem\",\"latex\":\"x^2+y^2=z^2\"}";

    @Test
    void acceptsJsonAndRejectsMissingWrongTypeOrTrailingOutput() {
        var result = AIProbe.run(new MockAIClient(OUTPUT)).join();
        assertEquals("x^2+y^2=z^2", result.latex());
        for (String invalid : List.of("{}{}", "{\"text\":\"summary\",\"latex\":42}", "not JSON")) {
            assertThrows(CompletionException.class, () -> AIProbe.run(new MockAIClient(invalid)).join());
        }
        var error = assertThrows(CompletionException.class, () -> AIProbe.run(new MockAIClient("普通文本")).join());
        assertEquals("模型回答不是完整的 JSON 对象。", error.getCause().getMessage());
    }

    @Test
    void reportsMissingCredentialsAndTimeoutSeparately() {
        assertThrows(IllegalArgumentException.class, () -> new CompatibleAIClient(
                URI.create("https://example.invalid/v1/chat/completions"), "", "test-model"));
        AIClient timeout = (prompt, tokens) -> CompletableFuture.failedFuture(new HttpTimeoutException("test"));
        try (var service = new AIService(timeout, Runnable::run)) {
            var failure = assertThrows(CompletionException.class,
                    () -> service.submit(new ReadingTask("合成材料"), null).join());
            assertEquals("AI 请求超时。", AIService.errorMessage(failure));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "linknote.apiLoopback", matches = "true")
    void sendsAChatCompletionsRequestAndReportsHttpFailures() throws Exception {
        var json = new JsonMapper();
        var authorization = new AtomicReference<String>();
        var requestBody = new AtomicReference<String>();
        var status = new AtomicInteger(200);
        var responseBody = new AtomicReference<>(json.writeValueAsBytes(
                Map.of("choices", List.of(Map.of("message", Map.of("content", OUTPUT))))));
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] response = responseBody.get();
                exchange.sendResponseHeaders(status.get(), response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions");
            var client = new CompatibleAIClient(endpoint, "test-only-key", "fake-model");
            assertEquals("Pythagorean theorem", AIProbe.run(client).get(10, TimeUnit.SECONDS).text());
            assertEquals("Bearer test-only-key", authorization.get());
            var request = json.readTree(requestBody.get());
            assertEquals("fake-model", request.path("model").textValue());
            assertEquals(512, request.path("max_tokens").intValue());
            assertTrue(request.path("stream").isBoolean());
            assertFalse(request.path("stream").booleanValue());
            assertTrue(request.path("messages").path(0).path("content").textValue().contains("Synthetic LinkNote"));
            responseBody.set(json.writeValueAsBytes(Map.of("choices", List.of(Map.of("message",
                    Map.of("content", "{\"status\":\"ok\",\"formula\":\"a^2\"}"))))));
            var formula = new CompletionTask("a", "确认发送的说明", false);
            try (var formulaService = new AIService(new CompatibleAIClient(endpoint, "test-only-key", "fake-model"),
                    Runnable::run)) {
                assertEquals("a^2", formulaService.submit(formula, null).get(10, TimeUnit.SECONDS).value().formula());
            }
            var messages = json.readTree(requestBody.get()).path("messages");
            assertEquals(2, messages.size());
            assertEquals("system", messages.path(0).path("role").textValue());
            assertEquals(formula.instructions(), messages.path(0).path("content").textValue());
            assertEquals("user", messages.path(1).path("role").textValue());
            assertEquals(json.readTree(formula.prompt()), json.readTree(messages.path(1).path("content").textValue()));
            responseBody.set(json.writeValueAsBytes(Map.of("choices", List.of(
                    Map.of("finish_reason", "length", "message", Map.of("content", "{"))))));
            var truncated = assertThrows(CompletionException.class, () -> AIProbe.run(client).join());
            assertEquals("模型回答达到输出上限，内容被截断。", truncated.getCause().getMessage());
            assertEquals("{", ((CompatibleAIClient.Truncated) truncated.getCause()).partial);
            var article = "算".repeat(8235);
            for (String part : List.of("", "已完成部分".repeat(2000))) {
                responseBody.set(json.writeValueAsBytes(Map.of("choices", List.of(
                        Map.of("finish_reason", "length", "message", Map.of("content", part))))));
                var task = new ReadingTask(article);
                var failure = assertThrows(CompletionException.class,
                        () -> client.complete(task.prompt(), task.maxTokens()).join());
                assertEquals(part, ((CompatibleAIClient.Truncated) failure.getCause()).partial);
                var sent = json.readTree(requestBody.get());
                assertEquals(4096, sent.path("max_tokens").intValue());
                assertTrue(requestBody.get().contains(article));
            }
            responseBody.set(json.writeValueAsBytes(Map.of("choices", List.of(
                    Map.of("finish_reason", "stop", "message", Map.of("content", article))))));
            for (int size : List.of(31999, 32000)) {
                var task = new ReadingTask("数".repeat(size));
                assertEquals(article, task.parse(client.complete(task.prompt(), 5678).join()));
                assertEquals(5678, json.readTree(requestBody.get()).path("max_tokens").intValue());
            }
            assertEquals(32000, new WritingTask(article).parse("量".repeat(32000)).length());
            responseBody.set("non-JSON gateway response".getBytes(StandardCharsets.UTF_8));
            var invalid = assertThrows(CompletionException.class, () -> AIProbe.run(client).join());
            assertEquals("AI 服务的 HTTP 响应不是有效的 JSON 对象。", invalid.getCause().getMessage());
            for (int code : new int[]{401, 429}) {
                status.set(code);
                var error = assertThrows(CompletionException.class, () -> AIProbe.run(client).join());
                assertTrue(error.getCause().getMessage().contains(Integer.toString(code)));
            }
        } finally {
            server.stop(0);
        }
    }
}
