# 修改聊天消息时间与复读引用消息实现总结

本文总结 Hchat 当前代码中两项功能的实现方式：

1. 长按本地消息后修改聊天消息时间。
2. 复读普通消息、语音消息，以及带引用的消息。

对应代码主要位于：

- `app/src/main/java/h/Hchat/hooks/items/editmsg/EditMessageFeature.kt`
- `app/src/main/java/h/Hchat/hooks/api/runtime/WeChatDatabaseApi.java`
- `app/src/main/java/h/Hchat/hooks/items/swipequote/SwipeQuoteFeature.kt`
- `app/src/main/java/h/Hchat/hooks/api/message/WeChatMessageApi.java`
- `app/src/main/java/h/Hchat/dexkit/DexFinder.java`

## 一、修改聊天消息时间

### 1. 功能入口与开关

功能属于「修改聊天记录」特性，功能 ID 为 `edit_message`。

设置保存在 `Hchat_edit_message_config`：

```text
edit_message_enable       修改聊天记录总开关
edit_message_time_enable  修改聊天消息时间开关
```

只有总开关和时间开关都打开，并且消息满足以下条件时，长按菜单才会出现 `修改时间[H]`：

- `msgId > 0`
- `talker` 非空
- 不是系统消息

实现位置：`EditMessageFeature.kt` 中的 `EditMessageRepository.isTimeEnabled()`、
`editableMessageTime()`、`isTimeEditable()`，以及 `EditMessageHooker.addEditMenu()`。

菜单项使用固定 ID `MENU_TIME_ID = 0x4843544D`。菜单创建时，Hook 会把
`WeChatMessage` 的 `msgId` 和当前原生消息对象绑定到菜单项；点击时可以直接
取得原生消息对象，不需要再次从界面反查。

### 2. 选择新时间

点击 `修改时间[H]` 后：

```text
handleEditClick()
  -> EditMessageRepository.editableMessageTime()
  -> VoiceForwardMiuixDialog.showDateTimeInput()
  -> 用户确认
  -> EditMessageRepository.updateMessageTime()
```

时间输入框提供年、月、日、时、分、秒六个数字字段：

- 初始值来自当前消息的 `createTime`
- 年份范围 1970..2038
- 月 1..12、日 1..31、时 0..23、分/秒 0..59
- 提交前解析为本地时区的毫秒时间戳
- 无效日期或时间不会触发确认

相关实现：`VoiceForwardMiuixDialog.kt` 的 `showDateTimeInput()` 和
`resolveDateTimeMillis()`。

### 3. 时间单位处理

不同微信版本的消息表 `createTime` 可能使用秒或毫秒。当前实现不再统一强制为秒，
而是**保持与原消息相同的单位**：

- `normalizeMillis()` 把界面传入的时间统一为毫秒
- 原消息 `createTime` 位于 `1 until 10_000_000_000` 时，写入值使用秒
- 否则写入值使用毫秒（微信 8.0.81 使用毫秒）

这样可避免把毫秒时间误写成秒，导致消息被归到 1970 年并从当前聊天中消失。
对应提交：`d497bcd 修复修改消息时间后时间跳到 1970 导致消息消失`。

### 4. 写入消息时间

写入采用「优先调用微信原生更新，失败后回退数据库」的策略。

#### 4.1 原生更新优先

`WeChatDatabaseApi.updateNativeMessageTime(msgId, createTimeValue, sourceMessage)`
的流程：

1. 优先使用调用方传入的原生消息对象；没有时按 `msgId` 查找。
2. 通过 `DexFinder.localMessageClass` 确认消息类型。
3. 反射查找消息时间字段：
   - 先找 `field_createTime`
   - 再找 `createTime`
4. 反射查找微信消息存储对象的原生更新方法：
   - 非静态方法
   - 返回 `int` / `Integer`
   - 第一个参数为 `long` / `Long`
   - 第二个参数可以接收当前原生消息对象
   - 不依赖混淆后的类名或方法名
5. 在原生消息对象上写入新时间，再调用原生更新方法。
6. 写入失败或抛异常时恢复旧时间字段，保证不留下半修改状态。

原生更新成功后，`notified = true`，通常不需要退出聊天即可刷新。

#### 4.2 数据库回退

原生更新不可用或失败时，回退到直接更新数据库：

```text
UPDATE <当前会话消息表> SET createTime=? WHERE msgId=?
```

表名由 `WeChatDatabaseApi.messageTableForTalker(talker)` 解析；拿不到时再尝试
通用 `message` 表。回退写入成功但无法确认原生通知时，
`requiresReload = true`，界面会提示用户退出并重新进入聊天后生效。

#### 4.3 会话列表时间同步

消息时间修改成功后还会调用 `syncConversationTime(talker)`：

1. 读取该会话最新一条消息。
2. 把最新消息时间规范化为毫秒。
3. 更新 `rconversation.conversationTime`。

微信 8.0.81 的 `rconversation.conversationTime` 使用毫秒；这里写毫秒，避免
会话列表时间错误或消息排序异常。

### 5. 修改时间流程小结

```text
长按消息
  -> 菜单注入“修改时间[H]”
  -> 绑定 msgId + 原生消息
  -> 日期时间输入框
  -> 保持原 createTime 单位，计算 rawValue
  -> 原生消息对象更新 + 原生存储 update()
      ├─ 成功：通知界面刷新
      └─ 失败：直接更新消息表 createTime，必要时提示重进聊天
  -> 同步 rconversation.conversationTime（毫秒）
```

## 二、复读引用消息

复读功能位于「左滑引用，右滑或长按菜单复读消息」特性中，功能 ID 为
`swipe_quote`。相关开关：

```text
swipe_quote_enable   左滑引用总开关
swipe_repeat_enable  右滑复读开关
repeat_menu_enable   长按菜单复读开关
```

复读触发入口有两个：

- 右滑消息：`TouchState` 达到右滑触发距离后调用 `repeatNativeMessage()`
- 长按菜单：注入 `复读[H]` 菜单项，点击后调用 `repeatNativeMessage()`

### 1. 统一入口与消息选择

`SwipeQuoteFeature.repeatNativeMessage(target)` 会先检查：

- 当前聊天 talker 必须与目标消息 talker 一致
- 先从消息存储读取 `WeChatMessage`
- 再从当前原生消息对象解析 `WeChatMessage`
- `chooseRepeatMessage()` 优先选择信息完整的消息对象；对于 AppMsg，如果存储对象
  缺少正文或原生对象更完整，会优先使用原生对象

不支持复读的消息在这里被直接拒绝：

```kotlin
private fun isUnsupportedRepeatMessage(message: WeChatMessage): Boolean {
    return message.isRedPacket() || message.isTransfer()
}
```

普通消息和语音消息继续走原有复读流程：

```text
普通消息
  -> WeChatRetransmitPayloadFactory.build(...)
  -> startQuickRetransmit()
  -> 微信原生 MsgRetransmitUI
  -> 通过 Retr_Msg_Type / Retr_Msg_Id / Retr_Msg_content 等参数发送

语音消息
  -> repeatVoiceSilentlyAsync()
  -> 后台解析语音路径和时长
  -> 主线程调用 voices.send(talker, path, duration)
```

### 2. 引用消息单独分支

判断一条消息是否为引用消息使用 `WeChatMessage.isQuote()`：

```text
appMsgType == 57
或正文包含 <refermsg>
或正文包含 <referfromusr>
或正文包含 <refermsgid>
```

命中后不再走普通的 `MsgRetransmitUI` 转发路径，而是直接进入：

```text
repeatNativeMessage()
  -> message.isQuote()
  -> repeatQuoteMessage(talker, message)
  -> WeChatMessageApi.sendQuote(talker, message, title)
  -> buildQuoteXml()
  -> sendXml() / sendRaw(type=49)
```

关键点是：**使用已经解析好的 `WeChatMessage` 对象发送引用，而不是重新按
`msgId` 查库并丢掉引用结构。**

对应提交：`4788c2b 修复复读引用消息丢失引用内容`。

### 3. 引用消息的标题和引用内容

`repeatQuoteMessage()` 先获取引用消息的外层文本作为新引用消息的 `title`：

1. `message.getQuoteMsg()?.title` 非空时使用它
2. 否则读取消息 XML 中的 `<title>`
3. 仍为空时使用消息正文作为兜底

`WeChatMessage.getQuoteMsg()` 会解析 XML 中的 `<refermsg>`，提取被引用消息的：

- 类型
- 服务端消息 ID（`svrid`）
- 发送者、显示名
- 被引用内容
- 原始消息来源（`msgsource`）
- 创建时间
- 被引用消息的原 talker 信息

然后 `WeChatMessageApi.buildQuoteXml(talker, source, title)` 构造新的
AppMsg XML，核心结构为：

```xml
<msg>
  <appmsg appid="" sdkver="0">
    <title>复读时使用的外层回复文本</title>
    <type>57</type>
    <refermsg>
      <type>被引用消息类型</type>
      <svrid>被引用消息服务端 ID</svrid>
      <fromusr>当前聊天 talker</fromusr>
      <chatusr>被引用消息发送者</chatusr>
      <displayname>引用显示名</displayname>
      <msgsource>引用消息来源</msgsource>
      <content>被引用内容</content>
      <createtime>被引用消息秒级时间</createtime>
    </refermsg>
  </appmsg>
  <fromusername>当前登录账号</fromusername>
  <scene>0</scene>
  <appinfo><version>1</version><appname></appname></appinfo>
  <commenturl></commenturl>
</msg>
```

其中 `safeQuote*()` 系列方法负责在 `source.isQuote()` 时从内层
`WeChatQuoteMsg` 取发送者、显示名、内容、`svrid`、创建时间、类型和 `msgsource`；
这样复读出来后仍是「引用原来那条被引用消息」，不会退化成只发一段普通文本。

### 4. 8.0.81 的 AppMsg 发送兼容

引用消息本质是 `type=57` 的 AppMsg，必须走微信 AppMsg 发送链路。微信 8.0.81
的 AppMsgLogic XML 发送入口增加了 14 参数重载，因此做了以下适配：

1. `DexFinder.resolveSendXmlApi()` 通过特征字符串
   `"summerbig sendAppMsg attachFilePath"` 定位发送方法。
2. `isSendXmlAppMsgMethod()` 接受 10、12、14 三种参数签名。
3. `parseAppMessage()` 用 AppMsg 的静态解析方法把 XML 解析成原生 AppMsg 对象。
4. `buildSendAppMsgArgs()` 按参数个数填充：
   - 10 参数：最后一个参数为 `0L`
   - 12 参数：第 10 个参数为 `MsgIdTalker`，后续补 `false`、`""`
   - 14 参数：在 12 参数基础上再补两个空字符串
5. `sendQuote()` 调用 `sendXml()` 前先主动刷新 `resolveSendXmlApi()`，避免之前缓存
   为空或旧版本签名导致引用发送失败。

对应提交：`e4a0728 修复引用复读在 8.0.81 上发送失败`。

### 5. 发送失败时的兜底策略

`WeChatMessageApi.sendQuote()` 的顺序是：

```text
构造带 refermsg 的完整 XML
  -> sendXml(talker, xml)
       -> 先尝试 AppMsgLogic 的 sendXmlAppMsgMethod
       -> 返回失败或抛异常时继续下一步
  -> sendRaw(talker, xml, 49)
       -> 走微信通用 sendmsg 请求发送原始 AppMsg XML
```

重要约束：

- 兜底仍然发送**完整的带 `refermsg` 的 XML**
- 不会降级发送不带引用的普通文本
- `repeatQuoteMessage()` 返回 `sendQuote()` 的真实结果
- `repeatNativeMessage()` 对引用消息直接返回结果，不会再继续走到普通消息转发

这就是「复读引用消息」能够保留引用内容的关键。

## 三、两条流程的差异

| 项目 | 修改消息时间 | 复读引用消息 |
| --- | --- | --- |
| 入口 | 长按消息 → `修改时间[H]` | 右滑 / 长按 `复读[H]` |
| 修改对象 | 原消息的 `createTime` | 新发送一条引用消息 |
| 数据写入 | 原生消息对象 + 消息表 `createTime` + `rconversation.conversationTime` | 构造 `<appmsg type=57>` 带 `<refermsg>` 的 XML |
| 主要 API | `WeChatDatabaseApi.updateNativeMessageTime()` | `WeChatMessageApi.sendQuote()` |
| 关键兼容 | 保留原消息秒/毫秒单位；原生更新失败回退数据库 | 8.0.81 AppMsgLogic 14 参数；AppMsgLogic 失败回退 `sendRaw(49)` |
| 失败行为 | 返回失败或提示重进聊天 | 返回失败，不降级为普通消息 |

## 四、相关提交

- `1069f64 修复链接解析数据库监听并增加消息时间修改`
- `d497bcd 修复修改消息时间后时间跳到 1970 导致消息消失`
- `4788c2b 修复复读引用消息丢失引用内容`
- `e4a0728 修复引用复读在 8.0.81 上发送失败`
