# 小红书本地数据诊断 · KernelSU

手机端 KernelSU 模块，用于检查小红书互动缓存的数据来源。无需 ADB。数据库解析运行在用户态；本项目不是内核 LKM，不提供自动私信或规避平台检测的能力。

[GitHub 仓库](https://github.com/lqh2169176614-hub/xhs-kernelsu-data-probe) · [最新模块下载](https://github.com/lqh2169176614-hub/xhs-kernelsu-data-probe/releases/latest)

## 云更新

发布的模块包包含 KernelSU Manager 的 `updateJson` 地址。Manager 从 GitHub Releases 检查版本、显示更新并由用户确认安装。后续维护只需推送一个 `vMAJOR.MINOR.PATCH` 标签，GitHub Actions 会运行检查、构建 ZIP 和更新清单，并创建 Release。

当前工作区的 0.2.0 包没有更新地址，因此首次接入云更新需要从仓库首个 Release 手动安装一次 0.3.0。之后 Manager 可以按 `versionCode` 检查更新。仓库必须公开，才能让手机上的 Manager 无需 GitHub 登录读取更新清单和 ZIP。

## 本地构建与测试

环境：JDK 17、Android SDK `platforms;android-36`、`build-tools;36.0.0`、Python、Node.js。

```powershell
powershell -ExecutionPolicy Bypass -File android-data-probe/tests/run.ps1
node --test kernelsu-module/tests/model.test.mjs
python -m unittest discover -s kernelsu-module/tests -p test_build.py -v
powershell -ExecutionPolicy Bypass -File android-data-probe/build.ps1
python kernelsu-module/build.py --version v0.3.0 --repository lqh2169176614-hub/xhs-kernelsu-data-probe
```

ZIP、SHA256、`update.json` 与 `changelog.md` 输出到 `kernelsu-module/dist/`。GitHub Actions 在推送版本标签时自动构建，先将资产上传到草稿 Release，再公开，避免更新清单提前指向未上传的 ZIP。已公开的版本不覆盖重发。

## 读取范围

模块以只读方式读取机主空间的数据库/缓存结构，先复制到模块私有快照目录，再打开副本。它会保存表结构、有限范围的汇总计数及变化记录，不会读取用户记录字段值或聊天正文。扫描失败/不完整时不更新有效基线。

参见 [KernelSU 模块使用与隐私说明](kernelsu-module/README.md) 和 [发布流程](.github/workflows/release.yml)。
