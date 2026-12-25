# Hchat · API 102

Hchat 是面向已解锁 Android 设备、LSPosed 和微信的功能扩展模块。`102` 分支基于 `my-only`，要求框架支持 **libxposed API 102**，默认作用域为微信（`com.tencent.mm`），不再提供旧版 Xposed 入口。

使用 `hookBefore`、`hookAfter` 和 `hookReplace` 的脚本可以继续使用这些接口。直接引用旧版 Xposed 类的脚本需要按[脚本 API 文档](docs/SCRIPT_PLUGIN_API.md)迁移。

## 模块热重载（实验性）

首次安装本版本后先重启微信。之后覆盖安装新版 Hchat 时，支持 API 102 自动热重载的框架可让符合条件的进程切换到新代码。**完整模式的主进程仍需重启。**

### 热重载管理

打开「娱乐 → 调试 → 热重载」，也可搜索「API 102」或从「实用 → 界面 → 入口设置」跳转。点击「热重载管理」进入模块端；调试模式下可从框架的模块设置进入。页面显示微信进程、已加载版本和更新状态，点击仍在运行旧版或上次未完成重载的进程可请求切换。

**框架切换成功不代表每项功能都已恢复。** 手动请求会尝试回传已安装、未开启和未恢复的功能；若旧版或框架没有回传，页面会明确提示。回到完整模式可查看主进程和小程序各最近五条本地切换记录。部分成功时先检查对应功能的定位缓存；接管失败时请重启微信。

### 完整模式下的即时开关与诊断

- 「去除朋友圈广告」「解除状态词长度限制」「跳过小程序视频广告」可在主进程直接开关，不必预约调试模式。重新加载朋友圈内容或打开状态编辑页可查看效果；运行中的小程序仍需单独重载或重启。
- 热重载页显示本次启动的功能初始化、安装和后台任务耗时、方法缓存统计及按功能分组的 Hook。选择「本进程性能采样」后，返回想测试的页面操作，再回来点「刷新统计」。采样默认关闭，重启后重置，不记录消息、SQL 和调用参数。
- 连续切换时会尝试观察更早一代的类加载器是否已被回收。尚未回收不等于内存泄漏。

支持远程配置的框架可分别允许主进程调试和小程序热重载，默认都允许。允许主进程调试不等于预约启动；关闭该权限后，已预约的下一次启动将回到完整模式。没有远程配置能力时仍按本地条件判断。修改权限不会立即切换正在运行的代码。

### 主进程调试模式

1. 在完整模式下同意协议，关闭「平板模式」和「屏蔽热更新」，提前开启要调试的功能，等待定位完成。
2. 打开「娱乐 → 调试 → 热重载 → 下次启动启用主进程热重载」，重启微信。调试期间主进程只加载下表中已开启的功能，设置入口、脚本和其他功能暂停。
3. 此时可连续覆盖安装新版 Hchat，在框架日志中搜索「主进程热重载完成」。**再次重启微信即恢复完整模式**，无需手动关掉开关。

| 主进程支持范围 | 功能 |
| --- | --- |
| 直接安装 | 去除朋友圈广告、解除状态词长度限制、跳过小程序视频广告 |
| 需要有效定位缓存 | 跳过全局小程序开屏广告、虚拟定位、禁止拍一拍、拦截正在输入上报、移除通话媒体限制、模拟相机扫码 |

缺少缓存时只跳过对应功能，日志 `[Hchat:MainReload]` 会列出未安装项。回到完整模式后可重新定位。

### 小程序进程

已初始化且空闲的 `:appbrand*` 进程独立接受热重载，无需开启主进程调试模式。支持跳过小程序视频广告，以及缓存命中时的兼容低版本小程序、虚拟定位和跳过全局小程序开屏广告的子进程部分。启动小程序脚本、调度开屏重试任务或进入平板模式、屏蔽热更新安装流程后，该进程需重启。

若宿主类加载器变化、回调仍在执行或配置存储尚未空闲，旧版本会拒绝重载。回调或存储繁忙时可稍后重试。若已开始切换但旧 Hook 清理失败，请重启微信。

## 给新贡献者

不熟悉 Android、Hook 或 GitHub 也可以从这份教程开始：

**[AI Coding 完整教程：Termux + Codex + DexClub MCP + Hchat](docs/AI_CODING_TUTORIAL.md)**

贡献流程、PR 规范和安全要求已合并到 **[AI Coding 完整教程](docs/AI_CODING_TUTORIAL.md)**。

## 目录速览

```text
app/src/main/java/h/Hchat/
├── hooks/api/       可复用的微信 API
├── hooks/items/     各个独立功能
├── hooks/core/      功能注册、Hook 注册和调度
├── dexkit/          DexKit 定位与缓存
├── event/           模块内部事件
├── ui/              设置页面和 Miuix UI
└── utils/           反射、日志和通用工具

app/src/main/java/bsh/       BeanShell 脚本引擎
app/src/main/jniLibs/        arm64-v8a native 库
app/libs/                    项目需要的本地 AAR
docs/                        功能、API、Agent 和开发文档
skills/                      Codex skill 源码
.github/workflows/           GitHub Actions 构建流程
server/plugin-market/        在线插件市场后端
```

## 快速开始

```sh
git clone --branch 102 --single-branch \
  https://github.com/ljh520134/Hchat-alt-entry.git
cd Hchat-alt-entry
git status --short --branch
```

开始改代码前先阅读：

1. `AGENTS.md`
2. `docs/AI_CODING_TUTORIAL.md`
3. `docs/FEATURE_FRAMEWORK.md`
4. `docs/WECHAT_APIS.md` 或 `docs/SCRIPT_PLUGIN_API.md`

## 构建

仓库当前使用 Gradle Wrapper 9.5.1、Android Gradle Plugin 9.1.0、JDK 17 编译源码，GitHub Actions 使用 JDK 21；当前 `compileSdk` 和 `targetSdk` 是 37，`minSdk` 是 27。

正式 Release 默认开启 R8 和资源压缩。新贡献者没有项目签名证书时，应先做编译检查或使用自己的测试签名；更换证书生成的 APK 不能保证覆盖安装维护者发布的版本。

构建命令、无 R8 测试、签名和 GitHub Actions 说明全部写在 [AI Coding 完整教程](docs/AI_CODING_TUTORIAL.md) 中。

## 脚本插件

脚本插件运行在微信的 `Hchat/脚本插件/` 目录中。完整公开接口见：

- `docs/SCRIPT_PLUGIN_API.md`
- `app/src/main/assets/script_plugin_agent_guide.md`

脚本插件默认不要自动启用；需要 Hook 微信混淆类时，必须先获得当前版本的逆向证据。

## 安全提醒

本项目会加载 Xposed Hook、脚本和部分 native 代码。只安装可信 APK、脚本和 `.so`；不要把微信聊天数据库、账号凭据、服务器密码、签名证书或 API key 发给 AI、贴到 Issue 或提交到 Git。
