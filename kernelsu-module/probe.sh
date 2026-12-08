#!/system/bin/sh

umask 077
MODDIR=${0%/*}
STATE="$MODDIR/state"
LOCK="$STATE/scan.lock"
export CLASSPATH="$MODDIR/probe.apk"

if [ "$(id -u)" != "0" ]; then
  echo 'Root authorization is required.'
  exit 1
fi
mkdir -p "$STATE" || exit 1
chmod 700 "$STATE"

write_status() {
  printf '{"state":"%s","phase":"%s","error":"%s"}\n' "$1" "$2" "$3" >"$STATE/status.json.tmp"
  mv -f "$STATE/status.json.tmp" "$STATE/status.json"
}

lock_alive() {
  [ -s "$LOCK/pid" ] || return 1
  OWNER=$(cat "$LOCK/pid")
  case "$OWNER" in ''|*[!0-9]*) return 1 ;; esac
  kill -0 "$OWNER" 2>/dev/null || return 1
  [ -r "/proc/$OWNER/cmdline" ] || return 1
  tr '\000' ' ' <"/proc/$OWNER/cmdline" | grep -F "$MODDIR/probe.sh run" >/dev/null 2>&1
}

acquire_lock() {
  if ! mkdir "$LOCK" 2>/dev/null; then
    if lock_alive; then echo 'Another scan is running.';return 1;fi
    CREATED=$(stat -c %Y "$LOCK" 2>/dev/null)
    NOW=$(date +%s)
    case "$CREATED" in ''|*[!0-9]*) echo 'Cannot inspect existing lock.';return 1 ;; esac
    AGE=$(expr "$NOW" - "$CREATED")
    if [ "$AGE" -lt 10 ]; then echo 'A scan is starting.';return 1;fi
    rm -f "$LOCK/pid"
    rmdir "$LOCK" 2>/dev/null || return 1
    mkdir "$LOCK" || return 1
  fi
  printf '%s\n' "$$" >"$LOCK/pid"
}

case "${1:-run}" in
  info)
    /system/bin/app_process /system/bin local.xhs.dataprobe.ModuleInfo
    ;;
  update-check)
    /system/bin/app_process /system/bin local.xhs.dataprobe.CloudUpdate
    ;;
  start)
    if lock_alive; then echo 'A scan is already running.';exit 0;fi
    if ! command -v nohup >/dev/null 2>&1; then echo 'nohup is unavailable; use the module Action button.';exit 1;fi
    nohup /system/bin/sh "$MODDIR/probe.sh" run </dev/null >"$STATE/action.log" 2>&1 &
    echo 'Scan requested.'
    ;;
  status)
    if [ -s "$STATE/status.json" ]; then
      if grep -q '"state":"running"' "$STATE/status.json" && ! lock_alive; then
        echo '{"state":"interrupted","phase":"stopped","error":"Previous process ended; start again to recover."}'
      else cat "$STATE/status.json";fi
    else echo '{"state":"idle","phase":"ready"}';fi
    ;;
  report)
    if [ -s "$STATE/report.json" ]; then cat "$STATE/report.json";else echo '{}';fi
    ;;
  cancel)
    if lock_alive; then touch "$STATE/cancel";echo 'Cancellation requested.';else echo 'No active scan.';fi
    ;;
  export)
    if [ ! -s "$STATE/report.json" ]; then echo 'No report available.';exit 1;fi
    if [ ! -d /sdcard/Download ]; then echo 'Unlock the phone to access Download.';exit 1;fi
    DEST="/sdcard/Download/xhs-kernelsu-report-$(date +%Y%m%d-%H%M%S).json"
    cp "$STATE/report.json" "$DEST" || exit 1
    echo "$DEST"
    ;;
  run)
    acquire_lock || exit 1
    CHILD_PID=''
    cleanup() { rm -f "$LOCK/pid";rmdir "$LOCK" 2>/dev/null; }
    interrupt_run() {
      touch "$STATE/cancel"
      if [ -n "$CHILD_PID" ] && [ -r "/proc/$CHILD_PID/status" ]; then
        CHILD_PARENT=$(sed -n 's/^PPid:[[:space:]]*//p' "/proc/$CHILD_PID/status")
        if [ "$CHILD_PARENT" = "$$" ]; then kill -TERM "$CHILD_PID" 2>/dev/null;wait "$CHILD_PID" 2>/dev/null;fi
      fi
      write_status interrupted stopped signal-received
      exit 130
    }
    trap cleanup EXIT
    trap interrupt_run INT TERM
    rm -f "$STATE/cancel"
    write_status running starting ''
    if [ ! -s "$MODDIR/probe.apk" ]; then write_status error stopped engine-missing;exit 1;fi
    /system/bin/app_process /system/bin local.xhs.dataprobe.RootProbe --workdir "$STATE" >"$STATE/run-output.txt" 2>"$STATE/probe-error.txt" &
    CHILD_PID=$!
    wait "$CHILD_PID"
    RESULT=$?
    CHILD_PID=''
    if [ "$RESULT" != "0" ]; then write_status error stopped process-failed-or-timeout;echo "Scan failed ($RESULT).";exit 1;fi
    if ! grep -q '"phase":"finished"' "$STATE/status.json"; then write_status error stopped report-not-persisted;exit 1;fi
    rm -f "$STATE/run-output.txt"
    echo 'Scan finished. Open the module WebUI to view or export the report.'
    ;;
  *) echo 'Unsupported operation.';exit 2 ;;
esac
