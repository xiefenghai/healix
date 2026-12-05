# Healix AI Full Trace — Phase 3-B.0-PERF-2-D-ENV-PREFLIGHT 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **PERF-2-D-ENV-PREFLIGHT**（补齐 `.env.perf` + 启动前安全核查） |
| 状态 | **PHASE_3B0_PERF2_DENV_PREFLIGHT_READY — AWAITING_REVIEW** |
| 日期 | 2026-12-04 |
| 前置 | D-ENV **PASS WITH WARNINGS**（静态通过；`.env.perf` 原为预期阻塞） |
| 范围 | 仅配置与核查；**不**启动容器；**不** D-SMOKE；**不**接生产 |
| 遵守 | D13 OFF；不定容；不改生产配置/业务代码；凭据不入 Git |

---

## 1. `.env.perf` 配置结论

| 项 | 结果 |
| --- | --- |
| 文件 | `deploy/docker/.env.perf`（**gitignored**：`.env.*`） |
| 凭据来源 | 本机 `openssl rand -base64 24` **新生成**；仓库内 **无** 生产 `.env` 可复用 |
| ROOT/USER 密码 | 已设置（各 32 字符）；非 `REPLACE*` 占位 |
| `COMPOSE_PROJECT_NAME` | `healix-perf` |
| DB 用户（约定） | `healix_perf`（compose 固定；与生产 `healix` 用户名隔离） |
| 库名 | `healix_perf` |
| 端口 | `13306` → 容器 3306，compose 绑定 `127.0.0.1` |
| JDBC 白名单 | `jdbc:mysql://127.0.0.1:13306/healix_perf?...`（已加引号，避免 `&` 被 shell 误解析） |
| `HEALIX_OBS_ENABLED` | **false**（本批不连库） |
| D13 | `HEALIX_PERF_D13_SUCCESS_DETAIL=off` |
| Redis/Kafka/DeepSeek/SPRING_DATASOURCE | **未配置** |

**未在报告中粘贴明文密码。** 明文仅存在于本机被忽略的 `.env.perf`。

## 2. 隔离核查（端口 / 卷 / 容器 / 库）

| 检查项 | 期望 | 结果 |
| --- | --- | --- |
| 项目名 | `healix-perf` | PASS |
| 容器名 | `healix-perf-mysql` | PASS |
| 库名 | `healix_perf` | PASS |
| 卷 | `./data-perf/mysql`（≠ `./data`） | PASS |
| 端口 | `127.0.0.1:13306` | PASS |
| 生产主机标记 | 无 `healixapp.com` / `115.159.` / `/opt/healix` | PASS |
| 生产库名 JDBC | 无 `/healix?` 目标 | PASS |

## 3. 禁止项核查

| 禁止 | 结果 |
| --- | --- |
| 生产地址 | PASS（无） |
| 生产凭据复用 | PASS（仓库无生产 `.env`；PERF 新密钥） |
| Redis / Kafka | PASS（未出现） |
| 生产 compose 操作 | PASS（脚本仅 `docker-compose.perf.yml`） |

## 4. 清理命令作用域（静态审计，未执行 cleanup）

| 脚本 | 门闩 | 作用对象 | 结果 |
| --- | --- | --- | --- |
| `perf-up.sh` | `HEALIX_PERF_ALLOW_UP=1` | `docker-compose.perf.yml` / project `healix-perf` | PASS |
| `perf-down.sh` | — | 同上；保留卷 | PASS |
| `perf-cleanup.sh` | `HEALIX_PERF_ALLOW_CLEANUP=1` | `down -v` + 仅删 `…/data-perf` | PASS |
| 生产 `healix-mysql` / `./data` | — | **不**作为清理目标 | PASS |

## 5. 本批执行的命令与结果

```text
./perf/perf-preflight-env.sh
→ ISOLATION_CHECK=PASS
→ PREFLIGHT=PASS
→ START_CONTAINERS=no
→ D_SMOKE=no
```

| 证据 | 结果 |
| --- | --- |
| 运行中 perf 容器 | **无** |
| `data-perf` 目录 | **未创建**（未 up） |
| `docker compose up` | **未执行** |

## 6. 变更清单

| 文件 | 说明 |
| --- | --- |
| `deploy/docker/.env.perf` | 新建 PERF 凭据（gitignore，不提交） |
| `deploy/docker/.env.perf.example` | JDBC URL 加引号说明 |
| `deploy/docker/perf/perf-preflight-env.sh` | 启动前安全核查脚本 |
| `docs/...PERF2_DENV_PREFLIGHT_REPORT.md` | 本报告 |

---

**PHASE_3B0_PERF2_DENV_PREFLIGHT_READY — AWAITING_REVIEW**

**STOP。** 不得自行 `up` 或进入 D-SMOKE。
