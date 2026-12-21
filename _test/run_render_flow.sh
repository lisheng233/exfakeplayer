#!/usr/bin/env bash
# 26.3 客户端渲染闭环验证（需要 dev 服务端已启动：./gradlew --offline runServer，RCON 25590）。
#
# 本脚本会：
#   1) 检查 RCON 可用（未启动则直接退出，不会自行启动/关闭服务端）
#   2) 把 run/mods/*.jar 同步到 runClient/mods（客户端注册表必须与服务端一致，否则会被踢）
#   3) 以 EFP_CLIENT_AUTOJOIN=1 启动 dev 客户端并等待真实客户端进服
#   4) 准备 rendertarget 假玩家，依次运行：
#        render263.exfp（服务端脚本触发远程 views+obj 渲染）
#        vis_pass.exfp ×2（首次自动记录基线，随后对比通过）
#        vis_fail_demo.exfp（穿金甲，预期 FAILED 并产出 actual/diff）
#        vis_pass.exfp（恢复后再次通过）
#   5) 结束时只关闭本脚本启动的客户端 JVM，不会关闭服务端
#
# 环境变量：RCON_HOST / RCON_PORT（默认 25590）/ RCON_PASS / EFP_CLIENT_TARGET（默认 127.0.0.1:25565）
set -u
cd "$(dirname "$0")/.."

export RCON_HOST="${RCON_HOST:-127.0.0.1}"
export RCON_PORT="${RCON_PORT:-25590}"
export RCON_PASS="${RCON_PASS:-efptest}"
TARGET="${EFP_CLIENT_TARGET:-127.0.0.1:25565}"

rcon() { node _test/rcon.cjs "$@"; }

if ! rcon "list" >/dev/null 2>&1; then
  echo "[flow] dev server is not reachable via RCON on ${RCON_HOST}:${RCON_PORT}"
  echo "[flow] start it first: ./gradlew --offline runServer --console=plain"
  exit 1
fi

# 客户端模组列表必须与服务端一致（Fabric 注册表同步）
mkdir -p runClient/mods
if [ -d run/mods ]; then
  cp -n run/mods/*.jar runClient/mods/ 2>/dev/null || true
fi

# 脚本与假玩家
mkdir -p run/exfakeplayer/scripts build
cp examples/render263.exfp examples/visual/vis_pass.exfp examples/visual/vis_fail_demo.exfp run/exfakeplayer/scripts/
rcon "efp spawn rendertarget 164.5 75 164.5" >/dev/null 2>&1 || true

real_client_online() {
  local out names n
  out=$(rcon "list" 2>/dev/null | grep -a "players online" || true)
  names=${out#*: }
  [ -z "$names" ] && return 1
  IFS=',' read -ra ARR <<< "$names"
  for n in "${ARR[@]}"; do
    n=$(echo "$n" | tr -d ' \r')
    case "$n" in rendertarget|vis_bot|"") ;; *) return 0 ;; esac
  done
  return 1
}

if real_client_online; then
  echo "[flow] a real client is already online; reusing it"
  STARTED_CLIENT=0
else
  CLIENT_LOG="build/runclient_flow.log"
  rm -f "$CLIENT_LOG"
  EFP_CLIENT_AUTOJOIN=1 EFP_CLIENT_TARGET="$TARGET" ./gradlew --offline runClient --console=plain < /dev/null > "$CLIENT_LOG" 2>&1 &
  STARTED_CLIENT=1
fi

kill_started_client() {
  if [ "${STARTED_CLIENT:-0}" -eq 1 ]; then
    powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object { \$_.CommandLine -like '*exfakeplayer.clienttest.autoconnect*' } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force }" >/dev/null 2>&1 || true
  fi
}
trap kill_started_client EXIT

joined=0
for i in $(seq 1 120); do
  if real_client_online; then joined=1; break; fi
  sleep 2
done
if [ "$joined" -ne 1 ]; then
  echo "[flow] client did not join within 240s"
  if [ "$STARTED_CLIENT" -eq 1 ] && [ -f build/runclient_flow.log ]; then
    tail -15 build/runclient_flow.log | cut -c1-200
  fi
  exit 2
fi
echo "[flow] client online: $(rcon "list" 2>/dev/null | grep -a "players online" | tr -d '\r')"
sleep 3

fail=0
echo "=== render263.exfp ==="
node _test/run_suite.cjs render263.exfp || fail=1
echo "=== vis_pass.exfp #1 (record baseline + compare) ==="
node _test/run_suite.cjs vis_pass.exfp || fail=1
echo "=== vis_pass.exfp #2 ==="
node _test/run_suite.cjs vis_pass.exfp || fail=1
echo "=== vis_fail_demo.exfp (expected FAILED) ==="
if node _test/run_suite.cjs vis_fail_demo.exfp; then
  echo "[flow] ERROR: vis_fail_demo was expected to fail"
  fail=1
else
  echo "[flow] vis_fail_demo failed as expected (gold armor diff > threshold)"
fi
echo "=== vis_pass.exfp #3 (recover after fail demo) ==="
node _test/run_suite.cjs vis_pass.exfp || fail=1

echo "[flow] render outputs: $(find runClient/exfakeplayer/renders -maxdepth 2 -name model.obj 2>/dev/null | wc -l) obj / $(find runClient/exfakeplayer/renders -maxdepth 2 -name front.png 2>/dev/null | wc -l) front views"
echo "[flow] baselines: $(find runClient/exfakeplayer/baselines -name '*.png' 2>/dev/null | wc -l) png"
if [ "$fail" -eq 0 ]; then echo "[flow] RESULT: PASS"; else echo "[flow] RESULT: FAIL"; fi
exit "$fail"
