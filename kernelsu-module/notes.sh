#!/system/bin/sh

umask 077
MODDIR=${0%/*}
STATE="$MODDIR/state"
LOCK="$STATE/note-watch.lock"
export CLASSPATH="$MODDIR/probe.apk"
[ "$(id -u)" = 0 ] || exit 1
mkdir -p "$STATE" || exit 1
chmod 700 "$STATE"

# Root workers must not inherit the Manager app's cached-process freezer group.
case "${1:-report}" in run|job-run)
  if [ -w /sys/fs/cgroup/cgroup.procs ]; then printf '%s\n' "$$" >/sys/fs/cgroup/cgroup.procs 2>/dev/null || :;fi
  ;;
esac

alive() {
  [ -s "$LOCK/pid" ] || return 1
  WATCH_PID=$(cat "$LOCK/pid")
  case "$WATCH_PID" in ''|*[!0-9]*) return 1 ;; esac
  kill -0 "$WATCH_PID" 2>/dev/null || return 1
  [ -r "/proc/$WATCH_PID/cmdline" ] || return 1
  tr '\000' ' ' <"/proc/$WATCH_PID/cmdline" | grep -F "$MODDIR/notes.sh run" >/dev/null 2>&1
}

case "${1:-report}" in
  job-start)
    shift
    case "${1:-}" in catalog|configure|identities) TASK=$1 ;; *) exit 2 ;; esac
    shift
    JOB_ID=${1:-}
    case "$JOB_ID" in ''|*[!a-z0-9-]*) exit 2 ;; esac
    [ "${#JOB_ID}" -le 40 ] || exit 2
    shift
    nohup /system/bin/sh "$MODDIR/notes.sh" job-run "$TASK" "$JOB_ID" "$@" </dev/null >"$STATE/note-job-$TASK-$JOB_ID.log" 2>&1 &
    echo '{"requested":true}'
    ;;
  job-run)
    shift
    case "${1:-}" in catalog|configure|identities) TASK=$1 ;; *) exit 2 ;; esac
    shift
    JOB_ID=${1:-}
    case "$JOB_ID" in ''|*[!a-z0-9-]*) exit 2 ;; esac
    [ "${#JOB_ID}" -le 40 ] || exit 2
    shift
    JOB_FILE="$STATE/note-job-$TASK-$JOB_ID"
    /system/bin/app_process /system/bin local.xhs.dataprobe.NoteMonitor --workdir "$STATE" "$TASK" "$@" >"$JOB_FILE-$$.data"
    if [ "$?" = 0 ]; then
      printf '{"state":"done","result":' >"$JOB_FILE-$$.tmp"
      cat "$JOB_FILE-$$.data" >>"$JOB_FILE-$$.tmp"
      printf '}\n' >>"$JOB_FILE-$$.tmp"
    else
      printf '{"state":"error","error":"笔记操作失败，请重试或检查模块任务日志"}\n' >"$JOB_FILE-$$.tmp"
    fi
    mv -f "$JOB_FILE-$$.tmp" "$JOB_FILE.json"
    rm -f "$JOB_FILE-$$.data"
    ;;
  job-result)
    case "${2:-}" in catalog|configure|identities) TASK=$2 ;; *) exit 2 ;; esac
    JOB_ID=${3:-}
    case "$JOB_ID" in ''|*[!a-z0-9-]*) exit 2 ;; esac
    [ "${#JOB_ID}" -le 40 ] || exit 2
    if [ -s "$STATE/note-job-$TASK-$JOB_ID.json" ]; then cat "$STATE/note-job-$TASK-$JOB_ID.json";else echo '{"state":"pending"}';fi
    ;;
  report)
    printf '{"status":'
    if [ -s "$STATE/watch-status.json" ]; then cat "$STATE/watch-status.json";else printf '{"state":"idle"}';fi
    printf ',"config":'
    if [ -s "$STATE/note-config.json" ]; then cat "$STATE/note-config.json";else printf 'null';fi
    printf ',"snapshot":'
    if [ -s "$STATE/note-counter-state.json" ]; then cat "$STATE/note-counter-state.json";else printf 'null';fi
    printf ',"sendingReady":false}\n'
    ;;
  identity-report)
    if [ -s "$STATE/identity-candidates.json" ]; then cat "$STATE/identity-candidates.json";else echo '{"status":"not-scanned"}';fi
    ;;
  catalog)
    /system/bin/app_process /system/bin local.xhs.dataprobe.NoteMonitor --workdir "$STATE" "$1"
    ;;
  identities)
    shift
    [ "$#" -le 1 ] || { echo 'Only one optional public account ID is accepted.';exit 1; }
    /system/bin/app_process /system/bin local.xhs.dataprobe.NoteMonitor --workdir "$STATE" identities "$@"
    ;;
  identity-export)
    [ -s "$STATE/identity-candidates.json" ] || { echo 'Run an identity source scan first.';exit 1; }
    [ -d /sdcard/Download ] || { echo 'Unlock the phone to access Download.';exit 1; }
    DEST="/sdcard/Download/xhs-identity-candidates-$(date +%Y%m%d-%H%M%S).json"
    cp "$STATE/identity-candidates.json" "$DEST" || exit 1
    echo "$DEST"
    ;;
  configure)
    alive && { echo 'Stop the watcher before changing its settings.';exit 1; }
    shift
    /system/bin/app_process /system/bin local.xhs.dataprobe.NoteMonitor --workdir "$STATE" configure "$@"
    ;;
  start)
    alive && { echo 'Watcher is already running.';exit 0; }
    [ -s "$STATE/note-config.json" ] || { echo 'Select a cached note first.';exit 1; }
    command -v nohup >/dev/null 2>&1 || { echo 'nohup is unavailable.';exit 1; }
    nohup /system/bin/sh "$MODDIR/notes.sh" run </dev/null >"$STATE/note-watch.log" 2>&1 &
    echo 'Watcher requested.'
    ;;
  stop)
    touch "$STATE/watch-stop"
    echo 'Watcher stop requested.'
    ;;
  sample)
    alive && { echo 'Watcher is already sampling.';exit 1; }
    /system/bin/app_process /system/bin local.xhs.dataprobe.NoteMonitor --workdir "$STATE" sample
    ;;
  run)
    if ! mkdir "$LOCK" 2>/dev/null; then
      alive && exit 0
      CREATED=$(stat -c %Y "$LOCK" 2>/dev/null)
      NOW=$(date +%s)
      case "$CREATED" in ''|*[!0-9]*) exit 1 ;; esac
      AGE=$(expr "$NOW" - "$CREATED")
      [ "$AGE" -ge 10 ] || exit 1
      rm -f "$LOCK/pid"
      rmdir "$LOCK" 2>/dev/null && mkdir "$LOCK" || exit 1
    fi
    printf '%s\n' "$$" >"$LOCK/pid"
    cleanup() { rm -f "$LOCK/pid";rmdir "$LOCK" 2>/dev/null; }
    trap cleanup EXIT
    trap 'touch "$STATE/watch-stop"' INT TERM
    rm -f "$STATE/watch-stop"
    /system/bin/app_process /system/bin local.xhs.dataprobe.NoteMonitor --workdir "$STATE" watch &
    CHILD=$!
    # Interrupted waits do not release the lock while the child is still active.
    while kill -0 "$CHILD" 2>/dev/null; do wait "$CHILD";done
    ;;
  *) echo 'Unsupported note-monitor operation.';exit 2 ;;
esac
