#!/system/bin/sh

if [ "$KSU" != "true" ] && [ -z "$KSU_VER_CODE" ]; then
  abort "请通过 KernelSU 管理器安装此模块。"
fi

if [ "${API:-0}" -lt 26 ]; then
  abort "需要 Android 8.0 或更新版本。"
fi
case "${ARCH:-$(getprop ro.product.cpu.abi)}" in arm64|arm64-v8a) ;; *) abort "本版直接数据读取运行时需要 ARM64 手机。" ;; esac

if [ ! -s "$MODPATH/probe.apk" ]; then
  abort "诊断引擎缺失，请重新下载完整模块 ZIP。"
fi

# Carry only persisted data across upgrades; never copy old workers or runtime files.
PREVIOUS_STATE=/data/adb/modules/xhs_local_data_probe/state
if [ -d "$PREVIOUS_STATE" ] && [ "$PREVIOUS_STATE" != "$MODPATH/state" ]; then
  mkdir -p "$MODPATH/state"
  for DATA_FILE in note-config.json direct-config.json note-counter-state.json direct-state.json direct-view.json report.json baseline.json lan-key; do
    if [ -f "$PREVIOUS_STATE/$DATA_FILE" ]; then cp "$PREVIOUS_STATE/$DATA_FILE" "$MODPATH/state/$DATA_FILE" || abort "保留既有状态失败，请检查存储空间。";fi
  done
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/probe.sh" 0 0 0755
set_perm "$MODPATH/notes.sh" 0 0 0755
set_perm "$MODPATH/reader.sh" 0 0 0755
set_perm "$MODPATH/lan.sh" 0 0 0755
set_perm "$MODPATH/reader/frida-inject" 0 0 0755
if [ -d "$MODPATH/state" ]; then set_perm_recursive "$MODPATH/state" 0 0 0700 0600;fi
touch "$MODPATH/skip_mount"

ui_print "本模块通过 KernelSU 授权执行本地只读诊断。"
ui_print "安装完成后，打开模块 WebUI 扫描、取消和导出报告。"
ui_print "「执行 / Action」可直接完成一次扫描。"
ui_print "本地 Wi-Fi 电脑服务默认关闭，仅在 WebUI 手动开启。"
ui_print "不会自动启动扫描或发送私信。"
