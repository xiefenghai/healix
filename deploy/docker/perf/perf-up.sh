#!/usr/bin/env bash
# 启动 healix-perf MySQL（须先隔离检查通过）。
# D-ENV 本批不执行本脚本；后续授权后：./perf/perf-up.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"

if [[ "${HEALIX_PERF_ALLOW_UP:-}" != "1" ]]; then
  echo "REFUSE: set HEALIX_PERF_ALLOW_UP=1 after review authorization to start containers."
  echo "D-ENV batch must not start containers by default."
  exit 3
fi

"${ROOT}/perf/perf-isolation-check.sh"

if [[ ! -f "${ROOT}/.env.perf" ]]; then
  echo "FAIL: missing .env.perf — copy .env.perf.example and fill PERF-only secrets"
  exit 1
fi

# shellcheck disable=SC1091
set -a && source "${ROOT}/.env.perf" && set +a
export COMPOSE_PROJECT_NAME=healix-perf

docker compose --env-file .env.perf -f docker-compose.perf.yml up -d mysql
docker compose --env-file .env.perf -f docker-compose.perf.yml ps
echo "UP_OK project=healix-perf service=mysql"
echo "JDBC tip: jdbc:mysql://127.0.0.1:${PERF_MYSQL_HOST_PORT:-13306}/healix_perf"
