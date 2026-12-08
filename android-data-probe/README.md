# 手机端本地数据诊断 v0.4.2

推荐使用最新 GitHub Release，见 [模块说明](../kernelsu-module/README.md)。模块内含 WebUI，可查看扫描进度、取消任务、对比缓存变化及手动导出。已安装 v0.3.0 可以通过 KernelSU Manager 更新。

独立 `xhs-data-probe.apk` 也已更新：安装后在 KernelSU 为「小红书本机数据诊断」授予 Root，即可运行结构诊断并导出报告。独立 APK 使用自己的私有基线，不与模块共享状态。

本版本从私有临时快照读取数据库结构及候选表汇总计数，原数据库不交给 SQLite 打开。快照包含数据库缓存字节，运行结束后清理，不导出记录字段值。扫描不完整或失败时不更新有效基线。

v0.4.1 在引擎内加入普通 JSON 缓存的互动用户候选查找，仅从 KernelSU 模块 WebUI 的「查找互动 ID」使用；独立 APK 页面仍只提供原有结构诊断。候选未经过真实互动验证，不具备私信发送能力。

v0.4.2 加入已知公开小红书号的本地对应核对：通过同一缓存对象的 `red_id` 和内部用户 ID 提取账号候选关系。号码不能当作内部 ID，账号关系不能当作点赞或收藏记录；该入口同样只在模块 WebUI 提供。

此应用独立在手机运行，不需要 ADB、USB 调试、无障碍、OCR 或网络权限。它没有自动私信发送，也不能保证平台检测不到自动化；数据解析仍在用户态。

构建与验证：

```powershell
powershell -ExecutionPolicy Bypass -File android-data-probe/tests/run.ps1
powershell -ExecutionPolicy Bypass -File android-data-probe/build.ps1
```

需要 JDK、Android SDK build-tools 36.0.0 及 android-36。主机核心测试、APK 编译和签名校验已完成，扫描引擎已在 Android 16 真机执行；具体互动解码和私信发送尚未实现。
