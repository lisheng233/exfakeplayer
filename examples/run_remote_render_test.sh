#!/usr/bin/env bash
set -u
cd "$(dirname "$0")/.."
SERVER_LOG="runserver_remote.log"
CLIENT_LOG="client_remote.log"
rm -f "$SERVER_LOG" "$CLIENT_LOG"
rm -rf run/exfakeplayer/scripts/results

./gradlew runServer --console=plain > "$SERVER_LOG" 2>&1 &
SGID=$!
booted=0
for i in $(seq 1 150); do
  if grep -q "RCON running" "$SERVER_LOG" 2>/dev/null; then booted=1; break; fi
  kill -0 "$SGID" 2>/dev/null || break
  sleep 2
done
echo "SERVER_BOOTED=$booted"
if [ "$booted" -ne 1 ]; then kill "$SGID" 2>/dev/null; exit 1; fi
sleep 2
node _test/rcon.cjs "efp spawn rendertarget 2.5 200 2.5" "efp render rendertarget" || true

EFP_CLIENT_AUTOJOIN=1 ./gradlew runClient --console=plain > "$CLIENT_LOG" 2>&1 &
CGID=$!
joined=0
for i in $(seq 1 300); do
  logins=$(grep -ac "logged in with entity id" "$SERVER_LOG" 2>/dev/null || echo 0)
  if [ "$logins" -ge 2 ]; then joined=1; break; fi
  kill -0 "$CGID" 2>/dev/null || break
  if grep -q "BUILD FAILED" "$CLIENT_LOG" 2>/dev/null; then break; fi
  sleep 2
done
echo "CLIENT_JOINED=$joined (logins=$(grep -ac 'logged in with entity id' "$SERVER_LOG" 2>/dev/null || echo 0))"
if [ "$joined" -eq 1 ]; then
  sleep 5
  node _test/rcon.cjs "efp render rendertarget views 384" || true
  sleep 5
  node _test/rcon.cjs "efp script run render_test.exfp" || true
  done=0
  for i in $(seq 1 90); do
    if grep -q "STATE:" run/exfakeplayer/scripts/results/render_test*.log 2>/dev/null; then done=1; break; fi
    sleep 2
  done
  echo "SCRIPT_DONE=$done"
  echo "==== SCRIPT LOG ===="
  cat run/exfakeplayer/scripts/results/render_test*.log 2>/dev/null || echo NO_LOG
fi
node _test/rcon.cjs "stop" || true
sleep 6
kill "$CGID" 2>/dev/null || true
kill "$SGID" 2>/dev/null || true
sleep 3
powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { \$_.CommandLine -match 'exfakeplayer' } | Select-Object -ExpandProperty ProcessId" | while read pid; do taskkill //PID $pid //F 2>/dev/null; done
echo "==== CLIENT LOG (render) ===="
grep -a -E "remote render|render request|三视图|OBJ|Connecting" "$CLIENT_LOG" | tail -25
echo "==== SERVER FEEDBACK ===="
grep -a -E "render request|client render" "$SERVER_LOG" | tail -15
echo "==== RENDER FILES ===="
find run/exfakeplayer/renders -maxdepth 2 -name "front.png" -newer "$SERVER_LOG" 2>/dev/null | tail -3
echo "==== DONE ===="
