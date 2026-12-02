package com.healix.agent.harness.contract;

import static com.healix.agent.harness.contract.ContractFixtures.CURRENT;
import static com.healix.agent.harness.contract.ContractFixtures.SOURCE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.harness.contract.ContractFixtures.Agent;
import com.healix.agent.harness.contract.ContractFixtures.Ctx;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.StreamingResponseHandler;
import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.service.AiServices;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** A0：K13～K15 — 真实 OpenAiChatModel / Streaming + 本地假服务。 */
class LangChain4jListenerContractTest {

    static final class TraceListener implements ChatModelListener {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger requests = new AtomicInteger();
        volatile boolean throwOnRequest;

        @Override
        public void onRequest(ChatModelRequestContext ctx) {
            requests.incrementAndGet();
            Ctx c = CURRENT.get();
            String source = SOURCE.get().peek();
            ctx.attributes().put("traceId", c == null ? "NULL" : c.traceId());
            ctx.attributes().put("source", source == null ? "GENERAL_LLM" : source);
            log.add("REQ source="
                    + ctx.attributes().get("source")
                    + " trace="
                    + ctx.attributes().get("traceId")
                    + " thread="
                    + Thread.currentThread().getName());
            if (throwOnRequest) {
                throw new RuntimeException("listener boom");
            }
        }

        @Override
        public void onResponse(ChatModelResponseContext ctx) {
            log.add("RESP source="
                    + ctx.attributes().get("source")
                    + " trace="
                    + ctx.attributes().get("traceId")
                    + " thread="
                    + Thread.currentThread().getName()
                    + " threadLocalTrace="
                    + (CURRENT.get() == null ? "NULL" : CURRENT.get().traceId()));
        }

        @Override
        public void onError(ChatModelErrorContext ctx) {
            log.add("ERR source=" + ctx.attributes().get("source") + " " + ctx.error());
        }
    }

    @Test
    void k13_k14_k15_listenersWithRealOpenAiChatModel() throws Exception {
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            String base = server.baseUrl();
            TraceListener l = new TraceListener();
            OpenAiChatModel chat = OpenAiChatModel.builder()
                    .baseUrl(base)
                    .apiKey("x")
                    .modelName("m")
                    .listeners(List.of(l))
                    .maxRetries(1)
                    .build();
            String caller = Thread.currentThread().getName();
            CURRENT.set(new Ctx("e11", "B", "t", "s", null, "p", "trace-11", false));
            try {
                chat.generate("hi");
            } finally {
                CURRENT.remove();
            }
            assertEquals(2, l.log.size());
            assertTrue(l.log.get(0).contains("thread=" + caller));
            assertTrue(l.log.get(1).contains("trace=trace-11"));

            l.log.clear();
            l.throwOnRequest = true;
            String r = chat.generate("hi");
            l.throwOnRequest = false;
            assertEquals("done", r);

            TraceListener lr = new TraceListener();
            OpenAiChatModel retry = OpenAiChatModel.builder()
                    .baseUrl(base)
                    .apiKey("x")
                    .modelName("m")
                    .listeners(List.of(lr))
                    .maxRetries(3)
                    .build();
            server.failRemaining.set(2);
            server.hits.set(0);
            String rr = retry.generate("hi");
            assertEquals("done", rr);
            assertEquals(1, lr.requests.get());
            assertEquals(3, server.hits.get());

            TraceListener ls = new TraceListener();
            OpenAiStreamingChatModel stream = OpenAiStreamingChatModel.builder()
                    .baseUrl(base)
                    .apiKey("x")
                    .modelName("m")
                    .listeners(List.of(ls))
                    .build();
            CountDownLatch latch = new CountDownLatch(1);
            AtomicReference<String> tokenThread = new AtomicReference<>();
            AtomicReference<String> tokenThreadLocal = new AtomicReference<>();
            CURRENT.set(new Ctx("e12", "B", "t", "s", null, "p", "trace-stream", false));
            try {
                stream.generate("hi", new StreamingResponseHandler<AiMessage>() {
                    @Override
                    public void onNext(String token) {
                        tokenThread.set(Thread.currentThread().getName());
                        tokenThreadLocal.set(CURRENT.get() == null ? "NULL" : CURRENT.get().traceId());
                    }

                    @Override
                    public void onComplete(Response<AiMessage> response) {
                        latch.countDown();
                    }

                    @Override
                    public void onError(Throwable error) {
                        latch.countDown();
                    }
                });
            } finally {
                CURRENT.remove();
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS));
            Thread.sleep(100);
            String req = ls.log.stream().filter(s -> s.startsWith("REQ")).findFirst().orElse("");
            String resp = ls.log.stream().filter(s -> s.startsWith("RESP")).findFirst().orElse("");
            assertTrue(req.contains("thread=" + caller));
            assertTrue(resp.contains("trace=trace-stream"));
            assertTrue(resp.contains("threadLocalTrace=NULL"));
            assertTrue(!resp.contains("thread=" + caller));
            assertEquals("NULL", tokenThreadLocal.get());

            TraceListener ln = new TraceListener();
            OpenAiChatModel shared = OpenAiChatModel.builder()
                    .baseUrl(base)
                    .apiKey("x")
                    .modelName("m")
                    .listeners(List.of(ln))
                    .maxRetries(1)
                    .build();
            Agent planner = AiServices.builder(Agent.class)
                    .chatLanguageModel(shared)
                    .tools(new Object() {
                        @Tool("工具内部再调一次模型")
                        public String innerTool() {
                            SOURCE.get().push("TOOL_LLM_TEXT");
                            try {
                                return "inner=" + shared.generate("hello");
                            } finally {
                                SOURCE.get().pop();
                            }
                        }
                    })
                    .build();
            CURRENT.set(new Ctx("e13", "B", "t", "s", null, "p", "trace-13", false));
            SOURCE.get().push("AGENT_PLANNER");
            try {
                planner.handle("q");
            } finally {
                SOURCE.get().pop();
                CURRENT.remove();
            }
            List<String> sources = ln.log.stream()
                    .filter(s -> s.startsWith("REQ"))
                    .map(s -> s.split(" ")[1])
                    .toList();
            assertEquals(List.of("source=AGENT_PLANNER", "source=TOOL_LLM_TEXT", "source=AGENT_PLANNER"), sources);

            TraceListener lu = new TraceListener();
            OpenAiChatModel unl = OpenAiChatModel.builder()
                    .baseUrl(base)
                    .apiKey("x")
                    .modelName("m")
                    .listeners(List.of(lu))
                    .maxRetries(1)
                    .build();
            Agent plannerU = AiServices.builder(Agent.class)
                    .chatLanguageModel(unl)
                    .tools(new Object() {
                        @Tool("内部调模型但不标注")
                        public String innerTool() {
                            return "inner=" + unl.generate("hello");
                        }
                    })
                    .build();
            plannerU.handle("q");
            long distinct = lu.log.stream()
                    .filter(s -> s.startsWith("REQ"))
                    .map(s -> s.split(" ")[1])
                    .distinct()
                    .count();
            assertEquals(1, distinct);
            assertEquals(3, lu.requests.get());
        }
    }
}
