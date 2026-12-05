# Healix AI Full Trace — Phase 3-B.0-PERF-2-D-ENV 报告

| 项 | 内容 |
| --- | --- |
| 批次 | **Phase 3-B.0-PERF-2-D-ENV** |
| 状态 | **D-ENV PASS WITH WARNINGS → PREFLIGHT 已补 `.env.perf`（见 PREFLIGHT 报告）** |
| 日期 | 2026-12-04 |
| 范围 | 落地 Mode-D 环境文件与验证脚本；**不**启动容器、不 Smoke/加压、不接生产 |
| 遵守 | D13 OFF；不定容；不改生产配置/业务代码 |

---

## 1. 文件清单

| 文件 | 说明 |
| --- | --- |
| `deploy/docker/docker-compose.perf.yml` | 项目 `healix-perf`；仅 MySQL；库 `healix_perf`；容器 `healix-perf-mysql`；`127.0.0.1:13306`；卷 `./data-perf/mysql`；cpu/mem limits |
| `deploy/docker/.env.perf.example` | PERF-only 占位密钥；禁止生产 JDBC/Redis/Kafka |
| `deploy/docker/perf/perf-isolation-check.sh` | 启动前隔离检查 |
| `deploy/docker/perf/perf-verify-static.sh` | isolation + `compose config`（不 up） |
| `deploy/docker/perf/perf-up.sh` | 启动（需 `HEALIX_PERF_ALLOW_UP=1`；本批未执行） |
| `deploy/docker/perf/perf-down.sh` | 停止保留卷 |
| `deploy/docker/perf/perf-cleanup.sh` | down -v + 删 data-perf（需 `HEALIX_PERF_ALLOW_CLEANUP=1`） |
| `deploy/docker/perf/README.md` | 命令说明 |
| `.gitignore` | `!.env.perf.example`；`deploy/docker/data-perf/` |

## 2. 实际配置摘要

| 项 | 值 |
| --- | --- |
| COMPOSE project | `healix-perf` |
| DB | `healix_perf` / user `healix_perf` |
| Port | `127.0.0.1:13306→3306` |
| Volume | `./data-perf/mysql`（≠ `./data`） |
| Resources | cpus=1.0；mem_limit=768m |
| Redis/Kafka/nginx | **未启用** |
| D13 | label `healix.d13.success_detail=off`；未开采集 |

## 3. 隔离检查结果（本批已执行）

```text
./perf/perf-isolation-check.sh
→ ISOLATION_CHECK=PASS
  WARN: .env.perf missing（D-ENV 文件批允许；up 前须复制填写）
```

## 4. 静态验证结果（本批已执行）

```text
./perf/perf-verify-static.sh
→ STATIC_VERIFY=PASS
→ D13_SUCCESS_DETAIL=off
→ CAPACITY_FROZEN=false
→ docker compose config 渲染成功（无 up）
```

## 5. 未执行 / 证据

| 项 | 结果 |
| --- | --- |
| `docker compose up` | **未执行**（`HEALIX_PERF_ALLOW_UP` 未设） |
| healix-perf 容器 | **不存在** |
| data-perf 目录 | **未创建** |
| 生产资源连接 | **无** |
| 生产代码/配置修改 | **无**（仅 `.gitignore` 与 deploy/docs） |

## 6. 启停清理命令（授权后）

见 `deploy/docker/perf/README.md`。

---

**PHASE_3B0_PERF2_DENV_READY — AWAITING_REVIEW**

**STOP。** 不得自行 `up` 或进入 D-SMOKE。
