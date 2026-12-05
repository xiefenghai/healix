#!/usr/bin/env bash
# PERF Mode-D 启动前隔离检查（不启动容器）。失败 exit 1。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
COMPOSE_FILE="${ROOT}/docker-compose.perf.yml"
ENV_FILE="${ROOT}/.env.perf"
ENV_EXAMPLE="${ROOT}/.env.perf.example"
FAILED=0

pass() { echo "PASS  $*"; }
fail() { echo "FAIL  $*"; FAILED=1; }
warn() { echo "WARN  $*"; }

echo "=== PERF Mode-D isolation check ==="
echo "ROOT=${ROOT}"

# 1) 工作目录不得是生产 /opt/healix 误操作面（提示）
if [[ "${ROOT}" == /opt/healix* ]]; then
  fail "REFUSE: scripts under /opt/healix — use a PERF working copy, not production tree"
else
  pass "workdir not /opt/healix (${ROOT})"
fi

# 2) compose 文件
if [[ ! -f "${COMPOSE_FILE}" ]]; then
  fail "missing ${COMPOSE_FILE}"
else
  pass "compose file present"
fi

# 3) 禁止生产标记出现在 compose.perf
if grep -Eiq 'healixapp\.com|115\.159\.|/opt/healix|container_name:\s*healix-mysql\b|MYSQL_DATABASE:\s*healix\b' "${COMPOSE_FILE}"; then
  fail "compose.perf contains production markers or healix (non-perf) database name"
else
  pass "compose.perf has no production host/db markers"
fi

if ! grep -q 'name: healix-perf' "${COMPOSE_FILE}"; then
  fail "compose project name must be healix-perf"
else
  pass "project name healix-perf"
fi

if ! grep -q 'container_name: healix-perf-mysql' "${COMPOSE_FILE}"; then
  fail "expected container_name healix-perf-mysql"
else
  pass "container healix-perf-mysql"
fi

if ! grep -q 'MYSQL_DATABASE: healix_perf' "${COMPOSE_FILE}"; then
  fail "MYSQL_DATABASE must be healix_perf"
else
  pass "database healix_perf"
fi

if ! grep -q '127.0.0.1:' "${COMPOSE_FILE}"; then
  fail "MySQL ports must bind 127.0.0.1 only"
else
  pass "loopback port bind present"
fi

if grep -Eiq 'kafka|KAFKA' "${COMPOSE_FILE}"; then
  fail "Kafka must not appear in Mode-D minimal compose"
else
  pass "no Kafka in compose.perf"
fi

# 4) env 模板与真实 env
if [[ ! -f "${ENV_EXAMPLE}" ]]; then
  fail "missing ${ENV_EXAMPLE}"
else
  pass ".env.perf.example present"
fi

if [[ -f "${ENV_FILE}" ]]; then
  pass ".env.perf present (will validate contents)"
  if grep -Eiq 'healixapp\.com|115\.159\.|/opt/healix' "${ENV_FILE}"; then
    fail ".env.perf contains production host markers"
  else
    pass ".env.perf has no production host markers"
  fi
  if grep -Eiq 'jdbc:mysql://[^/]+/healix\?' "${ENV_FILE}" || grep -Eiq 'jdbc:mysql://[^/]+/healix$' "${ENV_FILE}"; then
    fail ".env.perf JDBC points to database healix (production name)"
  else
    pass ".env.perf JDBC does not target healix (non-perf) db name"
  fi
  if grep -Eiq 'DEEPSEEK_API_KEY=.+' "${ENV_FILE}" && ! grep -Eiq 'DEEPSEEK_API_KEY=\s*$|DEEPSEEK_API_KEY=sk-placeholder|DEEPSEEK_API_KEY=REPLACE' "${ENV_FILE}"; then
    warn ".env.perf sets DEEPSEEK_API_KEY — Mode-D minimal set should not need LLM keys"
  fi
  # shellcheck disable=SC1090
  set -a
  # shellcheck source=/dev/null
  source "${ENV_FILE}"
  set +a
  if [[ "${COMPOSE_PROJECT_NAME:-}" != "healix-perf" ]]; then
    fail "COMPOSE_PROJECT_NAME must be healix-perf (got: ${COMPOSE_PROJECT_NAME:-empty})"
  else
    pass "COMPOSE_PROJECT_NAME=healix-perf"
  fi
  if [[ -z "${PERF_MYSQL_ROOT_PASSWORD:-}" || "${PERF_MYSQL_ROOT_PASSWORD}" == REPLACE* ]]; then
    warn "PERF_MYSQL_ROOT_PASSWORD still placeholder — fill before up"
  else
    pass "PERF_MYSQL_ROOT_PASSWORD set"
  fi
  if [[ -z "${PERF_MYSQL_PASSWORD:-}" || "${PERF_MYSQL_PASSWORD}" == REPLACE* ]]; then
    warn "PERF_MYSQL_PASSWORD still placeholder — fill before up"
  else
    pass "PERF_MYSQL_PASSWORD set"
  fi
else
  warn ".env.perf missing — copy from .env.perf.example before up (static OK for D-ENV file batch)"
fi

# 5) 数据卷路径不得指向生产 ./data/mysql
if [[ -L "${ROOT}/data-perf" ]]; then
  target="$(readlink "${ROOT}/data-perf" || true)"
  if [[ "${target}" == *"/data/"* && "${target}" != *data-perf* ]]; then
    fail "data-perf symlink looks like production data path: ${target}"
  fi
fi
pass "data-perf path check (./data-perf/mysql in compose)"

# 6) 同机生产容器存在时仅警告
if command -v docker >/dev/null 2>&1; then
  if docker ps -a --format '{{.Names}}' 2>/dev/null | grep -qx 'healix-mysql'; then
    warn "healix-mysql exists on this host — never down -v that container; PERF uses healix-perf-mysql only"
  else
    pass "no healix-mysql container name conflict observed"
  fi
  if docker ps -a --format '{{.Names}}' 2>/dev/null | grep -qx 'healix-perf-mysql'; then
    warn "healix-perf-mysql already exists (stopped or running) — ok if intentional"
  fi
else
  warn "docker CLI not available — skip live container name probe"
fi

echo "=== done ==="
if [[ "${FAILED}" -ne 0 ]]; then
  echo "ISOLATION_CHECK=FAIL"
  exit 1
fi
echo "ISOLATION_CHECK=PASS"
exit 0
