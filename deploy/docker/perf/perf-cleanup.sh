#!/usr/bin/env bash
# 清理 healix-perf：down -v 并删除 ./data-perf（不可恢复）。
# 强制确认；禁止路径不含 perf 时删除。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"

export COMPOSE_PROJECT_NAME=healix-perf

if [[ "${HEALIX_PERF_ALLOW_CLEANUP:-}" != "1" ]]; then
  echo "REFUSE: set HEALIX_PERF_ALLOW_CLEANUP=1 to destroy PERF volumes."
  exit 3
fi

if [[ ! -f docker-compose.perf.yml ]] || ! grep -q 'name: healix-perf' docker-compose.perf.yml; then
  echo "FAIL: refuse cleanup without healix-perf compose"
  exit 1
fi

# 禁止误删生产 data
if [[ -d ./data && ! -d ./data-perf ]]; then
  echo "WARN: ./data exists (may be prod-like). This script only removes ./data-perf"
fi

ENV_ARGS=()
if [[ -f .env.perf ]]; then
  ENV_ARGS=(--env-file .env.perf)
fi

docker compose "${ENV_ARGS[@]}" -f docker-compose.perf.yml down -v --remove-orphans

DATA_PERF="${ROOT}/data-perf"
if [[ -d "${DATA_PERF}" ]]; then
  case "${DATA_PERF}" in
    *data-perf)
      rm -rf "${DATA_PERF}"
      echo "REMOVED ${DATA_PERF}"
      ;;
    *)
      echo "FAIL: refuse to rm unexpected path ${DATA_PERF}"
      exit 1
      ;;
  esac
fi

echo "CLEANUP_OK project=healix-perf"
echo "NOTE: never ran docker against healix-mysql / ./data"
