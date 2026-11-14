package com.unplan.unplanserver.demo;

import com.fasterxml.jackson.databind.*;
import com.google.genai.Client;
import com.google.genai.types.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

/** Real installed Java SDK serialization/parsing over HTTP to a local Gemini-shaped fixture. No Google calls. */
class GeminiChatModelTest {
    HttpServer server;
    GeminiChatModel model;
    final ObjectMapper json = new ObjectMapper();
    final AtomicReference<String> request = new AtomicReference<>();
    String response = "";
    int status = 200;
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        model = new GeminiChatModel("test-key-not-real", "gemini-3.5-flash-lite", () -> Client.builder().apiKey("test-key-not-real")
                .httpOptions(HttpOptions.builder().baseUrl(base).timeout(1000).retryOptions(HttpRetryOptions.builder().attempts(1).build()).build()).build());
    }
    @AfterEach void stop() { server.stop(0); }
    @Test void sendsRealFunctionDeclarationAndDecodesCall() throws Exception {
        response = """
            {"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"schedule_intent","args":{"action":"CONTINUE","duration_minutes":60}}}]},"finishReason":"STOP"}]}
            """;
        var result = model.interpret("현재시각=2026-11-03T12:00+09:00 timezone=Asia/Seoul\n한 시간");
        assertThat(result.get("action")).isEqualTo("CONTINUE");
        assertThat(((Number)result.get("duration_minutes")).intValue()).isEqualTo(60);
        var sent = json.readTree(request.get());
        assertThat(sent.path("tools").get(0).path("functionDeclarations").get(0).path("name").asText()).isEqualTo("schedule_intent");
        assertThat(sent.path("toolConfig").path("functionCallingConfig").path("mode").asText()).isEqualTo("ANY");
        assertThat(request.get()).contains("Asia/Seoul");
    }
    @Test void rejectsTextInsteadOfFunctionCall() {
        response = """
            {"candidates":[{"content":{"role":"model","parts":[{"text":"저장했습니다"}]}}]}
            """;
        assertThatThrownBy(() -> model.interpret("추가")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsUnknownFunctionName() {
        response = """
            {"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"name":"delete_all","args":{}}}]}}]}
            """;
        assertThatThrownBy(() -> model.interpret("삭제")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void propagatesProviderFailureWithoutClaimingSuccess() {
        status = 503; response = "{\"error\":{\"code\":503,\"message\":\"Unavailable\",\"status\":\"UNAVAILABLE\"}}";
        assertThatThrownBy(() -> model.interpret("추가")).isInstanceOf(IllegalStateException.class).hasMessageContaining("Gemini 호출에 실패");
    }
    @Test void missingKeyFailsBeforeNetwork() {
        assertThatThrownBy(() -> new GeminiChatModel("", "gemini-3.5-flash-lite").interpret("조회"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("DEMO_GEMINI_API_KEY");
        assertThat(request.get()).isNull();
    }
}
