# Healix AI Full Trace — Phase 3-B.0-PERF-1-DRIVER

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-DRIVER** |
| 状态 | **PHASE_3B0_PERF1_DRIVER_READY — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 范围 | Mode-M 独立负载驱动（工具 + 微负载单测）；**非正式压测** |
| 基线 | Mode-M（ENV-M）；PERF-0 场景矩阵 S1～S7；双轨 A/B |
| 禁止 | 外连 DB/Redis/Kafka；改生产代码/配置/Schema；开生产成功明细；冻容量；常驻加压 |

**本批完成 ≠ 授权正式 PERF-1 加压。** D13 默认 OFF。容量**不冻结**（配置安全阀 ≠ Limits 定容）。

---

## 1. 使用说明

### 1.1 程序化 API（推荐）

```java
Path out = Path.of("build/perf-driver-results");
PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S1_NORMAL)
        .outputDir(out)
        // 可覆盖：.concurrency(2).maxRequests(20).durationMs(0)
        .build();

PerfLoadDriver driver = new PerfLoadDriver();
// driver.requestStop("reason"); // 优雅停止

PerfRunResult result = driver.run(cfg);
Path json = new PerfRunResultStore().save(result);
```

包路径：`com.healix.obs.perf.driver`（**test** 源码，不进生产 jar 主路径约定）。

### 1.2 参数

| 参数 | 含义 |
| --- | --- |
| `concurrency` | 并发 worker 数 |
| `durationMs` | 执行时长（0 表示不按时长停） |
| `maxRequests` | 请求总量上限（0 表示不按条数停） |
| `burstMultiplier` + `burstWindowMs` | 突发倍数与窗口 |
| `modelsPerTrace` / `toolsPerTrace` | 每 Trace 成功明细数 |
| `pauseWriter` / `writerDelayMs` | 暂停或限速写线程（S4/S6/S7） |
| `injectDetailWriteFailure` | 内存写失败注入（S5，非外部 DB） |
| `shutdownAtEnd` | 结束时 `pipeline.shutdown()`（S7） |
| `trackB` | 是否启用模拟 L2 轨 |
| `offerTimeoutMs` | 单次请求耗时超时计数阈值（0=关闭） |
| `outputDir` | 结果 JSON 目录 |

**须** `durationMs > 0` 或 `maxRequests > 0`。安全阀：`concurrency≤64`、`durationMs≤60s`、`maxRequests≤10000`（防误用，**非**容量结论）。

### 1.3 预设场景

`PerfScenario.S1_NORMAL` … `S7_SHUTDOWN_PENDING` → `PerfDriverConfig.preset(...)` 填入微负载默认值（供工具/单测）。正式加压参数须另授改写。

### 1.4 CLI（微负载自检门闩）

```bash
# 默认拒绝执行；仅显式允许后跑预设微负载（仍受安全阀约束）
HEALIX_PERF_DRIVER_ALLOW=1 java -cp <test+deps> \
  com.healix.obs.perf.driver.PerfLoadDriver S1_NORMAL build/perf-driver-results
```

本批**未**以此 CLI 做正式压测。

### 1.5 结果与比较

- 每次运行生成唯一 `runId`（`perf-<scenario>-<ts>-<uuid8>`）。
- `PerfRunResultStore.save` → `{outputDir}/{runId}.json`。
- JSON 内 `trackA` / `trackB` **分列**；B 轨含 `simulated=true` 与 `SIMULATED_L2_NOT_PRODUCTION`。
- **禁止**把 `detailOfferAccepted` 当作 `detailsPersisted`；**禁止**把 B 轨 complete 当作生产 L2。

---

## 2. 双轨语义

| 轨 | 内容 |
| --- | --- |
| **A** | 真实 Mode-M `ObservationPipeline`：入队/拒绝、内存持久化条数、深度峰值、P50/P95/P99、异常/超时、shutdown discard、writeFail |
| **B** | `CompletenessLedger` 模拟 Gate；仅在 Evidence=WRITTEN（内存 store）后才可能模拟 COMPLETE；**明确模拟** |

Harness `ALWAYS_SAMPLE` 仅作用于隔离 Pipeline，**不**开启生产成功明细采集。

---

## 3. 测试结果（本批）

```text
mvn -pl health-app -am test \
  -Dtest=PerfDriverConfigTest,PerfLoadDriverTest,ModeMEnvironmentTest,ModeMIsolationGuardTest \
  -Dsurefire.failIfNoSpecifiedTests=false
→ Tests run: 31, Failures: 0, Errors: 0  BUILD SUCCESS
```

覆盖：参数校验、预设构建、固定条数统计准确性、A/B 不混算、优雅停止、队满、写失败、shutdown 丢弃、runId 落盘比较、百分位单调。

---

## 4. 文件变更清单

### 新增

- `backend/health-app/src/test/java/com/healix/obs/perf/driver/PerfWallClock.java`
- `PerfScenario.java` / `PerfDriverConfig.java`
- `PerfLatencyStats.java` / `PerfTrackAMetrics.java` / `PerfTrackBMetrics.java`
- `PerfRunResult.java` / `PerfRunResultStore.java` / `PerfLoadDriver.java`
- `PerfDriverConfigTest.java` / `PerfLoadDriverTest.java`
- `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B0_PERF1_DRIVER.md`

### 修改（仅 PERF/测试工具）

- `ModeMEnvironment.java` — 公开可注入时钟/env 的 `start` 重载
- `InMemoryObsDetailStore.java` — `injectPerfDataError` / `clearPerfFailMode`
- `InMemoryObsCoreStore.java` — `headerCount()`
- `HEALIX_AI_FULL_TRACE_PHASE3B0_PERF1_ENV_PLAN.md` — 记录 DRIVER 挂钩

### 未修改

生产 `HealixApplication` / `ObservationRuntime` / `application.yml` / Schema / compose；未实施 Mode-D；未冻容量；未开生产成功明细。

---

## 5. STOP

**PHASE_3B0_PERF1_DRIVER_READY — AWAITING_REVIEW**

等待人工评审。不得自行启动持续负载或正式 PERF-1 加压。
