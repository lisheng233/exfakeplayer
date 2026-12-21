#!/usr/bin/env bash
# Copy the 1.12.2 regression scripts into the dedicated test server and run them
# sequentially through _test/run_suite.cjs. The server must be running with RCON.
#
# Env: EFP_SERVER_DIR (default server)
#      RCON_HOST / RCON_PORT / RCON_PASS / EFP_SUITE_TIMEOUT (same as run_suite.cjs)
set -euo pipefail
cd "$(dirname "$0")/.."

SERVER_DIR="${EFP_SERVER_DIR:-server}"
SCRIPTS_DIR="$SERVER_DIR/exfakeplayer/scripts"
mkdir -p "$SCRIPTS_DIR"
cp examples/smoke112.exfp \
   examples/full112.exfp \
   examples/lang112.exfp \
   examples/skip112.exfp \
   "$SCRIPTS_DIR/"

export RCON_PORT="${RCON_PORT:-25579}"
exec node _test/run_suite.cjs \
  smoke112.exfp \
  full112.exfp \
  lang112.exfp \
  skip112.exfp "$@"
