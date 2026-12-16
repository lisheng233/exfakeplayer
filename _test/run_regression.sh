#!/usr/bin/env bash
# Copy the 1.21.1 regression scripts into the dev server and run them
# sequentially through _test/run_suite.cjs. The dev server must be running with RCON.
#
# Env: EFP_SERVER_DIR (default run)
#      RCON_HOST / RCON_PORT / RCON_PASS / EFP_SUITE_TIMEOUT (same as run_suite.cjs)
set -euo pipefail
cd "$(dirname "$0")/.."

SERVER_DIR="${EFP_SERVER_DIR:-run}"
SCRIPTS_DIR="$SERVER_DIR/exfakeplayer/scripts"
mkdir -p "$SCRIPTS_DIR"
cp examples/smoke121.exfp \
   examples/network/net_fault.exfp \
   examples/yvanchuxiuzhen121/fabao_upgrade.exfp \
   examples/yvanchuxiuzhen121/fabao_skills.exfp \
   examples/yvanchuxiuzhen121/fabao_skill_p02.exfp \
   examples/yvanchuxiuzhen121/fabao_liandan.exfp \
   examples/yvanchuxiuzhen121/lianqi_assert.exfp \
   examples/yvanchuxiuzhen121/fixture_smoke.exfp \
   "$SCRIPTS_DIR/"

export RCON_PORT="${RCON_PORT:-25578}"
exec node _test/run_suite.cjs \
  smoke121.exfp \
  net_fault.exfp \
  fabao_upgrade.exfp \
  fabao_skills.exfp \
  fabao_skill_p02.exfp \
  fabao_liandan.exfp \
  lianqi_assert.exfp \
  fixture_smoke.exfp "$@"
