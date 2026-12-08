#!/system/bin/sh

if [ "$KSU" != "true" ] && [ -z "$KSU_VER_CODE" ]; then
  abort "请通过 KernelSU 管理器安装此模块。"
fi

if [ "${API:-0}" -lt 26 ]; then
  abort "需要 Android 8.0 或更新版本。"
fi

if [ ! -s "$MODPATH/probe.apk" ]; then
  abort "诊断引擎缺失，请重新下载完整模块 ZIP。"
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/probe.sh" 0 0 0755
set_perm "$MODPATH/notes.sh" 0 0 0755
touch "$MODPATH/skip_mount"

ui_print "本模块通过 KernelSU 授权执行本地只读诊断。"
ui_print "安装完成后，打开模块 WebUI 扫描、取消和导出报告。"
ui_print "「执行 / Action」可直接完成一次扫描。"
ui_print "不会自动启动扫描或发送私信。"
