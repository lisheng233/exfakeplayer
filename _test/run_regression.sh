#!/usr/bin/env bash
# Copy the current yvanchuxiuzhen regression scripts into the dev server and run them
# sequentially through _test/run_suite.cjs. The dev server must be running with RCON.
#
# Env: EFP_SERVER_DIR (default ../1.20.1yvanchuxiuzhen/run)
#      RCON_HOST / RCON_PORT / RCON_PASS / EFP_SUITE_TIMEOUT (same as run_suite.cjs)
set -euo pipefail
cd "$(dirname "$0")/.."

SERVER_DIR="${EFP_SERVER_DIR:-../1.20.1yvanchuxiuzhen/run}"
SCRIPTS_DIR="$SERVER_DIR/exfakeplayer/scripts"
mkdir -p "$SCRIPTS_DIR"
cp examples/yvanchuxiuzhen/fabao_upgrade.exfp \
   examples/yvanchuxiuzhen/fabao_skills.exfp \
   examples/yvanchuxiuzhen/fabao_skill_p02.exfp \
   examples/yvanchuxiuzhen/fabao_liandan.exfp \
   examples/yvanchuxiuzhen/lianqi_assert.exfp \
   examples/yvanchuxiuzhen/fixture_smoke.exfp \
   examples/yvanchuxiuzhen/plugin_demo.exfp \
   "$SCRIPTS_DIR/"

exec node _test/run_suite.cjs \
  fabao_upgrade.exfp \
  fabao_skills.exfp \
  fabao_skill_p02.exfp \
  fabao_liandan.exfp \
  lianqi_assert.exfp \
  fixture_smoke.exfp \
  plugin_demo.exfp "$@"
