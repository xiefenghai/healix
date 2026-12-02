package com.healix.agent.harness.contract;

import static com.healix.agent.harness.contract.ContractFixtures.BY_ID;
import static com.healix.agent.harness.contract.ContractFixtures.CROSS_TALK;
import static com.healix.agent.harness.contract.ContractFixtures.CURRENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.harness.contract.ContractFixtures.Agent;
import com.healix.agent.harness.contract.ContractFixtures.AgentWithId;
import com.healix.agent.harness.contract.ContractFixtures.Ctx;
import com.healix.agent.harness.contract.ContractFixtures.FakePlanner;
import com.healix.agent.harness.contract.ContractFixtures.PatientTools;
import com.healix.agent.harness.contract.ContractFixtures.StaffTools;
import dev.langchain4j.service.AiServices;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** A0：K6～K8 — 单例 AiServices 并发隔离与 @MemoryId 通道。 */
class LangChain4jConcurrencyContractTest {

    @Test
    void k6_k7_singletonBAndCNoCrossTalk() throws Exception {
        FakePlanner bModel = new FakePlanner();
        bModel.jitter = true;
        FakePlanner cModel = new FakePlanner();
        cModel.jitter = true;
        Agent staff = AiServices.builder(Agent.class)
                .chatLanguageModel(bModel)
                .toolProvider(ContractFixtures.threadLocalProvider(new StaffTools(), null))
                .build();
        Agent patient = AiServices.builder(Agent.class)
                .chatLanguageModel(cModel)
                .toolProvider(ContractFixtures.threadLocalProvider(new PatientTools(), null))
                .build();
        CROSS_TALK.set(0);
        int rounds = 400;
        ExecutorService pool = Executors.newFixedThreadPool(32);
        AtomicInteger wrongToolSet = new AtomicInteger();
        AtomicInteger wrongAnswer = new AtomicInteger();
        AtomicInteger leaked = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < rounds; i++) {
            final int n = i;
            fs.add(pool.submit(() -> {
                Ctx ctx =
                        switch (n % 4) {
                            case 0 -> new Ctx(
                                    "b-a-" + n, "B", "tenantA", "staffA", null, "peopleA", "traceA-" + n, false);
                            case 1 -> new Ctx("b-b-" + n, "B", "tenantB", "staffB", null, null, "traceB-" + n, true);
                            case 2 -> new Ctx(
                                    "c-a-" + n, "C", "tenantA", null, "accountA", "peopleCA", "traceCA-" + n, false);
                            default -> new Ctx(
                                    "c-b-" + n, "C", null, null, "accountB", "peopleCB", "traceCB-" + n, false);
                        };
                boolean isB = "B".equals(ctx.agentType());
                CURRENT.set(ctx);
                try {
                    String envelope = "env-" + ctx.traceId();
                    String out = (isB ? staff : patient).handle(envelope).content();
                    List<String> seen = (isB ? bModel : cModel).toolsSeenByTrace.get(envelope);
                    List<String> expected = isB
                            ? (ctx.orgSession() ? List.of("orgBrief") : List.of("orgBrief", "patientContext"))
                            : List.of("getPlanAndGoals", "getVitalTrends");
                    if (!expected.equals(seen)) {
                        wrongToolSet.incrementAndGet();
                    }
                    for (String part : out.split(";")) {
                        if (!part.isBlank() && !part.endsWith(ctx.sig())) {
                            wrongAnswer.incrementAndGet();
                        }
                    }
                } finally {
                    CURRENT.remove();
                }
                if (CURRENT.get() != null) {
                    leaked.incrementAndGet();
                }
                done.incrementAndGet();
            }));
        }
        for (Future<?> f : fs) {
            f.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals(rounds, done.get());
        assertEquals(0, wrongToolSet.get());
        assertEquals(0, wrongAnswer.get());
        assertEquals(0, CROSS_TALK.get());
        assertEquals(0, leaked.get());
    }

    @Test
    void k8_memoryIdExplicitChannelConcurrency() throws Exception {
        FakePlanner model = new FakePlanner();
        model.jitter = true;
        AgentWithId staff = AiServices.builder(AgentWithId.class)
                .chatLanguageModel(model)
                .toolProvider(ContractFixtures.memoryIdProvider(new StaffTools()))
                .build();
        CROSS_TALK.set(0);
        ExecutorService pool = Executors.newFixedThreadPool(32);
        AtomicInteger wrong = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            final int n = i;
            fs.add(pool.submit(() -> {
                Ctx ctx = n % 2 == 0
                        ? new Ctx("x-a-" + n, "B", "tenantA", "staffA", null, "peopleA", "traceA-" + n, false)
                        : new Ctx("x-b-" + n, "B", "tenantB", "staffB", null, "peopleB", "traceB-" + n, false);
                BY_ID.put(ctx.executionId(), ctx);
                CURRENT.set(ctx);
                try {
                    String out = staff.handle(ctx.executionId(), "env-" + ctx.traceId()).content();
                    for (String part : out.split(";")) {
                        if (!part.isBlank() && !part.endsWith(ctx.sig())) {
                            wrong.incrementAndGet();
                        }
                    }
                } finally {
                    CURRENT.remove();
                    BY_ID.remove(ctx.executionId());
                }
            }));
        }
        for (Future<?> f : fs) {
            f.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals(0, wrong.get());
        assertEquals(0, CROSS_TALK.get());
        assertTrue(BY_ID.isEmpty());
    }
}
