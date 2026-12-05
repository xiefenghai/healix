# Healix PERF Mode-D（隔离 MySQL）

独立于生产 `docker-compose.yml`。项目 **`healix-perf`**，库 **`healix_perf`**，容器 **`healix-perf-mysql`**，数据 **`./data-perf`**，端口 **`127.0.0.1:13306`**。

## 命令

```bash
cd deploy/docker

# 1) 启动前隔离检查（不 up）
./perf/perf-isolation-check.sh

# 2) 静态验证（isolation + compose config，不 up）
./perf/perf-verify-static.sh

# 3) .env.perf 安全核查（须已从 example 生成 PERF-only 密码）
./perf/perf-preflight-env.sh

# 4) 启动（须评审授权）
# HEALIX_PERF_ALLOW_UP=1 ./perf/perf-up.sh

# 4) 停止（保留卷）
./perf/perf-down.sh

# 5) 销毁卷（危险）
# HEALIX_PERF_ALLOW_CLEANUP=1 ./perf/perf-cleanup.sh
```

## 禁止

- 生产 JDBC / Redis / Kafka / 账号密钥
- 库名 `healix`、容器 `healix-mysql`、目录 `/opt/healix` 写操作
- 开启生产 D13 成功明细采集
- 将 Mode-D 小跑结果冻结为容量

D-ENV 本批**不**执行 `up`。
