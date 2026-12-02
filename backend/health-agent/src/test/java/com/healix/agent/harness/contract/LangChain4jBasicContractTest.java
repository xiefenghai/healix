package com.healix.agent.harness.contract;

import static com.healix.agent.harness.contract.ContractFixtures.CURRENT;
import static com.healix.agent.harness.contract.ContractFixtures.EXECUTOR_IDENTITIES;
import static com.healix.agent.harness.contract.ContractFixtures.PROVIDE_CALLS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.harness.contract.ContractFixtures.Agent;
import com.healix.agent.harness.contract.ContractFixtures.Ctx;
import com.healix.agent.harness.contract.ContractFixtures.FakePlanner;
import com.healix.agent.harness.contract.ContractFixtures.StaffTools;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** A0：K1～K5、K9～K12、K16 — LangChain4j 0.35.0 基础契约。 */
class LangChain4jBasicContractTest {

    @Test
    void k1_toolProviderBuilds() {
        Agent a = AiServices.builder(Agent.class)
                .chatLanguageModel(new FakePlanner())
                .toolProvider(ContractFixtures.threadLocalProvider(new StaffTools(), null))
                .build();
        assertTrue(a != null);
    }

    @Test
    void k2_toolsAndToolProviderMutuallyExclusive() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> AiServices.builder(Agent.class)
                        .chatLanguageModel(new FakePlanner())
                        .tools(new StaffTools())
                        .toolProvider(ContractFixtures.threadLocalProvider(new StaffTools(), null))
                        .build());
        assertTrue(ex.getMessage().contains("Either the tools or the tool provider"));
    }

    @Test
    void k3_toolSpecificationFromMethodName() throws Exception {
        Method m = StaffTools.class.getMethod("orgBrief");
        ToolSpecification s = ToolSpecifications.toolSpecificationFrom(m);
        boolean noParams = s.parameters() == null
                || s.parameters().properties() == null
                || s.parameters().properties().isEmpty();
        assertEquals("orgBrief", s.name());
        assertEquals("机构摘要", s.description());
        assertTrue(noParams);
    }

    @Test
    void k4_defaultToolExecutorEmptyArgsAndSwallowsException() throws Exception {
        StaffTools bean = new StaffTools();
        DefaultToolExecutor ok = new DefaultToolExecutor(bean, StaffTools.class.getMethod("orgBrief"));
        String a = ok.execute(ToolExecutionRequest.builder().id("1").name("orgBrief").arguments("{}").build(), "m");
        String b = ok.execute(ToolExecutionRequest.builder().id("1").name("orgBrief").arguments("").build(), "m");
        String c = ok.execute(ToolExecutionRequest.builder().id("1").name("orgBrief").build(), "m");
        assertTrue(a.startsWith("orgBrief:"));
        assertTrue(b.startsWith("orgBrief:"));
        assertTrue(c.startsWith("orgBrief:"));

        DefaultToolExecutor bad = new DefaultToolExecutor(bean, StaffTools.class.getMethod("boom"));
        String r = bad.execute(ToolExecutionRequest.builder().id("1").name("boom").arguments("{}").build(), "m");
        assertTrue(r.contains("jdbc://secret-host"), "DefaultToolExecutor 把异常 message 当工具结果：" + r);
    }

    @Test
    void k5_provideToolsOncePerHandleOnCallerThreadBeforeModel() {
        FakePlanner model = new FakePlanner();
        List<String> provideThreads = Collections.synchronizedList(new ArrayList<>());
        Agent agent = AiServices.builder(Agent.class)
                .chatLanguageModel(model)
                .toolProvider(ContractFixtures.threadLocalProvider(new StaffTools(), provideThreads))
                .build();
        PROVIDE_CALLS.set(0);
        EXECUTOR_IDENTITIES.clear();
        String caller = Thread.currentThread().getName();

        CURRENT.set(new Ctx("e1", "B", "t1", "s1", null, "p1", "trace-1", false));
        try {
            agent.handle("q1");
        } finally {
            CURRENT.remove();
        }
        int afterFirst = PROVIDE_CALLS.get();
        int identitiesFirst = EXECUTOR_IDENTITIES.size();

        CURRENT.set(new Ctx("e2", "B", "t2", "s2", null, "p2", "trace-2", false));
        try {
            agent.handle("q2");
        } finally {
            CURRENT.remove();
        }

        assertEquals(1, afterFirst);
        assertEquals(2, PROVIDE_CALLS.get());
        assertTrue(provideThreads.stream().allMatch(s -> s.equals("provide@" + caller)));
        assertEquals(identitiesFirst * 2, EXECUTOR_IDENTITIES.size());
        assertTrue(model.events.get(0).startsWith("model@"));
    }

    @Test
    void k5b_contextGcAfterHandle() {
        FakePlanner model = new FakePlanner();
        Agent agent = AiServices.builder(Agent.class)
                .chatLanguageModel(model)
                .toolProvider(ContractFixtures.threadLocalProvider(new StaffTools(), null))
                .build();
        WeakReference<Ctx> ref;
        {
            Ctx c3 = new Ctx("e3", "B", "t3", "s3", null, "p3", "trace-3", false);
            ref = new WeakReference<>(c3);
            CURRENT.set(c3);
            try {
                agent.handle("q3");
            } finally {
                CURRENT.remove();
            }
        }
        for (int i = 0; i < 30 && ref.get() != null; i++) {
            System.gc();
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        assertTrue(ref.get() == null, "handle 返回后上下文应可被回收");
    }

    @Test
    void k9_customExecutorExceptionPropagatesSameInstance() {
        RuntimeException marker = new RuntimeException("BUDGET_EXCEEDED");
        ToolProvider throwing = req -> {
            try {
                Method m = StaffTools.class.getMethod("orgBrief");
                return ToolProviderResult.builder()
                        .add(ToolSpecifications.toolSpecificationFrom(m), (r, mem) -> {
                            throw marker;
                        })
                        .build();
            } catch (NoSuchMethodException e) {
                throw new RuntimeException(e);
            }
        };
        Agent a = AiServices.builder(Agent.class)
                .chatLanguageModel(new FakePlanner())
                .toolProvider(throwing)
                .build();
        RuntimeException thrown = assertThrows(RuntimeException.class, () -> a.handle("q"));
        assertSame(marker, thrown);
    }

    @Test
    void k10_hiddenToolRequestedYieldsNpe_documentingWhyWhitelistNeeded() {
        FakePlanner m9 = new FakePlanner();
        m9.forceToolName = "patientContext";
        Agent a9 = AiServices.builder(Agent.class)
                .chatLanguageModel(m9)
                .toolProvider(ContractFixtures.threadLocalProvider(new StaffTools(), null))
                .build();
        CURRENT.set(new Ctx("e9", "B", "t", "s", null, null, "trace-9", true));
        try {
            Exception e = assertThrows(Exception.class, () -> a9.handle("q9"));
            assertInstanceOf(NullPointerException.class, e);
        } finally {
            CURRENT.remove();
        }
    }

    @Test
    void k11_providerFailClosedModelNotCalled() {
        FakePlanner model = new FakePlanner();
        Agent a = AiServices.builder(Agent.class)
                .chatLanguageModel(model)
                .toolProvider(ContractFixtures.threadLocalProvider(new StaffTools(), null))
                .build();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> a.handle("q"));
        assertEquals("EXECUTION_CONTEXT_MISSING", e.getMessage());
        assertTrue(model.events.isEmpty());
    }

    @Test
    void k12_multipleToolsRunSequentiallyOnCallerThread() {
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        ToolProvider seq = req -> {
            ToolProviderResult.Builder b = ToolProviderResult.builder();
            for (String n : List.of("orgBrief", "patientContext")) {
                try {
                    Method m = StaffTools.class.getMethod(n);
                    b.add(ToolSpecifications.toolSpecificationFrom(m), (r, mem) -> {
                        order.add(r.name() + "@" + Thread.currentThread().getName());
                        return "ok";
                    });
                } catch (NoSuchMethodException e) {
                    throw new RuntimeException(e);
                }
            }
            return b.build();
        };
        Agent a = AiServices.builder(Agent.class)
                .chatLanguageModel(new FakePlanner())
                .toolProvider(seq)
                .build();
        a.handle("q");
        String t = Thread.currentThread().getName();
        assertEquals(List.of("orgBrief@" + t, "patientContext@" + t), order);
    }

    @Test
    void k16_threadLocalDoesNotCrossAsync() throws Exception {
        CURRENT.set(new Ctx("e16", "B", "t", "s", null, "p", "trace-outer", false));
        try {
            String seen = CompletableFuture.supplyAsync(
                            () -> CURRENT.get() == null ? "NULL" : CURRENT.get().traceId())
                    .get();
            assertEquals("NULL", seen);
        } finally {
            CURRENT.remove();
        }
    }
}
