#!/usr/bin/env bash
set -u
cd "$(dirname "$0")/.."
SERVER_LOG="runserver_remote.log"
rm -f "$SERVER_LOG" client_remote_*.log
rm -rf run/exfakeplayer/scripts/results runClient/logs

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

joined=0
attempt=0
CGID=""
while [ "$attempt" -lt 3 ] && [ "$joined" -eq 0 ]; do
  attempt=$((attempt+1))
  CLOG="client_remote_$attempt.log"
  rm -f "$CLOG"
  EFP_CLIENT_AUTOJOIN=1 ./gradlew runClient --console=plain > "$CLOG" 2>&1 &
  CGID=$!
  for i in $(seq 1 75); do
    logins=$(grep -ac "logged in with entity id" "$SERVER_LOG" 2>/dev/null || echo 0)
    if [ "$logins" -ge 2 ]; then joined=1; break; fi
    kill -0 "$CGID" 2>/dev/null || break
    sleep 2
  done
  echo "ATTEMPT_$attempt joined=$joined logins=$(grep -ac 'logged in with entity id' "$SERVER_LOG" 2>/dev/null || echo 0)"
  if [ "$joined" -eq 0 ]; then
    kill "$CGID" 2>/dev/null || true
    sleep 5
    powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { \$_.CommandLine -match 'ClientDevLaunchHandler' } | Select-Object -ExpandProperty ProcessId" | while read pid; do taskkill //PID $pid //F 2>/dev/null; done
    sleep 3
  fi
done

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
echo "==== CLIENT LOGS (render) ===="
for f in client_remote_*.log; do if [ -f "$f" ]; then echo "--- $f ---"; grep -a -E "Connecting|remote render|render request|三视图|OBJ|Disconnect" "$f" | tail -10; fi; done
echo "==== CLIENT LATEST LOG TAILS ===="
for f in runClient/logs/latest.log; do if [ -f "$f" ]; then tail -5 "$f" | cut -c1-200; fi; done
echo "==== SERVER FEEDBACK ===="
grep -a -E "render request|client render" "$SERVER_LOG" | tail -15
echo "==== RENDER FILES ===="
find runClient/exfakeplayer/renders -maxdepth 2 -name "front.png" 2>/dev/null | tail -3
echo "==== DONE ===="
