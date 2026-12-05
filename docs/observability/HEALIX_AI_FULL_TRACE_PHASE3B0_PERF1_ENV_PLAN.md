# Healix AI Full Trace — Phase 3-B.0-PERF-1-ENV（隔离环境方案）

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-1-ENV**（含 **ENV-M** Mode-M 实现记录） |
| 状态 | **PHASE_3B0_PERF1_ENV_M_IMPLEMENTED — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 范围 | 隔离环境方案 + Mode-M 内存入口实现；**不常驻启动、不加压、不改生产代码/默认配置、不实施 Mode-D** |
| 基线 | PERF-0 方案；PERF-1 PREFLIGHT；`deploy/docker/docker-compose.yml` 结构复用 |
| 禁止 | 连接生产 DB/主机；改写生产 compose/`.env`；开启生产成功明细采集；冻结容量；引入 WAL/Kafka；关闭 PV |

**ENV 方案完成 ≠ 授权 Mode-D 落地 ≠ 授权 PERF-1 加压。**  
**保留 D13 默认 OFF。** Queue Limits 现网值仅作参考，**不定容结论**。

---

## 1. 目标与隔离原则

### 1.1 必须隔离的对象

| 对象 | 生产侧（禁止触碰） | PERF 侧（本方案） |
| --- | --- | --- |
| DB | 云上/`/opt/healix` MySQL；库名 `healix`；容器 `healix-mysql` | 独立 compose 项目内 MySQL；库名 **`healix_perf`**；容器名带 `perf` 前缀 |
| JVM | 生产 `healix-backend` / 未知本机 8080 进程 | 独立驱动 JVM 或独立 `healix-perf-backend`；**不得**共用生产进程 |
| Queue / Staging / Registry | 生产进程内 Kernel | **仅**存在于 PERF JVM 内（同进程或同隔离后端） |
| Writer | 生产 `healix-obs-writer` | PERF JVM 内 Writer / tick；写目标仅 `healix_perf` 或内存 store |
| 配置 / 密钥 | 生产 `.env`、JWT、真实 LLM Key | 独立 `.env.perf`；占位密钥；LLM **关闭或 mock** |
| 网络 | 生产主机 `115.159.*`、正式域名数据面 | 本机 Docker bridge / loopback；**无出站写生产** |
| 数据卷 | `./data/mysql`、`/opt/healix/data` | `./data-perf/**` 或命名卷 `healix_perf_*` |

### 1.2 硬禁令

1. **禁止**在生产服务器 `/opt/healix` 上对现有 `docker compose` 项目直接加压或改 `.env`。  
2. **禁止** JDBC/Redis 指向生产 IP、生产容器名或共享 `healix` 库。  
3. **禁止**复用生产容器名（`healix-mysql` / `healix-backend` / `healix-redis` / `healix-nginx`）。  
4. **禁止**本批或后续 PERF 启动时开启生产成功明细采集（D13 OFF；开关未实施则保持 NeverSample 生产现状）。  
5. **禁止**把内存 B 轨 L2 模拟结果写成生产 L2。

### 1.3 复用策略（优先 Compose 结构，不复用生产实例）

| 复用 | 不复用 |
| --- | --- |
| 镜像：`mysql:8.0`、`eclipse-temurin:21-jre`、（可选）`redis:7-alpine` | 生产 `container_name`、项目名、端口、卷、`.env`、CORS 生产域名默认 |
| MySQL charset / 健康检查写法 | 生产 `SPRING_PROFILES_ACTIVE=prod` 作为 PERF 身份标识 |
| 观测表结构来源：现有 `schema.sql` 中 `obs_*`（**仅**在 PERF 库执行） | 生产数据目录 `./data` |

---

## 2. 推荐拓扑

### 2.1 双模式（按场景选用）

```text
Mode-M（内存轨，无外部 DB）
  [PERF 驱动 JVM]
     Pipeline + ALWAYS 替身 + InMemory stores
     可选 CompletenessLedger（B 轨模拟）
  适用：S1～S4、S6 深度、S7 shutdown（进程内）；S5 用 FailMode 模拟
  限制：不覆盖真实 JDBC Writer / 真实 DB 不可用

Mode-D（Docker 隔离 MySQL ± 可选后端）
  Docker project: healix-perf
    healix-perf-mysql  → DB healix_perf（仅 loopback 映射端口）
    [可选] healix-perf-redis（仅当需要完整 Spring 启动）
    [可选] healix-perf-backend 或 宿主机 PERF 驱动 JVM
         │
         └─ HEALIX_OBS_* → jdbc:mysql://127.0.0.1:<PERF_MYSQL_PORT>/healix_perf
  适用：需真实批写、S5 停库、Writer 积压对 InnoDB 的行为
  默认：不启动 nginx；不暴露 80/443；不接生产前端
```

**PERF-1 第一刀建议：** 评审可先批 Mode-M 做管道指标；Mode-D 作为 Writer/DB 场景前置。二者均可满足「与生产进程/库隔离」。

### 2.2 组件归属（Mode-D）

| 组件 | 运行位置 | 说明 |
| --- | --- | --- |
| Queue / Staging / Registry | PERF JVM | 非独立容器；隔离靠进程边界 |
| `healix-obs-writer` 等价调度 | PERF JVM 内 50ms tick 或驱动显式 `tick` | **不得**附着生产 Sidecar |
| Detail/Core Writer | PERF JVM → PERF MySQL | 连接串白名单校验 |
| CompletenessLedger / 模拟 L2 | PERF 驱动进程（B 轨） | 标注 SIMULATED |

### 2.3 计划中的 Compose 叠加文件（本批不落地文件）

后续授权实施时可新增（示例路径，**尚未创建**）：

- `deploy/docker/docker-compose.perf.yml` — PERF 专用服务定义  
- `deploy/docker/.env.perf.example` — 占位模板（真实 `.env.perf` 不入 Git）  
- 工作目录建议：开发机仓库内 `deploy/docker`，**或**独立目录 `~/healix-perf/` 拷贝镜像与 jar，**禁止**覆盖 `/opt/healix`

**计划关键差异（相对生产 compose）：**

| 项 | 生产 | PERF（计划） |
| --- | --- | --- |
| `COMPOSE_PROJECT_NAME` | 默认目录名 / 服务器既有项目 | **`healix-perf`** |
| MySQL 容器 | `healix-mysql` | `healix-perf-mysql` |
| 库名 | `healix` | **`healix_perf`** |
| 宿主端口 | 经 nginx 80/443/8081/8082；DB 通常不对外 | MySQL **`127.0.0.1:13306→3306`**（端口可改，须登记）；**不**映射公网 80/443 |
| 数据卷 | `./data/mysql` | `./data-perf/mysql` |
| 后端容器（可选） | `healix-backend` :8080 | `healix-perf-backend`，宿主 **`127.0.0.1:18080→8080`** |
| Redis（可选） | `healix-redis` | `healix-perf-redis`，**`127.0.0.1:16379→6379`** |
| Nginx | 需要 | **默认不启** |
| Profile / 标志 | `prod` | 环境变量显式 `HEALIX_PERF_ENV=1`；文档标识 perf（是否另开 Spring profile **待实施批次决定**，本批不改代码） |
| LLM | 可开 | **`AGENT_LLM_ENABLED=false`**（压测合成流量，不耗生产额度） |
| Obs | 默认可关 | 仅当 Mode-D 测真实写入时：`HEALIX_OBS_ENABLED=true` 且 JDBC **只**指 `healix_perf` |
| 成功明细采样 | NeverSample | 驱动内 ALWAYS **替身**；**不**改生产 Runtime、**不**开生产开关 |

---

## 3. 资源限制与配置（不定容）

### 3.1 容器 / JVM 建议上限（保护宿主机，非观测容量结论）

| 资源 | 建议配置（可评审调整） | 说明 |
| --- | --- | --- |
| MySQL `innodb-buffer-pool-size` | 与生产编排同级参考 **256M**，或按宿主机改为更小 | **不**据此推断 Queue 容量 |
| MySQL `max-connections` | 参考 **100** 或更低（如 50） | PERF 连接数应远小于上限 |
| Redis `maxmemory`（若启） | 参考 **128mb** | 观测主路径不依赖 Redis |
| 后端 / 驱动堆 | 参考生产 `-Xmx1g` 或驱动自定；须 `<` 宿主机可用内存余量 | 开发机参考 16GB（PREFLIGHT），**非**生产规格承诺 |
| 观测池 | 沿用配置语义：`maximum-pool-size=2` 等 | **不**为加压改生产 `application.yml`；PERF 仅用环境变量覆盖隔离实例 |
| CPU / 内存 compose `deploy.resources` | 实施时为 `healix-perf-*` 设置 limits | 防止拖垮本机；数值实施前再定 |

### 3.2 明确不在本方案填写的内容

- 通过率 %、目标 QPS、Queue 定容、恢复时间 SLA  
- 「生产真实 \(R,M,T\)」  
- 任何将 Limits 常量提升为「已验证容量」的表述  

现网参考（**非结论**）：SAMPLE=3072 / CORE=768 / KEEP=256 / STAGING=4096；Writer tick=50ms；Batch 200/200ms。

### 3.3 环境变量白名单（Mode-D 概念）

| 变量 | PERF 要求 |
| --- | --- |
| `COMPOSE_PROJECT_NAME` | `healix-perf` |
| `MYSQL_*` / DB 名 | 仅 `healix_perf`；密码来自 `.env.perf` |
| `SPRING_DATASOURCE_URL` | 容器内 `jdbc:mysql://mysql:3306/healix_perf?...` |
| `HEALIX_OBS_JDBC_URL` | 与上同库或显式同主机；**禁止**回落未覆盖的生产 URL |
| `HEALIX_OBS_ENABLED` | 仅隔离实例按需 true；生产保持 false/NeverSample |
| `AGENT_LLM_ENABLED` | `false` |
| `HEALIX_USER_BASE_URL` / CORS | localhost 或不使用；**禁止**依赖生产域名写数据 |

---

## 4. 启动 / 健康检查 / 停止 / 清理命令（方案命令，本批不执行）

> 下列命令为**评审通过并另授落地后**的操作手册草稿。  
> **本批不得执行** `up` / 压测 / 删生产卷。

### 4.1 前置（每次）

```bash
# 确认不在生产目录误操作
pwd   # 应为 PERF 工作目录，而不是误 SSH 后的 /opt/healix 生产树「直接改」

# 确认无生产项目名冲突（示例）
docker ps -a --format '{{.Names}}' | grep -E 'healix-mysql|healix-backend' || true
# 若在生产机看到上述容器：只允许只读观察；禁止 compose -f 指到生产项目加压
```

### 4.2 Mode-M（无容器）— ENV-M 已提供 API/CLI

```bash
# 程序化（推荐；自动化测试已覆盖）
# ModeMEnvironment.start() → health() → stop()/close()

# CLI 同进程入口（类位于 test classpath；本批不常驻运行）
# java -cp <test+deps> com.healix.obs.perf.modem.ModeMEnvironment start|health|stop

# 清理：无持久化；删除本次指标输出目录即可
rm -rf "${PERF_ARTIFACT_DIR:?}"
```

详见 **§8**。

### 4.3 Mode-D（计划 compose 落地后）

```bash
export COMPOSE_PROJECT_NAME=healix-perf
export COMPOSE_FILE=docker-compose.perf.yml   # 实施批次创建
# cd 到含 .env.perf 的 PERF 目录
set -a && source .env.perf && set +a

# --- 启动（仅 MySQL 最小集示例）---
docker compose --env-file .env.perf up -d mysql
# 若需要后端：
# docker compose --env-file .env.perf up -d mysql redis backend

# --- 健康检查 ---
docker compose --env-file .env.perf ps
docker inspect --format '{{.State.Health.Status}}' healix-perf-mysql
docker exec healix-perf-mysql mysqladmin ping -h 127.0.0.1 -uroot -p"$MYSQL_ROOT_PASSWORD"
# 确认库名
docker exec healix-perf-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "SHOW DATABASES LIKE 'healix_perf';"
# 确认端口仅绑定回环（示例 13306）
# macOS/Linux: lsof -nP -iTCP:13306 -sTCP:LISTEN
# 期望：127.0.0.1:13306，而非 0.0.0.0 对公网（若必须 0.0.0.0，须防火墙拒绝外网）

# JDBC 冒烟（隔离库）
# jdbc:mysql://127.0.0.1:13306/healix_perf?...

# --- 停止 ---
docker compose --env-file .env.perf stop

# --- 清理（可逆分级）---
# L1 停容器保留卷
docker compose --env-file .env.perf down
# L2 删除 PERF 卷与数据目录（不可恢复；确认路径含 perf）
docker compose --env-file .env.perf down -v
rm -rf ./data-perf
# 禁止: rm -rf ./data 或 /opt/healix/data
```

### 4.4 故障时的生产保护

| 症状 | 动作 |
| --- | --- |
| 连接串解析到非白名单主机 | **拒绝启动**驱动 |
| 误发现正在操作 `healix-mysql` 且目录为 `/opt/healix` | **立即中止**；不执行 down -v |
| PERF MySQL 健康失败 | 只重启 `healix-perf-*`；不重启生产服务 |

---

## 5. 环境隔离验证步骤与证据要求

实施启动后（**另授**），须在报告中附证据；本批仅定义清单。

### 5.1 身份与命名

| 步骤 | 期望 | 证据 |
| --- | --- | --- |
| V1 项目名 | `COMPOSE_PROJECT_NAME=healix-perf` | `docker compose ls` 截取 |
| V2 容器名 | 均含 `perf`；**无**改动生产四件套容器 | `docker ps -a` |
| V3 库名 | 仅使用 `healix_perf` | `SHOW DATABASES` / JDBC URL 文本 |

### 5.2 网络与连接

| 步骤 | 期望 | 证据 |
| --- | --- | --- |
| V4 端口绑定 | PERF MySQL/后端仅本机或受控接口 | `lsof` / `docker port` |
| V5 生产不可达作为写目标 | 驱动配置无生产 IP；出站策略文档化 | `.env.perf` 脱敏摘录 + 驱动启动日志中的 JDBC URL |
| V6 与生产容器同机时 | 两组容器并存且无共享 network alias 指向生产 mysql 服务名误解析 | `docker network inspect` |

### 5.3 进程与 Writer

| 步骤 | 期望 | 证据 |
| --- | --- | --- |
| V7 PERF JVM PID ≠ 生产 backend PID | 分进程 | `ps` / 容器 ID |
| V8 写线程 | 指标来自 PERF 进程 counters | 指标文件头含 `env=perf` |
| V9 成功明细策略 | 生产仍 NeverSample；PERF 仅驱动替身 ALWAYS | 生产配置未改证明 + 驱动日志 |

### 5.4 数据面

| 步骤 | 期望 | 证据 |
| --- | --- | --- |
| V10 写入只落 PERF 库 | `healix_perf.obs_*` 有测试前缀行；生产 `healix.obs_*` 行数/时间戳无异常增长 | 两边 `COUNT`/`MAX(start_time)` 对比（只读生产） |
| V11 清理 | down -v 后 PERF 数据不可恢复；生产数据完整 | 清理前后核对 |
| V12 无 MQ/WAL | 未引入 Kafka 等 | 进程/compose 文件清单 |

### 5.5 失败即否决

任一出现则 **ENV 验收失败**，不得进入加压：

- JDBC 指向生产主机或库名 `healix`（非 `_perf`）  
- 使用生产容器名施压或 `down -v` 生产卷  
- 修改生产 `.env` / Limits / 开启生产成功明细  
- 无法提供 V5/V10 证据  

---

## 6. 与 PERF 场景矩阵的环境映射

| 场景 | 推荐模式 | 环境要点 |
| --- | --- | --- |
| S1 正常 / S2 峰值 / S3 突发 | Mode-M 或 Mode-D | 驱动控 \(R\)；ALWAYS 替身 |
| S4 队列满 | Mode-M 足够 | 填满 SAMPLE/CORE/KEEP |
| S5 DB 不可用 | Mode-D：**停** `healix-perf-mysql` 或拒连；Mode-M：FailMode | **禁止**停生产 MySQL |
| S6 Writer 积压 | Mode-D 更有意义 | 慢盘/小池仅限 PERF 实例参数 |
| S7 Shutdown 未刷尽 | 两模式均可 | `pipeline.shutdown()`；计 `detailShutdownDiscarded` |

---

## 7. 交付边界与后续

| 本批 | 后续另授 |
| --- | --- |
| 本文档方案 + Mode-M + **DRIVER 工具**（§8.6） | Mode-D compose；正式 PERF-1 加压 |
| 不常驻启动、不正式加压 | Mode-D §4/§5 取证；评审目标带 |
| 不改生产代码/默认配置 | 可选隔离 Spring 启动参数 |
| 不定容 | PERF-1 跑数后再议 Limits |

### 依赖门禁（仍阻塞加压）

1. 本文档评审通过  
2. PREFLIGHT 阻塞项中的**驱动与书面授权**仍缺则不可加压  
3. Mode-D 须完成 §5 取证后方可对 MySQL 场景施压  

---

## 8. Mode-M 实际实现与验证（ENV-M）

### 8.1 实现位置（测试源码，非生产启动入口）

| 类型 | 路径 |
| --- | --- |
| 环境生命周期 | `backend/health-app/src/test/java/com/healix/obs/perf/modem/ModeMEnvironment.java` |
| 隔离守卫 | `.../ModeMIsolationGuard.java` |
| 健康快照 | `.../ModeMHealth.java` |
| 违规异常 | `.../ModeMIsolationViolation.java` |
| 自动化测试 | `ModeMIsolationGuardTest`、`ModeMEnvironmentTest` |

**未修改：** `HealixApplication`、`ObservationRuntime` 生产装配、`application.yml`、生产 compose、Schema。

### 8.2 启动 / 健康 / 停止入口

| 入口 | 用法 |
| --- | --- |
| API | `ModeMEnvironment.start()` → `health()` → `stop()` / `close()` |
| CLI（同进程，供脚本；本批不常驻） | `ModeMEnvironment.main(["start"\|"health"\|"stop"])` |
| 装配 | `ObservationPipeline` + `InMemoryObsCoreStore` + `InMemoryObsDetailStore` + `NoopDataSource`；可控时钟；**无** Redis/MQ/JDBC 外连 |

ALWAYS 替身 `ModeMEnvironment.ALWAYS_SAMPLE` 仅供隔离 Pipeline/未来驱动调用；**不等于**开启生产成功明细采集（生产仍为 `NeverSampleSuccessDetails`）。

### 8.3 隔离验证行为（已实现）

启动与健康检查时：

1. Mode-M 专用键一旦出现即失败：`HEALIX_PERF_MODEM_JDBC_URL` / `REDIS` / `KAFKA` 及对应系统属性。  
2. `HEALIX_PERF_MODEM_TARGET=production|prod` 失败。  
3. ambient `SPRING_DATASOURCE_URL` / `HEALIX_OBS_*` / Redis 含生产标记（`healixapp.com`、`115.159.`、`/opt/healix`、生产容器名）失败。  
4. DataSource 必须为 InMemory/Noop；拒绝 Hikari/MySQL 驱动型。  
5. 本机 `jdbc:mysql://127.0.0.1/...` ambient **不**阻断（Mode-M **不接线**该 URL）。

### 8.4 自动化测试结果（本批执行）

```text
mvn -pl health-app -am test \
  -Dtest=ModeMIsolationGuardTest,ModeMEnvironmentTest \
  -Dsurefire.failIfNoSpecifiedTests=false
→ BUILD SUCCESS（2026-12-04）
```

覆盖：清洁环境通过；Mode-M JDBC/Redis/Kafka/生产 target 立即失败；生产域名/IP 标记失败；生命周期 start/health/stop；内存管道写入；健康在隔离破坏时 DOWN；stop 幂等。

### 8.5 Mode-M 隔离证据（测试级，非常驻环境）

| 证据 | 结果 |
| --- | --- |
| 无外部 JDBC 接线 | Pipeline 仅 InMemory/Noop DataSource |
| 无 Redis/MQ | 守卫拒绝专用键；代码路径无客户端 |
| 不改生产启动 | 仅 test 源码；`HealixApplication` 未动 |
| 不开启生产成功明细 | Runtime 仍 NeverSample；ALWAYS 仅 harness |
| 未实施 Mode-D / 未加压 / 未冻容量 | 本批遵守 |

### 8.6 DRIVER 挂钩（ENV-M 之后）

Mode-M 之上已实现独立负载驱动（见 `HEALIX_AI_FULL_TRACE_PHASE3B0_PERF1_DRIVER.md`）：

- API：`PerfLoadDriver` + `PerfDriverConfig.preset(S1…S7)`  
- 微负载单测已通过；**非正式加压**  
- CLI 默认拒绝，需 `HEALIX_PERF_DRIVER_ALLOW=1`

### 8.7 仍未解除的加压阻塞

- PERF-1 **书面授权**未下发；目标带未填  
- Mode-D 未实施；真实 JDBC 停库仍不可测（S5 目前为内存 FailMode）  
- 正式场景时长/并发参数未评审  


---

## 9. 声明与 STOP

| 项 | 结果 |
| --- | --- |
| 文档 | 本文件（ENV 方案 + ENV-M 实现记录） |
| Mode-M 代码 | test 源码新增（见 §8.1） |
| 常驻启动容器 / 加压 | **否** |
| 修改生产 main / 默认配置 / Schema / DB / compose | **否** |
| 落地 `docker-compose.perf.yml` / Mode-D | **否** |
| 容量冻结 / 关闭 PV / 开生产成功明细 | **否** |

### 核查依据

- 生产编排：`deploy/docker/docker-compose.yml`  
- PREFLIGHT：专用 perf 栈原为缺口；Mode-M 以内存入口补齐部分门禁  
- 测试：`ModeMIsolationGuardTest`、`ModeMEnvironmentTest`（BUILD SUCCESS）  

---

**PHASE_3B0_PERF1_ENV_M_IMPLEMENTED — AWAITING_REVIEW**

**STOP。** 等待人工评审；不得自行常驻启动环境、不得进入 PERF-1 加压、不得实施 Mode-D。
