# 小红书本地数据诊断 · KernelSU

手机端 KernelSU 模块，可从 App 原有数据服务自动读取固定笔记或账号全部笔记的点赞/收藏互动，并解析互动者的公开小红书号、昵称及内部用户 ID。当前适配小红书 9.57 / ARM64。运行无需 ADB，数据读取在 App 进程用户态；本项目不是新 LKM，当前没有自动私信，也不保证规避平台检测。

[GitHub 仓库](https://github.com/lqh2169176614-hub/xhs-kernelsu-data-probe) · [最新模块下载](https://github.com/lqh2169176614-hub/xhs-kernelsu-data-probe/releases/latest)

## 云更新

发布的模块包包含 KernelSU Manager 的 `updateJson` 地址。Manager 从 GitHub Releases 检查版本、显示更新并由用户确认安装。后续维护只需推送一个 `vMAJOR.MINOR.PATCH` 标签，GitHub Actions 会运行检查、构建 ZIP 和更新清单，并创建 Release。

v0.5.0 修复了默认打包时可能丢失 `updateJson` 的问题。旧包若没有更新地址或手机无法访问 GitHub，不会发现新版；请下载最新 Release 的模块 ZIP，在 KernelSU「从本地安装」覆盖，按提示重启。新版 WebUI 显示实际已安装版本、等待重启的版本与更新地址。v0.5.1 将联网检查改为后台手动触发，避免启动时等待；管理器安装仍需用户操作。仓库必须公开。

v0.5.1 修复 WebUI 打开及选帖时的等待路径：按钮先初始化，笔记与身份操作放到后台，报告点击后分页加载。结构扫描和完整导出仍不设数量上限。旧页面卡住时，直接在 KernelSU 管理器覆盖安装新版 ZIP，不必打开旧 WebUI。

## 电脑端手机控制台

运行项目目录中的 `启动手机控制台.bat`，浏览器会打开「手机控制台」。电脑无需 USB 或 ADB；让手机和电脑连接同一个 Wi‑Fi，在手机 KernelSU 模块 WebUI 开启「本地 Wi‑Fi」，把手机显示的局域网 IPv4 地址和配对密钥填进电脑页面即可同步状态。首次使用时，先在手机模块 WebUI 选择目标笔记并建立配置，再回电脑控制台点击「开始自动读取」。

独立桌面软件源码和用法位于 [`desktop-console/`](desktop-console/README.md)，只依赖 Python 标准库与系统浏览器。

电脑只负责连接期间查看和控制。确认「自动读取中」后，可以关闭电脑控制台或关掉电脑 Wi‑Fi；采集进程和互动记录都保存在手机上，继续运行不依赖电脑。小红书主 App 若退出、被系统冻结或断网，读取会暂停或延迟。

Wi‑Fi 断开时，电脑页面会显示此浏览器保存的上次同步快照，并标明同步时间；下次连接会刷新手机最新状态和记录。电脑副本只保留手机 WebUI 最近 50 条显示记录，可下载或清除；手机上的完整互动历史不受影响。手机服务默认关闭，只接受同一私网网段并使用 AES‑GCM 加密；当前版本不走云端。之后若要跨网络查看，需要另行搭建服务器中转。读取范围有「固定笔记 / 全部笔记」两种，轮询最低 10 秒；全部模式会遍历服务返回的所有分页后再开始下一轮，首轮历史基线、接口耗时和 App 冻结会降低刷新速度，不承诺硬实时。

数据库结构扫描已取消 400 文件、24 数据库、目录条目、表/字段数、计数截断、累计快照量与固定时长停止条件；它会处理当前范围内所有可读源文件。支持手动取消；真实读取失败、磁盘不足、源文件持续变化仍会明确显示，不更新完整基线。独立的互动候选 JSON 查找仍保留其现有范围与限制，未在本版扩展。

## 本地构建与测试

环境：JDK 17、Android SDK `platforms;android-36`、`build-tools;36.0.0`、Python、Node.js。

```powershell
powershell -ExecutionPolicy Bypass -File android-data-probe/tests/run.ps1
node --experimental-vm-modules --test kernelsu-module/tests/model.test.mjs kernelsu-module/tests/webui.test.mjs kernelsu-module/tests/reader.test.mjs
python -m unittest discover -s kernelsu-module/tests -p test_build.py -v
python -m unittest discover -s desktop-console/tests -v
powershell -ExecutionPolicy Bypass -File android-data-probe/build.ps1
python kernelsu-module/build.py --version v0.8.0
```

ZIP、SHA256、`update.json` 与 `changelog.md` 输出到 `kernelsu-module/dist/`。GitHub Actions 在推送版本标签时自动构建，先将资产上传到草稿 Release，再公开，避免更新清单提前指向未上传的 ZIP。已公开的版本不覆盖重发。

## 读取范围

v0.6.0 的「自动识别点赞与收藏者」在手机内通过 KernelSU Root 与官方 Frida 注入运行时调用当前账号 App 的只读互动服务，再按返回的内部用户 ID 查询公开用户资料。只保存事件 ID、笔记 ID、动作、公开账号标识和昵称等白名单字段，不提取登录凭证或聊天正文。第一次完整读取建立历史基线，后续稳定事件 ID 自动去重。主 App 需保持运行；它退出、被冻结或网络不可用时不能保证实时读取。此功能不触发私信。

原有数据库扫描以只读方式读取机主空间的数据库/缓存结构，先复制到模块私有快照目录，再打开副本。它保存表结构、有限范围的汇总计数及变化记录，不提取数据库记录字段值或聊天正文。扫描失败/不完整时不更新有效基线。

v0.4.0 的笔记采样独立读取作者的 `cache/profile/public_posts` JSON，只提取作者 ID、笔记 ID、标题和点赞/收藏计数；不用消息或通知作为触发源。当前缓存没有互动用户身份，因此计数变化不会触发私信。缓存未同步时不会主动获得新数据。

v0.4.1 增加「查找互动 ID」：在选中笔记后，直接检查主账号普通 JSON 缓存，输出明确关联用户、笔记和动作的候选 ID 与字段来源。它排除消息和通知路径，不解密或注入应用。尚未取得真实缓存中经过验证的点赞者/收藏者 ID；候选固定标记为未验证，不能作为自动私信收件人。报告可能包含候选用户 ID，仅在手机本地保存并由用户手动导出。

v0.4.2 支持填写已知公开小红书号，从同一缓存对象的 `red_id` 与内部用户 ID 核对账号对应关系。账号对应候选和互动候选分开展示，找到账号不等于验证点赞/收藏。输入的小红书号会保存在本地查找报告中，不上传。

参见 [KernelSU 模块使用与隐私说明](kernelsu-module/README.md) 和 [发布流程](.github/workflows/release.yml)。
