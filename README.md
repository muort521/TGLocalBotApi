# Local Bot API

Android 上的本地 Telegram Bot API 服务。应用通过 **TDLib MTProto 直连 Telegram**，不需要在手机或电脑上运行 Python/Node 脚本，也不依赖官方 `telegram-bot-api` 服务端。

支持多 Telegram 凭据、多个 Bot token，以及每个 Bot 下的多 Chat / Thread 切换；单文件最大 **2 GB**（照片 10 MB，超限自动转 document）。

## 功能

- **本地 HTTP API**：`/health`、`getMe`、`sendMessage`、`sendPhoto/sendDocument/sendVideo/sendAudio/sendVoice/sendVideoNote/sendAnimation`、`sendMediaGroup`、`/local/send`。
- **多目标管理**：凭据 → Bot → Chat → Thread 四级配置；主界面顶部快速切换当前目标。
- **聊天式主界面**：TDLib 长连接保持实时消息流，切换页面或回到前台不重新加载；支持清空记录、刷新、点击消息复制。
- **附件输入**：发送按钮左侧 `+`，支持目录、文件、系统相册媒体，多选和逐项移除。
- **自动文案**：有附件时文字自动作为最后一条媒体消息的 caption；没有附件时文字单独发送；附件无文字时只发附件。
- **工作目录发送**：可读取 `message.md` 作为文案，按文件类型分组发送；成功后可归档到 `sent/`。
- **服务与界面**：前台服务、通知栏进度/停止/立即发送、日志查看；本地与局域网 API 单行显示，点击复制。
- **外观**：中英双语、小/标准/大三档显示、跟随系统/浅色/深色，以及 Android 12+ 动态取色开关。

## 快速开始

1. 找 @BotFather 创建 Bot，拿到 `bot_token`。
2. 到 `my.telegram.org` 创建应用，取得 `api_id` / `api_hash`。
3. 在设置页添加凭据和 Bot，再配置 Chat ID（论坛话题另填 Thread ID）。
4. 在主界面顶部选中目标，点「启动服务」；TDLib 登录成功后状态变为「运行中」。
5. 直接发消息，或触发工作目录：

```bash
curl -s http://127.0.0.1:8081/health
curl -s -X POST http://127.0.0.1:8081/local/send
```

局域网访问需要在设置中打开「允许局域网访问」，并配置本地访问密钥；非本机调用 `/local/send` 时带 `X-Secret: <密钥>`。

## 工作目录规则

- 文件名自然排序，忽略隐藏文件、`message.md` 和 `sent/`。
- `message.md` 默认是整批文案，可在设置里改文案文件名；纯文本消息上限 4096 字符。
- 照片/视频、文档、音频分别成组；相册 2–10 个一册，超量自动分册，caption 挂在最后一条媒体消息的最后一个文件。
- 照片超过 10 MB 自动按 document 发送；视频/文档/音频上限 2 GB。

## 构建

需要 JDK 17 或 21、Android SDK API 37、Build Tools 37.0.0，工程使用 Gradle 8.9 / AGP 8.7.3。按 ABI 出四个独立 APK（不打通用包）：`arm64-v8a`、`armeabi-v7a`、`x86_64`、`x86`。

```powershell
.\gradlew.bat assembleRelease --no-daemon
# 产物：app\build\outputs\apk\release\app-<abi>-release.apk（四个）
```

版本号不写死：`versionName` 是「中国日期 + 提交号」，形如 `2026.12.15-8987dee`（日期按 `Asia/Shanghai` 计算，提交号和提交数由 CI 通过 `-PappVersion=<提交号>`、`-PappVersionCode=<提交数>`、`-PbuildDate=<日期>` 传入，本地自动取 HEAD 和当前日期），`versionCode` 取提交数（如 `20`）；取不到 git 时回退成 `dev`。TDLib 版本从 `tdlib-version.txt` 读取，编译期注入 `BuildConfig.TD_VERSION`。

Release 签名读取 `keystore.properties` 和对应 `.jks`；这两个文件不应提交到公开仓库。没有签名配置时会回退到 debug 签名，不能用于正式发布。

## 发布

Actions → `release` → Run workflow。`td_tag` 留空即自动取 [muort521/android-libtdjson](https://github.com/muort521/android-libtdjson) 最新 Release，也可以手填 `v1.8.72`。

流水线做的事：

1. 下载对应 Release 的 `jniLibs.tar.gz`，按四种 ABI 逐个校验架构后替换 `app/src/main/jniLibs/<abi>/libtdjson.so`，同步 `tdlib-version.txt` 与本文的 TDLib 段落
2. 有变化就提交 `chore: sync TDLib to vX.Y.Z` 并推送 main
3. 用提交数生成 `versionCode`，标签采用数字前缀保证新版本排在最前：`<提交数>-<短SHA>(TDLib-v<版本>)`（如 `20-45282ed(TDLib-v1.8.72)`）；签名构建并发布 Release，资产名使用 `versionName`：`LocalBotApi-<yyyy.MM.dd>-<sha>-<abi>.apk` 四个、`LocalBotApi-<yyyy.MM.dd>-<sha>-source.zip`、`SHA256SUMS.txt`

同一个提交已经发过 Release 时会跳过，不会重复发。仓库需要配置的 Secrets：

| Secret | 内容 |
| --- | --- |
| `KEYSTORE_BASE64` | `localbotapi-release.jks` 的 base64（单行，无换行） |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | 密钥别名 |
| `KEY_PASSWORD` | 密钥密码 |

## TDLib 来源

<!-- TD-SOURCE:START -->
当前 TDLib 版本：**1.8.72**，来自 [muort521/android-libtdjson](https://github.com/muort521/android-libtdjson) 对应 Release 的 `jniLibs.tar.gz`（含四种 ABI）。

| ABI | 大小 | SHA-256 |
| --- | --- | --- |
| `arm64-v8a` | 29,125,744 bytes | `31a9d479f971e731d72127ed6dac69dc2f62928a53524a5b76609291ffcb08c2` |
| `armeabi-v7a` | 21,032,020 bytes | `fa8329b820eb0f232029b3ae1cc531de632fde93bcd2821a769edbc25df2cd2c` |
| `x86_64` | 29,178,496 bytes | `efe4d0bac88fc0e4bd2bfca7b197a9c9ff3720f820e3a7bdf8826d78cc8b04a9` |
| `x86` | 32,037,028 bytes | `9466266fcac58655bbc937811107cf649ae98993b089b66a30e1118992b2e4a5` |
<!-- TD-SOURCE:END -->

## 限制

- 按 ABI 分四个 APK：`arm64-v8a` / `armeabi-v7a` / `x86_64` / `x86`，装错架构会闪退，按手机或模拟器的架构选对应的包。
- 这是常用 Bot API 子集，不是官方本地 Bot API 服务端的完整实现。
- Bot token 无法读取完整聊天历史；应用只能通过 `getUpdates` 获取最近窗口，TDLib 对 bot 的 `getChatHistory` 等方法会被服务端拒绝。
- 云端历史中的附件目前只保存类型和文件名，不能直接下载：Bot API `getFile` 上限 20 MB，且历史缓存没有保存 `file_id`；完整历史附件需要用户账号或带归档能力的本地服务。
- 从 SAF 选择的大文件会先复制到应用暂存区，发送前需要预留接近文件大小的空间。
