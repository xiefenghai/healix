# Healix AI Full Trace — Phase 3-B.0-PERF-2 Mode-D 验证方案

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-2（Mode-D 方案）** |
| 状态 | **PHASE_3B0_PERF2_MODED_PLAN + D-ENV 落地记录 — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 前置 | PERF-1 **SIGNED_WITH_WARNINGS**；ENV 方案 Mode-D 拓扑；PERF-0 场景矩阵 |
| 范围 | Mode-D 方案 + **D-ENV 文件/脚本已落地**；**仍不** `up`、不接生产、不加压 |
| 禁止 | 生产 DB/主机；改生产 Limits/Runtime/D13；冻容量；引入 WAL/Kafka；将 Mode-M 结果外推定容 |

**D-ENV 落地 ≠ 授权 `docker compose up` ≠ 授权 D-SMOKE / 加压。**  
**D13 成功明细采集保持关闭。** 详见 `HEALIX_AI_FULL_TRACE_PHASE3B0_PERF2_DENV_REPORT.md`。

---

## 1. 目标与 PERF-1 缺口映射

PERF-1（Mode-M）已证明管道与驱动可用，但明确**未证明**生产容量与完整性可靠性。PERF-2 Mode-D 针对下列缺口做**隔离持久化**验证设计：

| PERF-1 保留限制 | Mode-D 方案意图 |
| --- | --- |
| Mode-M 不外推定容 | 真实 JDBC → `healix_perf` 批写路径（仍**不定容结论**，只积累证据） |
| FULL 队满拒绝未验证 | 可选加深请求或测试钩子（**不改生产 Limits 常量上线**）；另授 |
| 真实 DB 故障未验证 | 停 `healix-perf-mysql` / 拒连；**禁止**动生产 MySQL |
| 生产 L2 未验证 | 仍可选 B 轨模拟；**不得**称生产 L2 |
| 持续积压 / Shutdown 全链路 | 真实 Writer+InnoDB 下重跑 S6/S7 类场景（小规模先） |
| D13 OFF | 保持；驱动替身 ≠ 开生产采集 |

---

## 2. Mode-D 隔离拓扑（方案）

```text
[禁止] /opt/healix、healix-mysql、库名 healix、生产 IP、公网 80/443

COMPOSE_PROJECT_NAME=healix-perf
  healix-perf-mysql   → DB healix_perf
                        宿主 127.0.0.1:13306→3306
                        卷 ./data-perf/mysql（≠ ./data）
  [可选] healix-perf-redis  127.0.0.1:16379
  [可选] healix-perf-backend 或 宿主机 PERF JVM + JDBC
         HEALIX_OBS_JDBC_URL → 仅 healix_perf
         AGENT_LLM_ENABLED=false
         HEALIX_PERF_ENV=1
  nginx：默认不启
```

复用现有 `deploy/docker/docker-compose.yml` 的**镜像与健康检查写法**，不复用生产项目名/容器名/卷/库名。

### 2.4 D-ENV 已落地配置（2026-12-04，未 up）

| 资产 | 路径 / 值 |
| --- | --- |
| Compose | `deploy/docker/docker-compose.perf.yml`（`name: healix-perf`） |
| Env 模板 | `deploy/docker/.env.perf.example` |
| 脚本 | `deploy/docker/perf/perf-{isolation-check,verify-static,up,down,cleanup}.sh` |
| 容器 / 库 / 端口 / 卷 | `healix-perf-mysql` / `healix_perf` / `127.0.0.1:13306` / `./data-perf/mysql` |
| 资源限制 | cpus=1.0；mem_limit=768m |
| 静态验证 | `ISOLATION_CHECK=PASS`；`STATIC_VERIFY=PASS`（`compose config`，无 up） |

最小集：**仅 MySQL**；驱动 JDBC 接线仍属后续 D-SMOKE（本批不改生产代码）。

---

## 3. 验证范围分层（建议）

### 3.1 PERF-2-A：环境落地与隔离取证（先于加压）

| 步骤 | 内容 | 通过判据 |
| --- | --- | --- |
| D-ENV-1 | 创建 compose.perf + .env.perf（另授） | 文件存在且不含生产 IP 写目标 |
| D-ENV-2 | `up` 仅 mysql | 健康检查绿；库名 `healix_perf` |
| D-ENV-3 | 端口仅 loopback | `lsof`/`docker port` 证据 |
| D-ENV-4 | 只读对比生产（若同机） | 生产 `healix.obs_*` 无因 PERF 增长 |
| D-ENV-5 | down / down -v 清理 | 仅删 `data-perf`；禁碰 `./data` |

### 3.2 PERF-2-B：持久化冒烟（最低负载）

| 步骤 | 内容 | 通过判据 |
| --- | --- | --- |
| D-SMOKE | 并发1、请求≤10；真实 insert obs_* | Isolation Guard 扩展通过；行数=期望明细口径；可清理 |

### 3.3 PERF-2-C：场景补测（对齐 PERF-1 缺口，仍小规模）

| 场景 | Mode-D 焦点 | 相对 PERF-1 |
| --- | --- | --- |
| S1' | 真实批写成功路径 | 补 JDBC 持久化 |
| S4' | 可选加深至逼近 FULL（另授参数） | 补队满拒绝 |
| S5' | `docker stop healix-perf-mysql` 或拒连 | 补真实 DB 不可用 |
| S6' | 限速/小池观察 InnoDB 积压与恢复 | 补持续积压证据 |
| S7' | shutdown 时区分队列丢弃 vs Sink discard vs DB 未提交 | 补全链路丢弃可观测性 |
| L2 | 若开 B 轨：仍标 SIMULATED | **不**声称生产 L2 |

**不在 PERF-2 默认范围：** 生产开 D13；改 ObservationLimits 源码上线；对生产加压；冻结容量数字。

---

## 4. 隔离与安全门禁

1. JDBC 白名单：仅 `127.0.0.1:<PERF_PORT>/healix_perf` 或 compose 内 `mysql:3306/healix_perf`。  
2. 容器名必须含 `perf`；项目名 `healix-perf`。  
3. 禁止 `SPRING_DATASOURCE_URL` 回落到生产未覆盖默认。  
4. 生产 `HEALIX_OBS_ENABLED` / NeverSample **不改**。  
5. 清理分级：stop → down → down -v（确认路径含 `perf`）。  
6. 同机存在 `healix-mysql` 时：只读观察，禁止对其 `down -v`。

---

## 5. 指标与口径（延续 PERF-1）

- 分列：入队 / 持久化（**DB 行数**）/ writeFail / 队列深度 / P50·P95·P99。  
- `detailsPersisted` = `obs_*` 明细行（或等价），**≠** 请求数；`≈ requests×(M+T)`。  
- ACCEPTED ≠ WRITTEN；不得用 Mode-D RPS 定生产容。  
- Shutdown：分别记录队列丢弃、Sink `detailShutdownDiscarded`、DB 未见行。

---

## 6. 实施与执行门禁（后续批次）

| 门禁 | 状态 |
| --- | --- |
| Mode-D 方案 + D-ENV 文件落地 | **本批完成（待审）** |
| 书面授权 D-ENV **up** / 运行时取证 | **未下发**（本批未 up） |
| 书面授权 D-SMOKE / D-C 场景 | 未下发 |
| 目标带数值 | 未填（不定造） |
| D13 生产开关 | **保持 OFF** |

建议顺序：`D-ENV 文件审过 → 授权 up 取证 → D-SMOKE → 按缺口选 S5'/S7'/S4'…`（每步 STOP 评审）。

---

## 7. 明确非目标

- 用 Mode-D 小规模结果签署生产容量或 SLA。  
- 验证生产 L2 / Bridge 接线完整性。  
- 开启生产成功明细采集。  
- 在 PERF-2 引入消息中间件或 WAL。

---

## 8. 声明与 STOP

| 项 | 结果 |
| --- | --- |
| 方案文档 | 本文件（含 §2.4 D-ENV 记录） |
| D-ENV 报告 | `HEALIX_AI_FULL_TRACE_PHASE3B0_PERF2_DENV_REPORT.md` |
| 落地 compose.perf + 脚本 | **是** |
| 启动容器 / 接生产 / 加压 / 改业务代码 | **否** |
| 冻容量 / 开 D13 | **否** |

---

**PHASE_3B0_PERF2_DENV_READY — AWAITING_REVIEW**

**STOP。** 不得自行 `up` 或进入 D-SMOKE。
