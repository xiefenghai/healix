#!/usr/bin/env bash
# .env.perf 启动前安全核查（不 up、不连库、不 cleanup 执行）。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "${ROOT}"
FAILED=0
pass() { echo "PASS  $*"; }
fail() { echo "FAIL  $*"; FAILED=1; }
warn() { echo "WARN  $*"; }

echo "=== PERF .env.perf preflight ==="

"${ROOT}/perf/perf-isolation-check.sh" || FAILED=1

if [[ ! -f .env.perf ]]; then
  fail ".env.perf missing"
  echo "PREFLIGHT=FAIL"
  exit 1
fi
pass ".env.perf exists"

# 不入 Git 确认
if git -C "${ROOT}/../.." check-ignore -q deploy/docker/.env.perf 2>/dev/null \
  || git -C "${ROOT}/../.." check-ignore -q .env.perf 2>/dev/null; then
  pass ".env.perf is gitignored"
else
  # 从仓库根检查
  if git -C /Users/mac/healix check-ignore -q deploy/docker/.env.perf; then
    pass ".env.perf is gitignored"
  else
    fail ".env.perf must be gitignored"
  fi
fi

set -a
# shellcheck disable=SC1091
source .env.perf
set +a

# --- 项目 / 库 / 端口 ---
[[ "${COMPOSE_PROJECT_NAME}" == "healix-perf" ]] && pass "COMPOSE_PROJECT_NAME=healix-perf" || fail "COMPOSE_PROJECT_NAME invalid"
[[ "${HEALIX_PERF_ENV:-}" == "1" ]] && pass "HEALIX_PERF_ENV=1" || fail "HEALIX_PERF_ENV must be 1"
[[ "${PERF_MYSQL_HOST_PORT}" == "13306" ]] && pass "PERF_MYSQL_HOST_PORT=13306" || fail "unexpected host port ${PERF_MYSQL_HOST_PORT}"

# --- 凭据：已设置且非占位 ---
if [[ -z "${PERF_MYSQL_ROOT_PASSWORD:-}" || "${PERF_MYSQL_ROOT_PASSWORD}" == REPLACE* ]]; then
  fail "PERF_MYSQL_ROOT_PASSWORD empty/placeholder"
else
  pass "PERF_MYSQL_ROOT_PASSWORD set (len=${#PERF_MYSQL_ROOT_PASSWORD})"
fi
if [[ -z "${PERF_MYSQL_PASSWORD:-}" || "${PERF_MYSQL_PASSWORD}" == REPLACE* ]]; then
  fail "PERF_MYSQL_PASSWORD empty/placeholder"
else
  pass "PERF_MYSQL_PASSWORD set (len=${#PERF_MYSQL_PASSWORD})"
fi

# --- 禁止生产标记 ---
if grep -Eiq 'healixapp\.com|115\.159\.|/opt/healix' .env.perf; then
  fail ".env.perf contains production host markers"
else
  pass "no production host markers in .env.perf"
fi

# --- JDBC 白名单 ---
URL="${HEALIX_OBS_JDBC_URL:-}"
if [[ -n "${URL}" ]]; then
  echo "${URL}" | grep -Eq 'jdbc:mysql://127\.0\.0\.1:13306/healix_perf(\?|$)' \
    && pass "HEALIX_OBS_JDBC_URL whitelisted (127.0.0.1:13306/healix_perf)" \
    || fail "HEALIX_OBS_JDBC_URL not on whitelist: ${URL}"
  echo "${URL}" | grep -Eq '/healix(\?|$)' && fail "JDBC targets non-perf database healix" || true
else
  warn "HEALIX_OBS_JDBC_URL unset"
fi
[[ "${HEALIX_OBS_JDBC_USERNAME:-}" == "healix_perf" ]] && pass "JDBC user healix_perf" || fail "JDBC user must be healix_perf"
[[ "${HEALIX_OBS_ENABLED:-false}" == "false" || "${HEALIX_OBS_ENABLED}" == "0" ]] \
  && pass "HEALIX_OBS_ENABLED=false (no smoke/connect this batch)" \
  || warn "HEALIX_OBS_ENABLED is on — D-ENV preflight batch should keep false until D-SMOKE"

# --- 禁止外部消息 / 生产密钥字段 ---
for k in REDIS_HOST REDIS_URL REDIS_PASSWORD KAFKA_BOOTSTRAP KAFKA_BROKERS DEEPSEEK_API_KEY SPRING_DATASOURCE_URL; do
  if grep -Eq "^[[:space:]]*${k}=" .env.perf; then
    val="$(grep -E "^[[:space:]]*${k}=" .env.perf | head -1 | cut -d= -f2-)"
    if [[ -n "${val}" && "${val}" != REPLACE* ]]; then
      fail "forbidden or risky key set: ${k}"
    else
      warn "${k} present but empty"
    fi
  else
    pass "no ${k} in .env.perf"
  fi
done

[[ "${HEALIX_PERF_D13_SUCCESS_DETAIL:-off}" == "off" ]] && pass "D13 success detail off" || fail "D13 must be off"

# --- compose 隔离再确认 ---
grep -q 'container_name: healix-perf-mysql' docker-compose.perf.yml && pass "container healix-perf-mysql" || fail "container name"
grep -q 'MYSQL_DATABASE: healix_perf' docker-compose.perf.yml && pass "compose DB healix_perf" || fail "compose DB"
grep -q './data-perf/mysql' docker-compose.perf.yml && pass "volume ./data-perf/mysql" || fail "volume path"
grep -q '127.0.0.1:' docker-compose.perf.yml && pass "loopback bind in compose" || fail "loopback bind"

# --- 清理脚本安全（静态审计，不执行 cleanup）---
CLEAN="${ROOT}/perf/perf-cleanup.sh"
if grep -Eq 'healix-mysql\b|/opt/healix|compose\.yml[^*]|docker-compose\.yml' "${CLEAN}"; then
  # allow mention in comments/echo only — fail if docker compose uses non-perf file
  if grep -E '^[^#]*docker compose.*docker-compose\.yml' "${CLEAN}"; then
    fail "cleanup references production docker-compose.yml"
  else
    pass "cleanup script does not invoke production compose file"
  fi
else
  pass "cleanup script has no production compose invocation"
fi
grep -q 'docker-compose.perf.yml' "${CLEAN}" && pass "cleanup targets docker-compose.perf.yml" || fail "cleanup missing perf compose"
grep -q 'data-perf' "${CLEAN}" && pass "cleanup targets data-perf only" || fail "cleanup data path"
grep -q 'HEALIX_PERF_ALLOW_CLEANUP' "${CLEAN}" && pass "cleanup gated by HEALIX_PERF_ALLOW_CLEANUP" || fail "cleanup ungated"
grep -q 'COMPOSE_PROJECT_NAME=healix-perf' "${CLEAN}" && pass "cleanup sets project healix-perf" || fail "cleanup project"

# down 脚本
DOWN="${ROOT}/perf/perf-down.sh"
grep -q 'docker-compose.perf.yml' "${DOWN}" && pass "down targets perf compose" || fail "down compose"
grep -q 'healix-perf' "${DOWN}" && pass "down project healix-perf" || fail "down project"

# up 门闩
grep -q 'HEALIX_PERF_ALLOW_UP' "${ROOT}/perf/perf-up.sh" && pass "up gated by HEALIX_PERF_ALLOW_UP" || fail "up ungated"

# 确认本批不启动：无运行中 perf 容器即可
if command -v docker >/dev/null 2>&1; then
  if docker ps --format '{{.Names}}' 2>/dev/null | grep -q 'healix-perf'; then
    warn "healix-perf container running — this preflight did not start it"
  else
    pass "no running healix-perf containers"
  fi
fi

echo "=== preflight done ==="
if [[ "${FAILED}" -ne 0 ]]; then
  echo "PREFLIGHT=FAIL"
  exit 1
fi
echo "PREFLIGHT=PASS"
echo "START_CONTAINERS=no"
echo "D_SMOKE=no"
exit 0
