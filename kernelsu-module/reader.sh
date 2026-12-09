#!/system/bin/sh

umask 077
MODDIR=${0%/*}
STATE="$MODDIR/state"
LOCK="$STATE/direct-reader.lock"
[ "$(id -u)" = 0 ] || exit 1
mkdir -p "$STATE"
export CLASSPATH="$MODDIR/probe.apk"

alive() {
  [ -s "$LOCK/pid" ] || return 1
  RUN_PID=$(cat "$LOCK/pid")
  case "$RUN_PID" in ''|*[!0-9]*) return 1 ;; esac
  kill -0 "$RUN_PID" 2>/dev/null || return 1
  [ -r "/proc/$RUN_PID/cmdline" ] || return 1
  tr '\000' ' ' <"/proc/$RUN_PID/cmdline" | grep -F "$MODDIR/reader.sh run" >/dev/null
}
case "${1:-report}" in
  start)
    alive && { echo 'Automatic reader is already running.';exit 0; }
    [ -s "$STATE/direct-config.json" ] || [ -s "$STATE/note-config.json" ] || { echo 'Select a note or account scope first.';exit 1; }
    [ -x "$MODDIR/reader/frida-inject" ] || { echo 'Reader runtime is missing; install the full module ZIP.';exit 1; }
    nohup /system/bin/sh "$MODDIR/reader.sh" run </dev/null >"$STATE/direct-run.log" 2>&1 &
    echo 'Automatic reader requested.'
    ;;
  configure)
    alive && { echo 'Stop the reader before changing its scope.';exit 1; }
    [ "$#" = 7 ] || { echo 'Invalid automatic reader configuration.';exit 2; }
    /system/bin/app_process /system/bin local.xhs.dataprobe.DirectConfig --workdir "$STATE" configure "$2" "$3" "$4" "$5" "$6" "$7"
    ;;
  stop)
    touch "$STATE/direct-stop"
    echo 'Automatic reader stop requested.'
    ;;
  report)
    printf '{"worker":'
    if [ -s "$STATE/direct-worker.json" ]; then cat "$STATE/direct-worker.json";else printf '{"state":"idle"}';fi
    printf ',"config":'
    if [ -s "$STATE/direct-config.json" ]; then cat "$STATE/direct-config.json"
    elif [ -s "$STATE/note-config.json" ]; then cat "$STATE/note-config.json"
    else printf 'null';fi
    printf ',"snapshot":'
    if [ -s "$STATE/direct-view.json" ]; then cat "$STATE/direct-view.json";else printf 'null';fi
    printf ',"sendingReady":false}\n'
    ;;
  export)
    [ -s "$STATE/direct-state.json" ] || { echo 'No direct interaction report yet.';exit 1; }
    DEST="/sdcard/Download/xhs-direct-interactions-$(date +%Y%m%d-%H%M%S).json"
    cp "$STATE/direct-state.json" "$DEST" || exit 1
    echo "$DEST"
    ;;
  run)
    if [ -w /sys/fs/cgroup/cgroup.procs ]; then printf '%s\n' "$$" >/sys/fs/cgroup/cgroup.procs 2>/dev/null || :;fi
    if ! mkdir "$LOCK" 2>/dev/null; then
      alive && exit 0
      CREATED=$(stat -c %Y "$LOCK" 2>/dev/null)
      case "$CREATED" in ''|*[!0-9]*) exit 1 ;; esac
      [ "$(expr "$(date +%s)" - "$CREATED")" -ge 10 ] || exit 1
      rm -f "$LOCK/pid";rmdir "$LOCK" && mkdir "$LOCK" || exit 1
    fi
    printf '%s\n' "$$" >"$LOCK/pid"
    CAPTURE='';INGEST=''
    cleanup() {
      touch "$STATE/direct-stop"
      for CHILD in "$CAPTURE" "$INGEST"; do
        case "$CHILD" in ''|*[!0-9]*) continue ;; esac
        if [ -r "/proc/$CHILD/status" ] && [ "$(sed -n 's/^PPid:[[:space:]]*//p' "/proc/$CHILD/status")" = "$$" ]; then kill -TERM "$CHILD" 2>/dev/null;wait "$CHILD" 2>/dev/null;fi
      done
      printf '{"state":"stopped","updatedEpochMs":%s000}\n' "$(date +%s)" >"$STATE/direct-worker.json.tmp"
      mv -f "$STATE/direct-worker.json.tmp" "$STATE/direct-worker.json"
      rm -f "$LOCK/pid";rmdir "$LOCK" 2>/dev/null
    }
    trap cleanup EXIT
    trap 'exit 130' INT TERM
    TARGET=''
    for CANDIDATE in $(pidof com.xingin.xhs); do
      UID_VALUE=$(sed -n 's/^Uid:[[:space:]]*\([0-9]*\).*/\1/p' "/proc/$CANDIDATE/status")
      case "$UID_VALUE" in ''|*[!0-9]*) continue ;; esac
      if [ "$UID_VALUE" -lt 100000 ]; then TARGET=$CANDIDATE;break;fi
    done
    [ -n "$TARGET" ] || { echo 'Open the main Xiaohongshu app first.';exit 1; }
    if [ -s "$STATE/direct-config.json" ]; then CONFIG=$(cat "$STATE/direct-config.json");else CONFIG=$(cat "$STATE/note-config.json");fi
    cat "$MODDIR/reader/java-bridge.js" "$MODDIR/reader/core.js" "$MODDIR/reader/agent.js" >"$STATE/direct-agent.js"
    rm -f "$STATE/direct-stop"
    : >"$STATE/direct-input.log"
    "$MODDIR/reader/frida-inject" -p "$TARGET" -s "$STATE/direct-agent.js" -P "$CONFIG" >"$STATE/direct-input.log" 2>"$STATE/direct-attach-error.log" &
    CAPTURE=$!
    /system/bin/app_process /system/bin local.xhs.dataprobe.DirectIngest --workdir "$STATE" >"$STATE/direct-ingest.log" 2>&1 &
    INGEST=$!
    while [ ! -f "$STATE/direct-stop" ] && kill -0 "$CAPTURE" 2>/dev/null && kill -0 "$INGEST" 2>/dev/null; do
      printf '{"state":"running","targetPid":%s,"updatedEpochMs":%s000}\n' "$TARGET" "$(date +%s)" >"$STATE/direct-worker.json.tmp"
      mv -f "$STATE/direct-worker.json.tmp" "$STATE/direct-worker.json"
      sleep 1
    done
    ;;
  *) echo 'Unsupported automatic-reader operation.';exit 2 ;;
esac
