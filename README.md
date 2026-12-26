<div align="center">

<img src="app/src/main/res/drawable/ic_launcher_round.webp" width="96" height="96" alt="Hchat Logo" />

# Hchat

**基于 LSPosed 的微信功能增强模块**

基于 **libxposed API 102** · **DexKit** 智能定位 · **Miuix Compose** 界面 · 内置脚本插件引擎

[![Android](https://img.shields.io/badge/Android-8.1%2B%20(API%2027%2B)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![ABI](https://img.shields.io/badge/ABI-arm64--v8a-blue)]()
[![API](https://img.shields.io/badge/libxposed-API%20102-6C5CE7)](https://github.com/libxposed/api)
[![Kotlin](https://img.shields.io/badge/Kotlin-Compose%20%2B%20Miuix-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![License](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

[核心亮点](#-核心亮点) · [功能一览](#-功能一览) · [安装与使用](#-安装与使用) · [分支说明](#-分支说明) · [脚本插件](#-脚本插件) · [开发与构建](#-开发与构建)

</div>

---

## ✨ 核心亮点

- **液态玻璃与界面定制**：采用 Miuix 设计语言，提供液态玻璃聊天气泡、长按菜单与标签分组栏，支持悬浮聊天顶栏/底栏、自定义底栏、圆角头像以及首页/消息文字颜色定制。
- **聊天与效率增强**：消息防撤回、朋友圈防撤回、滑动手势引用、快捷工具栏、快捷已读、聊天/标签分组、会话时间样式、语音转发保存与预览、自动勾选/查看原图等。
- **自动化与净化**：自动抢红包/收款/礼物、自动回复、定时任务、群发助手、消息自动转发、关键词通知、进退群与改名监控；去除朋友圈广告与小程序开屏/视频广告。
- **脚本插件生态**：内置 BeanShell 脚本引擎与 AI Agent 辅助开发，支持在微信内直接管理与热加载自定义扩展脚本。
- **现代 API 102 架构**：全面迁移至 `libxposed API 102`，原生 `Chain` 拦截与异常保护，搭配 `DexKit` 特征定位与本地缓存，默认支持主进程与小程序全量热重载（覆盖安装免重启微信）。

---

## 📦 功能一览

<details>
<summary><b>点击展开完整功能列表（按分类整理）</b></summary>

| 分类 | 功能 |
| --- | --- |
| **🎨 界面与外观** | 液态玻璃聊天气泡、液态玻璃长按菜单、悬浮聊天顶栏、悬浮聊天底栏、自定义底栏、标签分组、聊天分组、圆角头像、自定义头像、隐藏头像、首页文字颜色、消息文本颜色、会话时间样式、悬浮快捷菜单、隐藏长按菜单、群员头衔、实名尾字、输入框提示 |
| **💬 聊天增强** | 防撤回、多选撤回、滑动手势（左滑引用等）、快捷工具栏、快捷已读、删除键清引用、自动勾选原图、自动查看原图、移除转发限制、语音转发保存、语音消息预览、伪造语音时长、文本转语音、文字转语音播报、音频转换、保存表情、修改聊天记录、发送文本格式、指定骰子猜拳、QQ 点歌 |
| **🌐 朋友圈与视频号** | 去除朋友圈广告、朋友圈防撤回、朋友圈原图上传、朋友圈上传尾巴、朋友圈过滤、朋友圈关键词屏蔽、朋友圈底部详情、朋友圈自动点赞/评论/转发/刷新、朋友圈发布通知、朋友圈伪互动、快捷查看朋友圈、视频号媒体下载 |
| **⚡ 自动化与管理** | 自动抢红包、自动收款、自动抢礼物、自动回复、定时任务、群发助手、消息自动转发、关键词通知、进退群监控、改名监控、僵尸粉检测、群聊标签与快捷设置、快捷设置备注和标签、资料页显示 ID、微信强保活、快捷终止 |
| **🛡️ 净化与系统** | 跳过全局小程序开屏广告、跳过小程序视频广告、兼容低版本小程序、屏蔽消息、屏蔽艾特所有人、禁止拍一拍、拦截正在输入上报、移除通话媒体限制、屏蔽通话铃声、屏蔽热更新、平板模式、解除状态词长度限制、虚拟定位、模拟相机扫码、伪造零钱、自定义通知 |
| **🧩 扩展与工具** | BeanShell 脚本插件与插件 Agent、Protobuf 抓包/发包、异常崩溃日志捕获 |

</details>

---

## 🚀 安装与使用

### 环境要求

- **系统**：Android 8.1+（`minSdk 27`），仅支持 **64 位（`arm64-v8a`）** 微信进程
- **框架**：支持 **libxposed API 102** 的 Xposed 框架（如对应版本的 LSPosed）
- **目标应用**：微信（`com.tencent.mm` 及同前缀分身）

### 使用步骤

1. 下载并安装最新版 Hchat Release APK。
2. 打开 LSPosed 管理器，启用 **Hchat** 模块并勾选作用域 **微信（`com.tencent.mm`）**。
3. **首次安装**后强行停止并重新打开微信。
4. 进入微信 **「我 → 设置 → Hchat」**，或在首页右上角 **「+」菜单** 中打开模块设置。
5. 后续覆盖安装新版 Hchat 时，默认自动触发全量热重载，无需手动开关或重启微信。

---

## 🌿 分支说明

| 分支 | 说明 | Xposed API |
| --- | --- | --- |
| `102` | 基于 `my-only` 迁移至 `libxposed API 102`，支持免重启热重载 | libxposed API 102 |
| `my-only` | 个人精简分支（移除公众号广告、链接解析、表情上限、旧版输入框等项） | 传统 API 82 |
| `main` | 默认主分支，完整功能版本 | 传统 API 82 |

---

## 🧩 脚本插件

Hchat 内置 BeanShell 脚本运行时，脚本存放于微信数据目录下的 `Hchat/脚本插件/`。

- 使用 `hookBefore`、`hookAfter`、`hookReplace` 等封装接口的脚本可直接兼容 API 102。
- 直接引用旧版 `de.robv.android.xposed.*` 类的脚本需按新版接口迁移。
- 完整脚本开发文档：
  - [脚本插件 API 文档](docs/SCRIPT_PLUGIN_API.md)
  - [脚本 Agent 开发指南](app/src/main/assets/script_plugin_agent_guide.md)

---

## 🛠️ 开发与构建

### 环境依赖

- **JDK**：21
- **Gradle**：9.7.1（Wrapper 已内置）
- **Android SDK**：`compileSdk 37` / `targetSdk 37` / `minSdk 27`

### 克隆与编译

```bash
git clone --branch 102 --single-branch https://github.com/Hchat-dev/Hchat.git
cd Hchat

# 编译 Debug / Release
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

> 正式 Release 默认启用 R8 代码混淆与资源压缩。自行构建测试时请配置本地签名环境变量，不同签名的安装包无法直接覆盖维护者发布的版本。

### 项目结构

```text
Hchat/
├── app/src/main/java/h/Hchat/
│   ├── ModuleEntry.java       # libxposed API 102 模块入口与热重载调度
│   ├── hooks/core/            # HookRegistry、功能调度与实时开关基类
│   ├── hooks/api/             # 可复用的微信底层 API 封装
│   ├── hooks/items/           # 各独立功能模块
│   ├── dexkit/                # DexKit 特征定位与本地方法缓存
│   ├── ui/                    # Miuix Compose 设置界面
│   ├── reload/                # 模块端 API 102 控制台与反馈
│   └── utils/                 # 反射、日志与通用工具
├── app/src/main/resources/META-INF/xposed/   # API 102 模块元数据
├── app/src/main/jniLibs/arm64-v8a/           # Native 依赖库
├── docs/                                     # 架构、API 与开发文档
└── scripts/                                  # 生命周期与 Hook 回归测试
```

### 开发文档

| 文档 | 内容 |
| --- | --- |
| [AI Coding 完整教程](docs/AI_CODING_TUTORIAL.md) | 零基础上手 Termux + Codex + DexClub MCP 参与开发与 PR 规范 |
| [功能框架说明](docs/FEATURE_FRAMEWORK.md) | 功能生命周期、注册机制与开发约束 |
| [微信 API 文档](docs/WECHAT_APIS.md) | 内部可复用微信能力与事件接口 |
| [脚本插件 API](docs/SCRIPT_PLUGIN_API.md) | BeanShell 脚本可用接口与示例 |

---

## ⚠️ 安全提示与开源协议

- 本项目仅供学习交流与技术研究，请遵守当地法律法规与软件使用规范。
- 模块会加载 Xposed Hook、本地脚本及 Native 库，请**仅安装可信来源的 APK 与脚本**，切勿将聊天数据库、账号凭据、签名证书或 API Key 提交到 Git 或公开分享。
- 本项目基于 [MIT License](LICENSE) 开源。
