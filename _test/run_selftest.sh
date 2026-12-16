#!/usr/bin/env bash
# Run the dev server headlessly, execute the built-in selftest via RCON, print results.
set -u
cd "$(dirname "$0")/.."

RESULT_DIR="run/exfakeplayer/scripts/results"
LOG="runserver.log"
rm -f "$LOG"
rm -rf "$RESULT_DIR"

./gradlew runServer --console=plain > "$LOG" 2>&1 &
GPID=$!

booted=0
for i in $(seq 1 150); do
  if grep -q "RCON running" "$LOG" 2>/dev/null; then booted=1; break; fi
  if ! kill -0 "$GPID" 2>/dev/null; then break; fi
  sleep 2
done
echo "BOOTED=$booted"

if [ "$booted" -eq 1 ]; then
  sleep 2
  node _test/rcon.cjs "efp spawn diagbot" "efp diag diagbot" "efp remove diagbot" || true
  node _test/rcon.cjs "efp selftest" || true

  finished=0
  for i in $(seq 1 60); do
    if grep -q "STATE:" "$RESULT_DIR"/selftest_1.log 2>/dev/null; then finished=1; break; fi
    sleep 2
  done
  echo "SELFTEST_FINISHED=$finished"

  if [ -f "$RESULT_DIR/selftest_1.log" ]; then
    echo "==== SELFTEST RESULT ===="
    cat "$RESULT_DIR/selftest_1.log"
  fi

  sleep 1
  node _test/rcon.cjs "efp script status" "efp list" "efp info selftest_bot" || true
  sleep 1
  node _test/rcon.cjs "stop" || true

  for i in $(seq 1 30); do
    kill -0 "$GPID" 2>/dev/null || break
    sleep 2
  done
fi

kill "$GPID" 2>/dev/null || true
echo "==== SERVER ERRORS ===="
grep -a -E "ERROR|Exception|Caused by" "$LOG" | grep -v "CoreModBaseTransformer" | tail -40
echo "==== DONE ===="
