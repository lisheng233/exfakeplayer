#!/usr/bin/env bash
# 一次性视觉回归验证：启动服务器与自动加入的 dev 客户端，跑基线/通过/失败/恢复四步，然后收尾。
set -u
cd "$(dirname "$0")/.."
if [ -z "${RCON_PORT:-}" ]; then
  RCON_PORT=$(grep -E '^rcon.port=' run/server.properties 2>/dev/null | head -1 | cut -d= -f2 | tr -d '\r')
  RCON_PORT="${RCON_PORT:-25575}"
fi
rm -rf runClient/exfakeplayer/baselines/p27_case
cp examples/visual/*.exfp run/exfakeplayer/scripts/
rm -f runserver_vis.log runclient_vis.log

SERVER_FIFO="${TMPDIR:-/tmp}/efp_vis_stdin_$$"
rm -f "$SERVER_FIFO"
mkfifo "$SERVER_FIFO"
exec 9<>"$SERVER_FIFO"
(./gradlew runServer --console=plain <&9 > runserver_vis.log 2>&1 &)
server_ready=0
for i in $(seq 1 90); do
  if grep -q "RCON running" runserver_vis.log 2>/dev/null; then server_ready=1; break; fi
  sleep 2
done
echo "server_ready=$server_ready"
if [ "$server_ready" -ne 1 ]; then tail -5 runserver_vis.log; exit 1; fi

SERVER_PORT=$(grep -E '^server-port=' run/server.properties 2>/dev/null | head -1 | cut -d= -f2 | tr -d '
')
SERVER_PORT="${SERVER_PORT:-25566}"
(EFP_CLIENT_AUTOJOIN=1 EFP_CLIENT_TARGET="127.0.0.1:$SERVER_PORT" ./gradlew runClient --console=plain > runclient_vis.log 2>&1 &)
client_joined=0
for i in $(seq 1 150); do
  if grep -q "joined the game" runserver_vis.log 2>/dev/null; then client_joined=1; break; fi
  sleep 2
done
echo "client_joined=$client_joined"
if [ "$client_joined" -ne 1 ]; then
  tail -8 runclient_vis.log
  RCON_PORT="$RCON_PORT" node _test/rcon.cjs "stop" >/dev/null 2>&1
exec 9>&-
rm -f "$SERVER_FIFO"
  exit 2
fi
sleep 5

RCON_PORT="$RCON_PORT" node _test/run_suite.cjs vis_pass.exfp; e1=$?
RCON_PORT="$RCON_PORT" node _test/run_suite.cjs vis_pass.exfp; e2=$?
RCON_PORT="$RCON_PORT" node _test/run_suite.cjs vis_fail_demo.exfp; e3=$?
RCON_PORT="$RCON_PORT" node _test/run_suite.cjs vis_pass.exfp; e4=$?
echo "RESULT e1=$e1 e2=$e2 e3=$e3 e4=$e4 (expected 0 0 1 0)"

RCON_PORT="$RCON_PORT" node _test/rcon.cjs "stop" >/dev/null 2>&1
exec 9>&-
rm -f "$SERVER_FIFO"
for i in $(seq 1 60); do
  if grep -q "All dimensions are saved" runserver_vis.log 2>/dev/null; then break; fi
  sleep 2
done
client_pid=$(timeout 8 powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object { \$_.CommandLine -like '*clientRunVmArgs*' -and \$_.CommandLine -like '*exfakeplayer*' } | Select-Object -First 1 -ExpandProperty ProcessId" 2>/dev/null | tr -d '\r')
if [ -n "${client_pid:-}" ]; then
  taskkill //F //PID "$client_pid" >/dev/null 2>&1 || true
  echo "killed_client_pid=$client_pid"
fi
