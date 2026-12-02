package com.healix.agent.harness.contract;

import com.sun.net.httpserver.HttpServer;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * 本地 OpenAI 兼容假服务，供真实 {@code OpenAiChatModel} / Streaming 契约测试使用。
 * 脚本化工具调用名，避免把 PoC 模拟结果当成集成证据。
 */
public final class OpenAiCompatibleMockServer implements AutoCloseable {

    public final HttpServer server;
    public final AtomicInteger hits = new AtomicInteger();
    public final AtomicInteger failRemaining = new AtomicInteger();
    public final List<String> bodies = new CopyOnWriteArrayList<>();
    /** 下一次带 tools 且尚无 tool_call_id 的请求应返回的工具名列表；null 表示默认 innerTool。 */
    public final AtomicReference<List<String>> nextToolCalls = new AtomicReference<>();
    /** 自定义响应工厂；返回 null 则走默认逻辑。入参为去空白后的 body。 */
    public volatile Function<String, String> customJson;

    public OpenAiCompatibleMockServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    private void handle(com.sun.net.httpserver.HttpExchange ex) throws java.io.IOException {
        hits.incrementAndGet();
        String raw = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String body = raw.replaceAll("\\s", "");
        bodies.add(body);

        if (failRemaining.getAndDecrement() > 0) {
            byte[] out = "{\"error\":{\"message\":\"boom\"}}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(500, out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
            return;
        }

        if (body.contains("\"stream\":true")) {
            ex.getResponseHeaders().add("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            try (OutputStream os = ex.getResponseBody()) {
                String c1 =
                        "{\"id\":\"s\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"m\","
                                + "\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"hi\"},"
                                + "\"finish_reason\":null}]}";
                String c2 =
                        "{\"id\":\"s\",\"object\":\"chat.completion.chunk\",\"created\":1,\"model\":\"m\","
                                + "\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}";
                os.write(("data: " + c1 + "\n\n").getBytes(StandardCharsets.UTF_8));
                os.flush();
                os.write(("data: " + c2 + "\n\n").getBytes(StandardCharsets.UTF_8));
                os.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            }
            return;
        }

        Function<String, String> custom = customJson;
        if (custom != null) {
            String json = custom.apply(body);
            if (json != null) {
                writeJson(ex, json);
                return;
            }
        }

        String message;
        String finish;
        if (body.contains("\"tools\"") && !body.contains("tool_call_id")) {
            List<String> tools = nextToolCalls.getAndSet(null);
            if (tools == null || tools.isEmpty()) {
                tools = List.of("innerTool");
            }
            StringBuilder calls = new StringBuilder();
            for (int i = 0; i < tools.size(); i++) {
                if (i > 0) {
                    calls.append(',');
                }
                calls.append("{\"id\":\"c")
                        .append(i + 1)
                        .append("\",\"type\":\"function\",\"function\":{\"name\":\"")
                        .append(tools.get(i))
                        .append("\",\"arguments\":\"{}\"}}");
            }
            message = "{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[" + calls + "]}";
            finish = "tool_calls";
        } else {
            message = "{\"role\":\"assistant\",\"content\":\"done\"}";
            finish = "stop";
        }
        String json =
                "{\"id\":\"x\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"m\",\"choices\":[{"
                        + "\"index\":0,\"message\":"
                        + message
                        + ",\"finish_reason\":\""
                        + finish
                        + "\"}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":2,\"total_tokens\":5}}";
        writeJson(ex, json);
    }

    private static void writeJson(com.sun.net.httpserver.HttpExchange ex, String json) throws java.io.IOException {
        byte[] out = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, out.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(out);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
