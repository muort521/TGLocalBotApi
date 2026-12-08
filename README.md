# Local Bot API（本地 Bot API · TDLib 2 GB 版）

一个可以直接装在 Android 手机上的「本机 Bot API 服务 + 工作目录自动发送器」。应用通过 **TDLib MTProto 直连 Telegram**，`api_id` / `api_hash` 和 Bot token 真正参与登录，不再受官方云 Bot API 的 50 MB 上传限制。视频、文档和音频单文件最大 **2 GB**。

## 它解决什么问题

不用在手机或电脑上跑 Python / Node 脚本，也不用 Termux 部署官方 `telegram-bot-api`：

1. 在设置页配好 `api_id`、`api_hash`、Bot token、Chat ID、Thread ID、代理。
2. 在主界面选一个手机上的工作目录（SAF 授权，重启后仍有效）。
3. 把要发的文件丢进工作目录，文案写在 `message.md`。
4. 点「发送到 Telegram」，或者 `POST /local/send` 让脚本触发。
5. 单文件直接发；多文件自动组成 `sendMediaGroup` 语义的媒体组；`message.md` 的文案作为 caption 挂在**最后一条媒体消息的最后一个文件**上。

## 重要边界（请先读）

- 这是 **TDLib MTProto 直连**，不是把官方 C++ `telegram-bot-api` 服务端二进制塞进 APK。它实现了本地 HTTP 的常用 Bot API 子集（`getMe`、`sendMessage`、各 `sendXxx`、`sendMediaGroup`、`/local/send`），不是官方本地服务端的全部方法。
- 单文件上限由 Telegram 服务端决定：**视频 / 文档 / 音频 2 GB**；**照片 10 MB**，超过 10 MB 时应用会自动改按 document 发送，不会直接失败。
- 只打包 **arm64-v8a**（TDLib 原生库较大，这样做是为了控制 APK 体积）。32 位设备不支持。
- TDLib 会在应用私有目录保存数据库和上传暂存文件；发送大文件时需要预留接近文件大小的临时空间。从 SAF 目录选择的大文件会先复制到暂存区，应用内 `BotInbox` 文件则尽量直接引用，避免重复复制。
- 第一次登录会把授权信息写入 TDLib 数据库；更换 `api_id`、`api_hash` 或 Bot token 时，应用会自动清空旧数据库重新登录。

## 功能

- 设置页：`api_id`、`api_hash`、`bot_token`、`chat_id`、`thread_id`、HTTP / SOCKS5 代理、监听端口、局域网开关、本地访问密钥、工作目录文案文件名、静默发送、保护内容、发送后归档、开机自启。
- 主界面只保留日常操作：
  - 启动 / 停止 / 重启服务，状态点、当前状态、本地 API 地址、复制地址。
  - 发送模式：**发送目录文件** / **只发消息**。
  - 工作目录选择、应用内收件箱、刷新。
  - 会话式预览：Bot 头像 + 气泡；目录模式显示当前目录全部文件、大小和类型，文本模式显示 `message.md` 全文。
  - 文案解析模式下拉：纯文本 / HTML / MarkdownV2。
  - 发送按钮，以及 2 GB / 照片 10 MB 提示。
- 设置页独立分区：Telegram 凭据、网络 / 代理、本地服务、工作目录文案、发送选项；保存后若服务运行会自动重启。
- 本地 HTTP 服务（默认 `127.0.0.1:8081`，可改端口 / 开局域网）：
  - `GET /health`：状态，包含 `mode=tdlib-mtproto` 和 `tdlibReady`。
  - `GET|POST /bot<token>/getMe`。
  - `POST /bot<token>/sendMessage`。
  - `POST /bot<token>/sendPhoto|sendDocument|sendVideo|sendAudio|sendVoice|sendVideoNote|sendAnimation`。
  - `POST /bot<token>/sendMediaGroup`。
  - `POST /local/send`：触发「发送工作目录」。
- 相册规则：2–10 个文件一册；超过 10 个自动分册；如果最后一册只剩 1 个，会从上一册挪 1 个过来，保证每册至少 2 个。caption 只挂在最后一条媒体消息的最后一个文件。
- 类型分组：照片和视频可以混在同一个相册；文档、音频按 Telegram 限制各自成组；语音、视频留言和 GIF 动画不放进相册，逐个发送。混合目录会自动拆成多条媒体消息，而不是让 Telegram 拒绝整组。
- 发送成功后可把文件归档到 `sent/`（默认开启）；`message.md` 在全部成功后一起归档。
- 只有 `message.md` 没有文件时，把文案作为普通文本消息发送（上限 4096 字符）。
- 前台 `specialUse` 服务（Android 13 及以下回退 `dataSync`）+ 通知栏进度 / 停止 / 立即发送；日志底部面板。
- 中英文 UI；深浅色跟随系统（Material 3 动态取色）。

## 构建

要求：JDK 17 或 21（AGP 8.7.3 + Gradle 8.9），Android SDK **API 37**（Android 17），Build Tools 37.0.0，Gradle 8.9，AGP 8.7.3。当前工程使用：

```properties
compileSdk = 37
targetSdk = 37
minSdk = 26
abiFilters += "arm64-v8a"
```

### Windows 11 本机构建（当前环境）

本机已配置：

- JDK 21：`E:\home\jdk-21.0.12.1`
- Android SDK：`E:\home\SDK`
- `local.properties`：`sdk.dir=E:/home/SDK`
- `gradle.properties`：`org.gradle.java.home=E:/home/jdk-21.0.12.1`（Android Studio 自带 JBR 25 不适合 Gradle 8.9）
- SDK 平台：`E:\home\SDK\platforms\android-37`（由 `android-37.0` 复制并修正元数据，AGP 8.7.3 才能识别 `compileSdk = 37`）

手动构建（仓库内通用）：

```powershell
cd E:\AI\3\LocalBotApi
$env:JAVA_HOME = 'E:\home\jdk-21.0.12.1'
$env:ANDROID_HOME = 'E:\home\SDK'
$env:ANDROID_SDK_ROOT = 'E:\home\SDK'
.\gradlew.bat assembleRelease --no-daemon
# 产物：app\build\outputs\apk\release\app-release.apk
```

当前机器上另有 `scripts/build-windows.ps1` 一键脚本，会自动检查 JDK/SDK、补齐 `android-37` 平台别名、写入 `local.properties` 后调用 `gradlew.bat`；该目录按本项目规则不纳入 Git。

Release 使用 `localbotapi-release.jks` 正式签名，配置在 `keystore.properties`。这两个文件已放在当前 Windows 项目根目录，构建时会自动读取；`keystore.properties`、`*.jks` 和签名说明已加入 `.gitignore`，不要提交到公开仓库。若在其他机器构建且缺少这两个文件，工程会回退到 Android debug 签名；可按 `keystore.properties.example` 配置正式签名。

## 使用步骤

1. **创建 bot**：找 @BotFather 发 `/newbot`，拿到 `123456789:AAH...` 形式的 token。
2. **拿 api_id / api_hash**：到 `my.telegram.org` 创建应用，得到这两个值；TDLib 登录必须填写。
3. **拿 chat_id**：
   - 私聊：先给 bot 发一条消息，通过 `getUpdates` 或第三方工具取 `message.chat.id`。
   - 群 / 频道：把 bot 拉进群并设为管理员；超级群 ID 形如 `-100xxxxxxxxxx`，也可以直接填 `@channelusername`。
4. **thread_id**：只有论坛话题（Forum topic）才需要。打开话题链接，形如 `.../100xxxx/200yyyy`，`200yyyy` 或话题消息的 `message_thread_id` 填进去；普通会话留空。
5. **工作目录**：在主界面点「选择目录」，选 `Download/BotInbox` 之类任意文件夹；授予持久化读写权限。也可以直接用应用内 `BotInbox`（`Android/data/com.muort.localbotapi/files/BotInbox`）。
6. **代理**：大陆网络直连 Telegram 不通时，在设置页「网络」里配 HTTP 或 SOCKS5 代理（例如本机 Clash 的 `127.0.0.1:7890`）。TDLib 的代理在登录前生效。
7. **启动**：点「启动服务」；通知栏出现常驻通知。TDLib 授权成功后状态变为「运行中」。
8. **发送**：点「发送到 Telegram」，或 `curl -X POST http://127.0.0.1:8081/local/send`。

## 工作目录与 message.md 规则

- 文件名自然排序（`1.jpg`, `2.jpg`, `10.jpg`），忽略隐藏文件、`message.md`、`sent/` 子目录。
- `message.md` 默认作为整批文案；也可以在设置页改「文案文件名」。
- 扩展名分类：`jpg/jpeg/png` → photo，`mp4/mov/m4v` → video，`mp3/m4a/aac` → audio，`ogg/opus/oga` → voice，`gif` → animation，其余 → document。
- 多文件走媒体组，caption 只设置在**最后一条媒体消息的最后一个**文件；单文件走对应的 `sendXxx` 方法，caption 同样使用 `message.md`。
- 照片 / 视频为一组，文档为一组，音频为一组；语音、视频留言和动画逐个发送，不同类型不会硬塞进同一个相册（Telegram 会报错）。
- 照片超过 10 MB 会自动映射为 document 发送；相册中如果同时有超大照片和普通照片，会拆成不同类型批次。
- 文案超过 1024 字符会截断（媒体 caption 限制）；纯文本消息超过 4096 字符会截断，并在日志里提示。
- `moveAfterSend = true` 时，每成功发送一册就归档该册文件；全部成功后再归档 `message.md`。中途失败时，未发送的文件和文案会留在工作目录，修好后再次点发送即可。

## 本地 API 示例

```bash
# 健康检查
curl -s http://127.0.0.1:8081/health

# 验证 token（路径里的 token 必须和配置里的一致）
curl -s "http://127.0.0.1:8081/bot<TOKEN>/getMe"

# 触发工作目录发送（本机访问无需密钥）
curl -s -X POST http://127.0.0.1:8081/local/send

# 发文本
curl -s -X POST "http://127.0.0.1:8081/bot<TOKEN>/sendMessage" \
  -d "chat_id=<CHAT_ID>" \
  -d "text=hello"

# 发单张图片（multipart 上传，照片上限 10 MB）
curl -s -X POST "http://127.0.0.1:8081/bot<TOKEN>/sendPhoto" \
  -F "chat_id=<CHAT_ID>" \
  -F "photo=@/sdcard/DCIM/Camera/a.jpg"

# 直接引用工作目录里的文件，不用上传
curl -s -X POST "http://127.0.0.1:8081/bot<TOKEN>/sendDocument" \
  -F "chat_id=<CHAT_ID>" \
  -F "document=workdir:report.pdf" \
  -F "caption=report"

# 相册：media 数组里用 attach://file0 引用 multipart
curl -s -X POST "http://127.0.0.1:8081/bot<TOKEN>/sendMediaGroup" \
  -F "chat_id=<CHAT_ID>" \
  -F 'media=[{"type":"photo","media":"attach://file0"},{"type":"photo","media":"attach://file1","caption":"last caption"}]' \
  -F "file0=@1.jpg" \
  -F "file1=@2.jpg"
```

局域网访问：打开「允许局域网访问」后服务监听 `0.0.0.0`；`/local/send` 在非本机来源时必须带 `X-Secret: <本地访问密钥>`，否则 403。Bot API 路径本身仍由 token 保护。

> 上传文件名说明：multipart 上传会保留客户端原始文件名；如果客户端只发匿名二进制流，可额外传 `file_name=xxx.pdf`（以及可选的 `mime_type`）来指定。工作目录发送不受影响，文件名完整保留。

## 限制与常见问题

| 现象 | 原因 / 处理 |
| --- | --- |
| `401 Unauthorized` | URL 里的 `bot<token>` 与配置的 token 不一致 |
| `409 Another send is already running` | 上一批还在发，等通知栏结束或看日志 |
| 启动服务后一直「正在连接」 | 检查 api_id / api_hash / Bot token、手机网络和代理；TDLib 首次登录需要访问 Telegram |
| 上传报 400 / 文件太大 | 照片超过 10 MB（请让它自动转 document，或手动改扩展名/类型）；其他类型确认不超过 2 GB |
| 相册 caption 不显示 / 跑到第一张 | Telegram 服务端对相册 caption 位置的处理可能和客户端版本有关；本应用按需求固定在最后一项 |
| 开机没自动启动 | 部分系统（ColorOS / Android 15+）会限制开机拉起前台服务；手动打开应用启动即可，或给应用「自启动」权限 |
| 工作目录选择后失效 | 部分文件管理器会撤销 SAF 授权；重新选一次目录 |
| 通知不显示 | Android 13+ 需要通知权限；启动服务时会请求 |
| 32 位设备安装失败 | 只打包了 arm64-v8a，请使用 64 位 ARM 设备 |

## 目录结构

```
LocalBotApi/
├── app/src/main/java/com/muort/localbotapi/
│   ├── MainActivity.kt
│   ├── config/          # BotConfig / ConfigStore
│   ├── core/            # 运行状态、日志、通知
│   ├── net/             # TDLib JSON 封装、TdSender、上传文件模型
│   ├── work/            # 工作目录、文件分类、媒体元数据、发送编排
│   ├── server/          # NanoHTTPD 本地 Bot API 子集
│   ├── service/         # 前台服务、开机广播
│   └── ui/              # Compose 主界面 / 设置页 / 日志面板
├── app/src/main/jniLibs/arm64-v8a/libtdjson.so
├── app/src/main/res/    # strings.xml / values-zh / values-night
├── README.md
└── UPDATE_LOG.local.md
```

## 版本

1.0.0 — 2026-12-08。TDLib 2 GB 本地上传、API 37、主界面重设计、独立设置页与 release 签名版本。
