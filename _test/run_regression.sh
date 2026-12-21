#!/usr/bin/env bash
# Copy the 26.3 Fabric regression scripts into the dev server's scripts dir and
# run them sequentially through _test/run_suite.cjs. The server must be running
# with RCON (./gradlew --offline runServer; run/server.properties has
# enable-rcon=true, rcon.port=25590, rcon.password=efptest).
#
# Env: EFP_SERVER_DIR (default run)
#      RCON_HOST / RCON_PORT / RCON_PASS / EFP_SUITE_TIMEOUT (same as run_suite.cjs)
set -euo pipefail
cd "$(dirname "$0")/.."

SERVER_DIR="${EFP_SERVER_DIR:-run}"
SCRIPTS_DIR="$SERVER_DIR/exfakeplayer/scripts"
mkdir -p "$SCRIPTS_DIR"
cp examples/smoke263.exfp \
   examples/full263.exfp \
   examples/net_fault263.exfp \
   examples/lang263.exfp \
   examples/fixture263.exfp \
   examples/yvanchu263.exfp \
   examples/skip263.exfp \
   "$SCRIPTS_DIR/"

export RCON_PORT="${RCON_PORT:-25590}"
exec node _test/run_suite.cjs \
  smoke263.exfp \
  full263.exfp \
  net_fault263.exfp \
  lang263.exfp \
  fixture263.exfp \
  yvanchu263.exfp \
  skip263.exfp "$@"
