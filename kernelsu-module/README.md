# KernelSU 本地数据诊断 v0.3.1

此模块借助 KernelSU 的内核授权在手机上运行，通过私有数据库快照检查本地互动缓存。无需 ADB、电脑常驻或界面识别。它是 KernelSU 授权模块，数据库解析仍在用户态，尚不是新编写的 LKM 或自动私信成品。

仓库需公开，才能让 KernelSU Manager 不登录 GitHub 直接读取更新清单和 ZIP。当前已安装的 v0.2.0 不含更新地址，首次切换云更新需从首个 Release 手动安装一次 v0.3.0；之后 Manager 才能自动发现新版本。

## KernelSU Manager 云更新

Release 构建时，`build.py --repository OWNER/REPO` 把以下地址写入发布 ZIP 的 `module.prop`：

```text
https://github.com/lqh2169176614-hub/xhs-kernelsu-data-probe/releases/latest/download/update.json
```

清单的 `version`、单调递增 `versionCode`、版本化 `zipUrl` 与更新说明 URL `changelog` 用于 KernelSU Manager 检查更新。GitHub Actions 会在推送语义化版本标签（例如 `v0.3.0`）时构建模块，先上传 ZIP、`update.json`、`changelog.md` 和 SHA256 到草稿 Release，全部完成后再公开。

已公开版本不覆盖重发，修复需要新的版本标签。较旧的版本标签不会覆盖当前 Latest 指向。清单中的 SHA256 供独立核对下载内容使用，不假定所有 KernelSU Manager 版本都会校验这个附加字段。

安装带有 `updateJson` 的模块后，在 KernelSU Manager 的模块页检查更新并由用户点击安装。管理器不会在设备上静默安装更新。

## v0.3.1 真机诊断修复

- 排除下载的应用资源包，仅扫描数据库和选定的业务 MMKV，避免资源文件提前耗尽 400 个文件上限。
- 优先检查消息相关文件，补齐没有 `.db` 扩展名的 `msgDB` 和未解码的消息库。
- 非 SQLite 文件仅检查格式及文件/WAL 元数据，明确标记尚不能解码为互动事件，文件变化不会被当作点赞或收藏。
- 报告显式输出互动读取和私信发送尚未就绪。当前不包含自动私信。

本版引擎已在 Android 16 真机执行，扫描在配置范围内完成，且报告了非 SQLite 消息库。发现缓存不代表已获得可用的发送接口。

## 安装使用

1. 将 `dist/xhs-kernelsu-data-probe-v0.3.1.zip` 复制到手机或从 GitHub Release 下载，在 KernelSU → 模块 → 本地安装；已安装 v0.3.0 可在管理器检查云更新。
2. 按管理器提示完成安装/重启，解锁手机后打开本模块 WebUI。
3. 点击「开始扫描」。第一次完整扫描建立有效基线。
4. 让测试笔记产生一条新的点赞或收藏，并由小红书同步到手机，然后再次扫描。
5. 查看「与有效基线对比」和候选表汇总计数，点击「导出报告」保存到 Download。

管理器的「执行 / Action」按钮可完成一次前台扫描；WebUI 提供进度、取消和手动导出。扫描不会随开机自动启动。普通浏览器不能操作 Root 接口。

## v0.2.0 完善内容

- 原数据库只用文件 I/O 读取，复制主库及 WAL 到模块私有临时目录；SQLite 只打开临时快照。
- 复制前后检查大小、时间和首尾样本，持续变化的库会跳过。快照属于尽力获取，不保证与小红书多库事务同时一致。
- 复制有字节上限，避免 WAL 持续增长导致无限复制。成功、失败和正常取消都会清理临时快照；意外终止的残留在下次运行时清理。
- 每次扫描最多 400 个文件、24 个 SQLite 数据库、128 MB 临时复制总量；单个快照最多 64 MB。
- 每库最多 60 张表、每表最多 80 个字段，候选表只读取汇总计数并在 10,000 条截断，不提取记录字段值。
- 对比新增/消失数据库、表结构、缓存文件元数据及候选表汇总计数变化。
- 取消、扫描不完整、超时或错误不更新有效基线，不把缺失结果误判成数据删除。
- 通过固定操作白名单调用 KernelSU 官方 WebUI 桥，缓存里的名称只作文本显示，不参与 Root 命令。
- 报告原子保存，运行锁带进程检查与过期恢复，导出由用户手动触发。

## 读取与保存范围

只检查机主空间 `com.xingin.xhs` 的 `databases/`、`files/` 下有限深度的文件，以及公开可读的内核版本/配置。临时快照可能包含源缓存的完整字节，保存在模块私有目录并在结束后删除；它不会被导出。导出的 JSON 仅包含结构、文件元数据、汇总计数和错误信息。

模块目录下：

- `state/report.json`：最近一次扫描结果，包括不完整/取消结果。
- `state/baseline.json`：最近一次完整扫描的有效基线。
- `state/status.json`：进度及完成状态。
- `state/probe-error.txt`：引擎错误输出。
- `state/snapshots/`：运行中的私有快照目录。

不会读取其他应用的记录，不处理加密缓存，不更改 SELinux、系统调用、boot 镜像或内核签名策略。内核授权并不意味着平台检测不到自动化。

## 当前尚未完成的部分

缓存变化不等于已识别某个用户的点赞/收藏。目前仍需真实报告确认互动类型、用户 ID、笔记 ID、时间字段及同步完整性；私信发送需要另外确认可用的授权能力。当前没有自动发送。

真正的新 LKM 需要匹配内核源码、配置、工具链及签名条件。报告仅收集这些兼容信息，不会加载新 LKM。

## 构建、测试与发布

```powershell
powershell -ExecutionPolicy Bypass -File android-data-probe/tests/run.ps1
node --test kernelsu-module/tests/model.test.mjs
powershell -ExecutionPolicy Bypass -File android-data-probe/build.ps1
python kernelsu-module/build.py
```

生成包含 GitHub 云更新地址的 Release ZIP：

```powershell
python kernelsu-module/build.py --version v0.3.1 --repository lqh2169176614-hub/xhs-kernelsu-data-probe
```

GitHub Actions 在推送 `vMAJOR.MINOR.PATCH` 标签时运行测试、构建 APK 与 ZIP，并发布 ZIP、`update.json` 和 SHA256。新版本先递增语义化版本，再对对应代码提交打标签并推送。

已通过 34 项核心检查、3 项 WebUI 模型测试、发布清单测试、APK 编译/签名校验及 ZIP 内容完整性检查。快照扫描引擎已在 Android 16 真机执行。用户级互动解码和私信发送尚未实现，WebUI/安装/取消的完整设备回归仍待验证。

主机测试使用 Maven Central 的 `org.json:json:20240303`，首次运行按固定 SHA256 下载，仅用于测试，不打进 APK。模块本地打包 KernelSU 官方 `kernelsu@3.3.0` WebUI 库及 Apache 2.0 许可副本，无 CDN。

模块布局依据 [KernelSU 官方模块指南](https://kernelsu.org/guide/module.html)。
