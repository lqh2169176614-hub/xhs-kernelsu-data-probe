#!/system/bin/sh

umask 077
MODDIR=${0%/*}
STATE="$MODDIR/state"
LOCK="$STATE/lan-server.lock"
[ "$(id -u)" = 0 ] || { echo 'Root authorization is required.';exit 1; }
mkdir -p "$STATE" || exit 1

alive() {
  [ -s "$LOCK/pid" ] || return 1
  SERVER_PID=$(cat "$LOCK/pid")
  case "$SERVER_PID" in ''|*[!0-9]*) return 1 ;; esac
  kill -0 "$SERVER_PID" 2>/dev/null || return 1
  [ -r "/proc/$SERVER_PID/cmdline" ] || return 1
  tr '\000' ' ' <"/proc/$SERVER_PID/cmdline" | grep -F 'local.xhs.dataprobe.LanConsole' >/dev/null 2>&1
}

case "${1:-status}" in
  start)
    alive && { echo 'Local Wi-Fi service is already running.';exit 0; }
    if [ -d "$LOCK" ]; then
      CREATED=$(stat -c %Y "$LOCK" 2>/dev/null);NOW=$(date +%s)
      case "$CREATED" in ''|*[!0-9]*) echo 'Cannot inspect the previous Wi-Fi service lock.';exit 1 ;; esac
      [ "$(expr "$NOW" - "$CREATED")" -ge 10 ] || { echo 'Local Wi-Fi service is starting.';exit 1; }
      rm -f "$LOCK/pid";rmdir "$LOCK" 2>/dev/null || exit 1
    fi
    nohup /system/bin/sh "$MODDIR/lan.sh" run </dev/null >"$STATE/lan-server.log" 2>&1 &
    echo 'Local Wi-Fi service requested.'
    ;;
  stop)
    touch "$STATE/lan-stop"
    if [ -s "$LOCK/pid" ]; then SERVER_PID=$(cat "$LOCK/pid");else SERVER_PID='';fi
    case "$SERVER_PID" in ''|*[!0-9]*) echo 'Local Wi-Fi service stop requested.';exit 0 ;; esac
    COUNT=0
    while kill -0 "$SERVER_PID" 2>/dev/null && [ "$COUNT" -lt 8 ]; do sleep 1;COUNT=$((COUNT+1));done
    if kill -0 "$SERVER_PID" 2>/dev/null; then
      kill -TERM "$SERVER_PID" 2>/dev/null
      sleep 1
      if ! kill -0 "$SERVER_PID" 2>/dev/null; then rm -f "$LOCK/pid";rmdir "$LOCK" 2>/dev/null;fi
    fi
    echo 'Local Wi-Fi service stopped.'
    ;;
  rotate)
    /system/bin/sh "$MODDIR/lan.sh" stop >/dev/null
    sleep 2
    rm -f "$STATE/lan-key" "$STATE/lan-key.tmp"
    /system/bin/sh "$MODDIR/lan.sh" start
    ;;
  status)
    printf '{"server":'
    if alive && [ -s "$STATE/lan-server.json" ]; then cat "$STATE/lan-server.json"
    elif [ -s "$STATE/lan-server.json" ] && grep -q '"state":"error"' "$STATE/lan-server.json"; then cat "$STATE/lan-server.json"
    else printf '{"state":"stopped","port":39121,"addresses":[],"error":""}';fi
    printf ',"key":"'
    if alive && [ -s "$STATE/lan-key" ]; then tr -dc 'a-f0-9' <"$STATE/lan-key";fi
    printf '"}\n'
    ;;
  run)
    if [ -w /sys/fs/cgroup/cgroup.procs ]; then printf '%s\n' "$$" >/sys/fs/cgroup/cgroup.procs 2>/dev/null || :;fi
    if ! mkdir "$LOCK" 2>/dev/null; then alive && exit 0;exit 1;fi
    printf '%s\n' "$$" >"$LOCK/pid"
    export CLASSPATH="$MODDIR/probe.apk"
    cleanup() {
      touch "$STATE/lan-stop"
      rm -f "$LOCK/pid";rmdir "$LOCK" 2>/dev/null
    }
    trap cleanup EXIT
    trap 'exit 130' INT TERM
    rm -f "$STATE/lan-stop"
    exec /system/bin/app_process /system/bin local.xhs.dataprobe.LanConsole --workdir "$STATE"
    ;;
  *) echo 'Unsupported local Wi-Fi operation.';exit 2 ;;
esac
