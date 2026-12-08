# 手机端本地数据诊断 v0.2.0

推荐使用 `kernelsu-module/dist/xhs-kernelsu-data-probe-v0.2.0.zip`，见 [模块说明](../kernelsu-module/README.md)。模块内含 WebUI，可查看扫描进度、取消任务、对比缓存变化及手动导出。

独立 `xhs-data-probe.apk` 也已更新：安装后在 KernelSU 为「小红书本机数据诊断」授予 Root，即可运行结构诊断并导出报告。独立 APK 使用自己的私有基线，不与模块共享状态。

本版本从私有临时快照读取数据库结构及候选表汇总计数，原数据库不交给 SQLite 打开。快照包含数据库缓存字节，运行结束后清理，不导出记录字段值。扫描不完整或失败时不更新有效基线。

此应用独立在手机运行，不需要 ADB、USB 调试、无障碍、OCR 或网络权限。它没有自动私信发送，也不能保证平台检测不到自动化；数据解析仍在用户态。

构建与验证：

```powershell
powershell -ExecutionPolicy Bypass -File android-data-probe/tests/run.ps1
powershell -ExecutionPolicy Bypass -File android-data-probe/build.ps1
```

需要 JDK、Android SDK build-tools 36.0.0 及 android-36。主机核心测试、APK 编译和签名校验已完成，手机实际运行仍待验证。
