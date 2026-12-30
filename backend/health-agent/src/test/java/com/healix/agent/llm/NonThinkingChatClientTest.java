package com.healix.agent.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.JsonNode;
import com.healix.common.util.JsonUtils;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.model.chat.ChatLanguageModel;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class NonThinkingChatClientTest {

    private HttpServer server;
    private final AtomicReference<JsonNode> request = new AtomicReference<>();
    private volatile int status = 200;
    private LlmClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", ex -> {
            request.set(JsonUtils.readTree(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] out = ("{\"choices\":[{\"message\":{\"content\":\"您好\"}}],"
                            + "\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":3}}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        client = new LlmClient(mock(ChatLanguageModel.class), null, null);
        ReflectionTestUtils.setField(client, "enabled", true);
        client.setNonThinkingClient(new NonThinkingChatClient(
                "k", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "m", 100, 0.3));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void sendsThinkingDisabledAndParsesReply() {
        assertEquals(new LlmResponse("您好", true, 12, 3), client.chatWithoutThinking("S", "系统", "用户"));
        JsonNode body = request.get();
        assertEquals("disabled", body.path("thinking").path("type").asText());
        assertEquals("m", body.path("model").asText());
        assertEquals("用户", body.path("messages").path(1).path("content").asText());
    }

    @Test
    void httpErrorDegrades() {
        status = 500;
        assertFalse(client.chatWithoutThinking("S", "系统", "用户").fromLlm());
    }
}
