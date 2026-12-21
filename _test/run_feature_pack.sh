#!/usr/bin/env bash
# Copy the feature scripts (P0: tick control / action pack / control flow / events + packets;
# P1: assertion library / fixtures + triggers / navigation) into the dev server's scripts dir
# and run them sequentially through run_suite.cjs.
# The dev server must be running with RCON (default 127.0.0.1:25575, password efptest).
#
# Env: EFP_SERVER_DIR (default run)
#      RCON_HOST / RCON_PORT / RCON_PASS / EFP_SUITE_TIMEOUT (same as run_suite.cjs)
set -euo pipefail
cd "$(dirname "$0")/.."

SERVER_DIR="${EFP_SERVER_DIR:-run}"
SCRIPTS_DIR="$SERVER_DIR/exfakeplayer/scripts"
mkdir -p "$SCRIPTS_DIR"
cp examples/features/tick_control.exfp \
   examples/features/action_pack.exfp \
   examples/features/control_flow.exfp \
   examples/features/flow_helper.exfp \
   examples/features/events_packets.exfp \
   examples/features/p1_asserts.exfp \
   examples/features/p1_fixtures.exfp \
   examples/features/p1_navigation.exfp \
   "$SCRIPTS_DIR/"

export RCON_PORT="${RCON_PORT:-25575}"
exec node _test/run_suite.cjs \
  tick_control.exfp \
  action_pack.exfp \
  control_flow.exfp \
  events_packets.exfp \
  p1_asserts.exfp \
  p1_fixtures.exfp \
  p1_navigation.exfp "$@"
