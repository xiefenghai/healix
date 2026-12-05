# Healix AI Full Trace — Phase 3-B.0-PERF-1-SMOKE 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-SMOKE** |
| 状态 | **PHASE_3B0_PERF1_SMOKE_COMPLETE — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 范围 | Mode-M 最低负载冒烟（并发1 / 请求10 / 无突发 / **仅 A 轨**） |
| 禁止已遵守 | 未扩负载；未跑 S1～S7 正式场景矩阵；未连持久化靶标；未开生产成功明细；未冻容量；未启 Mode-D |

---

## 1. 运行参数

| 参数 | 值 |
| --- | --- |
| mode | M（InMemory/Noop） |
| concurrency | **1** |
| maxRequests | **10** |
| durationMs | 0 |
| burstMultiplier | **1.0**（无突发） |
| modelsPerTrace / toolsPerTrace | 1 / 1 |
| trackB | **false**（仅 A 轨） |
| 外部 DB/Redis/Kafka | **无** |

## 2. runId

`perf-S1_NORMAL-2026-12-04T11-34-07-186921Z-4be208b9`

> 注：`scenario` 字段仅为配置枚举占位；本次**不是**正式 S1 场景跑满，参数已强制覆盖为 smoke 最低负载。

## 3. 隔离检查

| 检查 | 结果 |
| --- | --- |
| `ModeMIsolationGuard.assertIsolated`（执行前） | **PASS** |
| Mode-M 专用 JDBC/Redis/Kafka 键 | 未设置 |
| 生产标记 | 未触发 |
| DataSource | InMemory + Noop only |

隔离失败则测试 `fail` 立即停止 — 本次未触发。

## 4. 统计字段核验

| 字段 | 值 | 核验 |
| --- | --- | --- |
| requestsAttempted | 10 | OK |
| requestSuccess | 10 | OK |
| requestFailed | 0 | OK |
| exceptions | 0 | OK |
| timeouts | 0 | OK |
| detailOfferAccepted | 20 | OK（10×(1 model+1 tool)） |
| detailsPersisted | 20 | OK（≠ 仅用 ACCEPTED 冒充） |
| latencyP50Nanos | 2375 | OK |
| latencyP95Nanos | 48583 | OK |
| latencyP99Nanos | 48583 | OK |
| throughputRps | 0.0 | 墙钟 `<1ms`（`wallMillis=0`）导致分母为 0；冒烟可接受，非正式吞吐结论 |
| capacityFrozen | false | OK |
| successDetailCollectionProduction | false | OK |

## 5. 轨道标记

| 项 | 结果 |
| --- | --- |
| trackA.source | `REAL_MODE_M_PIPELINE` |
| trackB.enabled | **false** |
| trackB.simulated | **false** |
| 无 simulatedL2Complete / Rate | **是** |
| 无 combinedSuccessRate | **是** |

B 轨模拟数据**未混入**本次结果。

## 6. 原始 JSON

- 评审副本：`docs/observability/smoke/PERF1_SMOKE_LAST_RESULT.json`
- 摘要：`docs/observability/smoke/PERF1_SMOKE_SUMMARY.txt`
- 模块产物：`backend/health-app/target/perf-smoke-results/`

## 7. 清理结果

| 项 | 结果 |
| --- | --- |
| `ModeMEnvironment.active()` after run | **null** |
| `@AfterEach` 二次确认 | **null** |
| 残留 `perf-driver` / `healix-obs` 进程 | **未发现** |
| Mode-D / 外部连接 | **未启动** |

## 8. 测试及构建结果

```text
mvn -pl health-app -am test \
  -Dtest=PerfSmokeRunnerTest,PerfLoadDriverTest,PerfDriverConfigTest \
  -Dsurefire.failIfNoSpecifiedTests=false
→ Tests run: 15, Failures: 0, Errors: 0
→ BUILD SUCCESS (2026-12-04T19:34:07+08:00)
```

含新增 `PerfSmokeRunnerTest`（1）+ 既有 driver 单测。

## 9. 变更清单

| 文件 | 说明 |
| --- | --- |
| `.../perf/driver/PerfSmokeRunnerTest.java` | 冒烟入口 |
| `.../perf/driver/PerfRunResult.java` | trackB 关闭时不输出模拟 L2 指标 |
| `docs/observability/smoke/PERF1_SMOKE_*.json/txt` | 本次产物 |
| `docs/observability/HEALIX_AI_FULL_TRACE_PHASE3B0_PERF1_SMOKE_REPORT.md` | 本报告 |

---

**PHASE_3B0_PERF1_SMOKE_COMPLETE — AWAITING_REVIEW**

**STOP。** 等待人工评审；不得扩大负载或进入正式场景加压。
