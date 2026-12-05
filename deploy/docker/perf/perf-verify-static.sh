#!/usr/bin/env bash
# 静态验证：隔离检查 + docker compose config（不 up）。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"

"${ROOT}/perf/perf-isolation-check.sh"

# compose config 需要变量；用 example 生成临时 env（不写真实密钥到磁盘长期）
TMP_ENV="$(mktemp)"
trap 'rm -f "${TMP_ENV}"' EXIT
cp .env.perf.example "${TMP_ENV}"
# 满足 ${VAR:?} 插值
if grep -q 'REPLACE_WITH_PERF_ONLY_ROOT_SECRET' "${TMP_ENV}"; then
  # macOS sed
  sed -i.bak 's/REPLACE_WITH_PERF_ONLY_ROOT_SECRET/perf_static_root_only/g' "${TMP_ENV}"
  sed -i.bak 's/REPLACE_WITH_PERF_ONLY_USER_SECRET/perf_static_user_only/g' "${TMP_ENV}"
  rm -f "${TMP_ENV}.bak"
fi

export COMPOSE_PROJECT_NAME=healix-perf
echo "=== docker compose config (no up) ==="
docker compose --env-file "${TMP_ENV}" -f docker-compose.perf.yml config >/tmp/healix-perf-compose.rendered.yml
echo "RENDERED=/tmp/healix-perf-compose.rendered.yml"

# 渲染结果再扫生产标记与库名
if grep -Eiq 'healixapp\.com|115\.159\.|/opt/healix' /tmp/healix-perf-compose.rendered.yml; then
  echo "FAIL: rendered compose contains production markers"
  exit 1
fi
if ! grep -q 'healix_perf' /tmp/healix-perf-compose.rendered.yml; then
  echo "FAIL: rendered compose missing healix_perf"
  exit 1
fi
if grep -E 'MYSQL_DATABASE:[[:space:]]*healix[[:space:]]*$' /tmp/healix-perf-compose.rendered.yml; then
  echo "FAIL: rendered compose uses database healix"
  exit 1
fi
if ! grep -Eq '127\.0\.0\.1:|host_ip:[[:space:]]*127\.0\.0\.1' /tmp/healix-perf-compose.rendered.yml; then
  echo "FAIL: rendered compose missing loopback bind"
  exit 1
fi

echo "STATIC_VERIFY=PASS"
echo "D13_SUCCESS_DETAIL=off (documented; not enabled)"
echo "CAPACITY_FROZEN=false"
