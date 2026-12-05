#!/usr/bin/env bash
# 停止 healix-perf（保留 data-perf 卷）。禁止对生产项目操作。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"

export COMPOSE_PROJECT_NAME=healix-perf
ENV_ARGS=()
if [[ -f .env.perf ]]; then
  ENV_ARGS=(--env-file .env.perf)
fi

# 安全：确认 compose 文件是 perf
if ! grep -q 'name: healix-perf' docker-compose.perf.yml; then
  echo "FAIL: docker-compose.perf.yml project name check failed"
  exit 1
fi

docker compose "${ENV_ARGS[@]}" -f docker-compose.perf.yml stop
docker compose "${ENV_ARGS[@]}" -f docker-compose.perf.yml ps -a || true
echo "DOWN_OK project=healix-perf (volumes retained under ./data-perf)"
