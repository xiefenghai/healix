package com.healix.agent.harness.contract;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * A0 契约测试夹具：验证 LangChain4j 0.35.0 行为与设计中的 Planner 包装 / 白名单模式。
 * 仅存在于 src/test，不是 Phase 1-A 正式 Harness 实现。
 */
final class ContractFixtures {

    private ContractFixtures() {}

    record Ctx(
            String executionId,
            String agentType,
            String tenantId,
            String staffId,
            String accountId,
            String peopleId,
            String traceId,
            boolean orgSession) {
        String sig() {
            return agentType + "|" + tenantId + "|" + staffId + "|" + accountId + "|" + peopleId + "|" + traceId;
        }
    }

    static final ThreadLocal<Ctx> CURRENT = new ThreadLocal<>();
    static final Map<String, Ctx> BY_ID = new ConcurrentHashMap<>();
    static final AtomicInteger PROVIDE_CALLS = new AtomicInteger();
    static final AtomicInteger CROSS_TALK = new AtomicInteger();
    static final Set<Integer> EXECUTOR_IDENTITIES = ConcurrentHashMap.newKeySet();
    static final ThreadLocal<int[]> PLANNER_COUNT = new ThreadLocal<>();
    static final ThreadLocal<java.util.Deque<String>> SOURCE = ThreadLocal.withInitial(java.util.ArrayDeque::new);

    interface Agent {
        Result<String> handle(@dev.langchain4j.service.UserMessage String envelope);
    }

    interface AgentWithId {
        Result<String> handle(@MemoryId String executionId, @dev.langchain4j.service.UserMessage String envelope);
    }

    public static class StaffTools {
        @Tool("机构摘要")
        public String orgBrief() {
            Ctx c = CURRENT.get();
            return "orgBrief:" + (c == null ? "NULL" : c.sig());
        }

        @Tool("患者快照")
        public String patientContext() {
            Ctx c = CURRENT.get();
            return "patientContext:" + (c == null ? "NULL" : c.sig());
        }

        @Tool("会抛业务异常")
        public String boom() {
            throw new IllegalStateException("内部细节: jdbc://secret-host");
        }
    }

    public static class PatientTools {
        @Tool("体征")
        public String getVitalTrends() {
            Ctx c = CURRENT.get();
            return "vital:" + (c == null ? "NULL" : c.sig());
        }

        @Tool("目标")
        public String getPlanAndGoals() {
            Ctx c = CURRENT.get();
            return "goals:" + (c == null ? "NULL" : c.sig());
        }
    }

    /** 第一次：调用全部可见工具；之后：拼接工具结果作为最终回答。 */
    static class FakePlanner implements ChatLanguageModel {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
        final Map<String, List<String>> toolsSeenByTrace = new ConcurrentHashMap<>();
        volatile boolean jitter;
        volatile String forceToolName;

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages) {
            return generate(messages, List.of());
        }

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages, List<ToolSpecification> specs) {
            events.add("model@" + Thread.currentThread().getName());
            if (jitter) {
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextInt(0, 3));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            List<ToolExecutionResultMessage> results = messages.stream()
                    .filter(ToolExecutionResultMessage.class::isInstance)
                    .map(ToolExecutionResultMessage.class::cast)
                    .toList();
            String user = messages.stream()
                    .filter(UserMessage.class::isInstance)
                    .map(m -> ((UserMessage) m).singleText())
                    .findFirst()
                    .orElse("");
            if (results.isEmpty()) {
                toolsSeenByTrace.put(user, specs.stream().map(ToolSpecification::name).sorted().toList());
                if (forceToolName != null) {
                    return Response.from(AiMessage.from(List.of(ToolExecutionRequest.builder()
                            .id("forced")
                            .name(forceToolName)
                            .arguments("{}")
                            .build())));
                }
                List<ToolExecutionRequest> reqs = new ArrayList<>();
                int i = 0;
                for (ToolSpecification s : specs) {
                    reqs.add(ToolExecutionRequest.builder()
                            .id("c" + (++i))
                            .name(s.name())
                            .arguments("{}")
                            .build());
                }
                if (reqs.isEmpty()) {
                    return Response.from(AiMessage.from("no-tools"));
                }
                return Response.from(AiMessage.from(reqs));
            }
            String joined = results.stream().map(ToolExecutionResultMessage::text).collect(Collectors.joining(";"));
            return Response.from(AiMessage.from(joined));
        }
    }

    static ToolProvider threadLocalProvider(Object toolsBean, List<String> provideThreads) {
        return request -> {
            PROVIDE_CALLS.incrementAndGet();
            if (provideThreads != null) {
                provideThreads.add("provide@" + Thread.currentThread().getName());
            }
            Ctx ctx = CURRENT.get();
            if (ctx == null) {
                throw new IllegalStateException("EXECUTION_CONTEXT_MISSING");
            }
            return buildProviderResult(toolsBean, ctx, null);
        };
    }

    static ToolProvider memoryIdProvider(Object toolsBean) {
        return request -> {
            Object mid = request.chatMemoryId();
            if (mid == null) {
                throw new IllegalStateException("EXECUTION_CONTEXT_MISSING");
            }
            Ctx ctx = BY_ID.get(String.valueOf(mid));
            if (ctx == null) {
                throw new IllegalStateException("EXECUTION_CONTEXT_MISSING");
            }
            String memoryId = String.valueOf(mid);
            if (!Objects.equals(memoryId, ctx.executionId())) {
                CROSS_TALK.incrementAndGet();
            }
            return buildProviderResult(toolsBean, ctx, memoryId);
        };
    }

    private static ToolProviderResult buildProviderResult(Object toolsBean, Ctx ctx, String expectedMemoryId) {
        ToolProviderResult.Builder b = ToolProviderResult.builder();
        for (Method m : toolsBean.getClass().getMethods()) {
            if (m.getAnnotation(Tool.class) == null) {
                continue;
            }
            // boom 仅供 DefaultToolExecutor 契约用例，不进入常规 ToolProvider
            if ("boom".equals(m.getName())) {
                continue;
            }
            if (ctx.orgSession() && "patientContext".equals(m.getName())) {
                continue;
            }
            ToolSpecification spec = ToolSpecifications.toolSpecificationFrom(m);
            ToolExecutorRecording exec = new ToolExecutorRecording(toolsBean, m, ctx, expectedMemoryId);
            EXECUTOR_IDENTITIES.add(System.identityHashCode(exec));
            b.add(spec, exec);
        }
        return b.build();
    }

    static final class ToolExecutorRecording implements dev.langchain4j.service.tool.ToolExecutor {
        private final Object bean;
        private final Method method;
        private final Ctx expected;
        private final String expectedMemoryId;

        ToolExecutorRecording(Object bean, Method method, Ctx expected, String expectedMemoryId) {
            this.bean = bean;
            this.method = method;
            this.expected = expected;
            this.expectedMemoryId = expectedMemoryId;
        }

        @Override
        public String execute(ToolExecutionRequest request, Object memoryId) {
            Ctx now = CURRENT.get();
            if (now == null || !Objects.equals(now.sig(), expected.sig())) {
                CROSS_TALK.incrementAndGet();
            }
            if (expectedMemoryId != null && !Objects.equals(expectedMemoryId, String.valueOf(memoryId))) {
                CROSS_TALK.incrementAndGet();
            }
            try {
                return String.valueOf(method.invoke(bean));
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }
    }

    static class BudgetExceeded extends RuntimeException {
        BudgetExceeded(String m) {
            super(m);
        }
    }

    static class ToolRejected extends RuntimeException {
        final String reason;

        ToolRejected(String reason, String tool) {
            super(reason + " " + tool);
            this.reason = reason;
        }
    }

    /**
     * 设计中的 PlannerChatModelGuard 契约形态：请求前计数强制；可选响应后白名单校验。
     * 正式类在 A4 引入；此处仅作契约夹具。
     */
    static class PlannerGuard implements ChatLanguageModel {
        final ChatLanguageModel delegate;
        final int maxRequests;
        final Set<String> registry;
        final Set<String> allowed;

        PlannerGuard(ChatLanguageModel delegate, int maxRequests) {
            this(delegate, maxRequests, null, null);
        }

        PlannerGuard(ChatLanguageModel delegate, int maxRequests, Set<String> registry, Set<String> allowed) {
            this.delegate = delegate;
            this.maxRequests = maxRequests;
            this.registry = registry;
            this.allowed = allowed;
        }

        private void before() {
            int[] c = PLANNER_COUNT.get();
            if (c == null) {
                throw new IllegalStateException("EXECUTION_CONTEXT_MISSING");
            }
            if (c[0] >= maxRequests) {
                throw new BudgetExceeded("PLANNER_REQUESTS " + c[0] + "/" + maxRequests);
            }
            c[0]++;
        }

        private Response<AiMessage> after(Response<AiMessage> r) {
            if (registry == null || allowed == null) {
                return r;
            }
            AiMessage m = r.content();
            if (m != null && m.hasToolExecutionRequests()) {
                for (ToolExecutionRequest t : m.toolExecutionRequests()) {
                    if (!registry.contains(t.name())) {
                        throw new ToolRejected("TOOL_NOT_FOUND", t.name());
                    }
                    if (!allowed.contains(t.name())) {
                        throw new ToolRejected("TOOL_NOT_ALLOWED", t.name());
                    }
                }
            }
            return r;
        }

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages) {
            before();
            return after(delegate.generate(messages));
        }

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages, List<ToolSpecification> specs) {
            before();
            return after(delegate.generate(messages, specs));
        }

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages, ToolSpecification spec) {
            before();
            return after(delegate.generate(messages, spec));
        }
    }

    static class LoopingPlanner implements ChatLanguageModel {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages) {
            return generate(messages, List.of());
        }

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages, List<ToolSpecification> specs) {
            calls.incrementAndGet();
            return Response.from(AiMessage.from(List.of(ToolExecutionRequest.builder()
                    .id("l" + calls.get())
                    .name("orgBrief")
                    .arguments("{}")
                    .build())));
        }
    }

    static class FixedToolPlanner implements ChatLanguageModel {
        final String tool;
        final AtomicInteger calls = new AtomicInteger();

        FixedToolPlanner(String tool) {
            this.tool = tool;
        }

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages) {
            return generate(messages, List.of());
        }

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages, List<ToolSpecification> specs) {
            if (calls.incrementAndGet() > 1) {
                return Response.from(AiMessage.from("final"));
            }
            return Response.from(AiMessage.from(List.of(ToolExecutionRequest.builder()
                    .id("x1")
                    .name(tool)
                    .arguments("{}")
                    .build())));
        }
    }
}
