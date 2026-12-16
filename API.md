# LocalBotApi HTTP API 使用说明

本文档列出 LocalBotApi（Android 本地 Telegram Bot API 服务）当前**对外暴露的全部 HTTP 接口**，供第三方脚本、机器人框架或其他设备调用。

服务基于 TDLib MTProto 直连 Telegram，兼容 Telegram Bot API 的常用请求格式，但不是官方 Bot API 的完整实现。

## 1. 基本约定

| 项目 | 说明 |
| --- | --- |
| 默认地址 | `http://127.0.0.1:8081`（本机） |
| 局域网地址 | 打开「允许局域网访问」后为 `http://<手机局域网 IP>:<端口>`，默认端口 `8081` |
| 协议 | 仅 HTTP，不提供 HTTPS |
| Bot API 入口 | `/bot<token>/<method>` |
| 认证 | 把当前活动 Bot 的 token 放在 URL 路径中，例如 `/bot123456:ABC.../getMe` |
| 当前 Bot | 同一时间只代理主界面选中的**当前目标 Bot**；切换到其他 Bot 时，服务重连期间 `/bot*` 和 `/local/send` 返回 `503` |
| 请求体 | `POST` 支持 `application/json`、`application/x-www-form-urlencoded`、`multipart/form-data`；Bot API 方法中 `GET` 仅 `getMe` 可用，其余必须 `POST` |
| 返回格式 | JSON。成功 `{"ok":true,"result":...}`；失败见「错误处理」 |

> **注意**：token 直接出现在 URL 中。开放局域网访问时，请只在可信网络使用，并避免把完整 URL 写入公开日志。

## 2. 路由总览

| 路由 | 方法 | 认证 | 用途 |
| --- | --- | --- | --- |
| `/`、`/health` | 任意 | 无 | 查看服务状态、版本、当前 Bot 与目标 |
| `/bot<token>/<method>` | `getMe` 可用 GET/POST；其余仅 POST | 活动 Bot token | Telegram Bot API 兼容方法（完整清单见下文） |
| `/file/bot<token>/<file_path>` | GET | 活动 Bot token | 下载 `getFile` 返回的文件 |
| `/local/send` | POST | 本机免密；非本机需 `X-Secret` 或 `?secret=` | 发送当前 Bot 的「工作目录」 |
| 任意路径的 `OPTIONS` | OPTIONS | 无 | CORS 预检，返回 `204` |

服务允许跨域：`Access-Control-Allow-Origin: *`，允许方法 `GET, POST, OPTIONS`。

## 3. 快速开始

前置条件：

1. 在应用设置中配置凭据和 Bot token。
2. 在主界面选中目标 Chat（论坛话题另选 Thread）。
3. 点击「启动服务」，直到 `/health` 显示 `tdlibReady: true`。

以下 `BASE` 和 `TOKEN` 替换为实际值：

```bash
BASE="http://127.0.0.1:8081"
TOKEN="123456789:AAxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
```

查看服务状态（不需要 token）：

```bash
curl -s "$BASE/health"
```

返回示例：

```json
{
  "ok": true,
  "name": "Local Bot API",
  "version": "2026.12.16-45282ed",
  "mode": "tdlib-mtproto",
  "port": 8081,
  "workDir": "BotInbox",
  "tdlibReady": true,
  "serverRunning": true,
  "activeBot": {
    "configured": true,
    "credential": "Muort",
    "credentialId": "...",
    "bot": "FlareKit",
    "botId": "...",
    "botUsername": "cfass_bot",
    "chat": "私人定制",
    "chatId": "-1002533780907",
    "chatProfileId": "...",
    "threadId": 203,
    "threadProfileId": "..."
  }
}
```

验证当前 Bot：

```bash
curl -s "$BASE/bot$TOKEN/getMe"
```

发送文本消息：

```bash
curl -s -X POST "$BASE/bot$TOKEN/sendMessage" \
  -H "Content-Type: application/json" \
  -d '{"chat_id":-1002533780907,"text":"<b>你好</b>，这是 HTML","parse_mode":"HTML"}'
```

发送本地图片（multipart）：

```bash
curl -s -X POST "$BASE/bot$TOKEN/sendPhoto" \
  -F "chat_id=-1002533780907" \
  -F "photo=@demo.jpg" \
  -F "caption=图片说明"
```

获取更新（`getUpdates` 必须用 POST）：

```bash
curl -s -X POST "$BASE/bot$TOKEN/getUpdates" \
  -H "Content-Type: application/json" \
  -d '{"offset":0,"limit":100,"timeout":25}'
```

触发工作目录发送：

```bash
# 本机调用不需要密钥
curl -s -X POST "$BASE/local/send"

# 局域网设备调用：设置里的「本地访问密钥」
curl -s -X POST "$BASE/local/send" -H "X-Secret: <密钥>"
```

Python 简单封装：

```python
import requests

BASE = "http://127.0.0.1:8081"
TOKEN = "123456789:AAxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"

def api(method: str, **params):
    # 长轮询的 timeout 要大于服务端的 timeout（服务端最大 50 秒）
    r = requests.post(f"{BASE}/bot{TOKEN}/{method}", json=params, timeout=60)
    r.raise_for_status()
    return r.json()

print(api("getMe"))
print(api("sendMessage", chat_id=-1002533780907, text="hello"))
```

支持自定义 Bot API 服务地址的 SDK（如 `python-telegram-bot`）可把 base URL 设置为 `http://127.0.0.1:8081/bot`，token 仍填原来的 Bot token。

## 4. 请求参数通用规则

- **`chat_id` 必填**：所有面向聊天的标准方法都要求显式传 `chat_id`，支持数字 ID（如 `-100...`）或 `@username`；不会自动使用 App 里配置的目标 Chat。
- **`message_thread_id`**：仅论坛话题/子线程需要传；省略时发到主会话（根话题），**不会**自动沿用 App 中当前选择的 Thread。
- **`parse_mode`**：支持 `HTML`、`Markdown`、`MarkdownV2`（`MD` 等价于 `MarkdownV2`）；不传为纯文本。也可以改用 `entities` / `caption_entities`（Bot API 实体数组格式）。
- **文本上限**：文本消息 4096 字符；媒体 caption 1024 字符。
- **通用发送选项**（`sendMessage`、媒体、`sendDice`、`sendLocation`、`sendVenue`、`sendContact`、`sendPoll`、`sendInvoice` 等）：`reply_to_message_id`（或 `reply_parameters: {"message_id": ...}`）、`reply_markup`、`message_thread_id`、`disable_notification`、`protect_content`。
- **`reply_markup`**：JSON 对象，或在表单里传 JSON 字符串。支持：
  - `inline_keyboard`：按钮支持 `callback_data`、`url`、`login_url`、`switch_inline_query`、`switch_inline_query_current_chat`、`web_app`、`copy_text`、`pay`；
  - `keyboard`：普通文本按钮、`request_contact`、`request_location`、`web_app`、`is_persistent`、`resize_keyboard`、`one_time_keyboard`、`input_field_placeholder`；
  - `force_reply`、`remove_keyboard`。
  - 不支持的按钮类型会被忽略，不会导致整个请求失败。
- **表单与 JSON 混用**：`multipart/form-data` 用于上传文件；复杂字段（`reply_markup`、`media`、`commands`、`permissions` 等）在表单中需以 JSON 字符串传入，例如 `-F 'media=[{"type":"photo","media":"attach://f0"}]'`。
- **布尔值**：接受 `true/false`、`1/0`、`yes/no`。

## 5. Bot API 方法完整清单

以下列出当前**全部**可用方法；未列出的方法返回 `404`：

```json
{"ok":false,"error_code":404,"description":"Method <name> is not implemented by this server"}
```

### 5.1 服务与更新

| 方法 | 必填参数 | 可选参数与说明 | 返回 |
| --- | --- | --- | --- |
| `getMe` | 无 | 可用 GET 或 POST；返回当前 Bot 的 `id`、`is_bot:true`、`first_name`、`username` | `User` |
| `getUpdates` | 无 | `offset`、`limit`（1–100，默认 100）、`timeout`（0–50 秒，默认 0）、`allowed_updates`（数组）。长轮询；同一 Bot 同时只允许一个调用，否则 `409`；启用 Webhook 时返回 `409`，需先 `deleteWebhook` | `Update[]` |
| `setWebhook` | 无（`url` 为空表示删除） | `url`（只接受 `http://` 或 `https://`）、`secret_token`（`[A-Za-z0-9_-]{1,256}`）、`max_connections`（1–100，默认 40）、`allowed_updates`、`drop_pending_updates` | `true` |
| `deleteWebhook` | 无 | `drop_pending_updates` | `true` |
| `getWebhookInfo` | 无 | 返回 `url`、`has_custom_certificate:false`、`pending_update_count`、`max_connections`、`allowed_updates`，以及出错后的 `last_error_date` / `last_error_message` 等 | `WebhookInfo` |

**更新类型**：`getUpdates` 和 Webhook 只推送以下类型：

`message`、`edited_message`、`channel_post`、`edited_channel_post`、`callback_query`、`inline_query`、`chosen_inline_result`、`shipping_query`、`pre_checkout_query`、`poll_answer`。

**更新确认**：`getUpdates` 返回的更新在客户端以 `offset = last_update_id + 1` 再次请求前不会确认（至少一次投递）。未订阅的 `allowed_updates` 类型会被丢弃。队列最多保留最近约 1000 条更新。

**Webhook 推送格式**：每条 `Update` 单独一次 HTTP `POST`，`Content-Type: application/json; charset=utf-8`；设置 `secret_token` 时会带请求头 `X-Telegram-Bot-Api-Secret-Token`。超时 10 秒，非 2xx 按 1 秒起指数退避（最大 60 秒）重试；只有收到 2xx 才确认，因此也是至少一次投递。

### 5.2 文本与媒体发送

| 方法 | 必填参数 | 可选参数与说明 | 返回 |
| --- | --- | --- | --- |
| `sendMessage` | `chat_id`、`text` | `parse_mode`、`entities`、`link_preview_options` 或 `disable_web_page_preview`、`reply_markup`、`reply_to_message_id`、`reply_parameters`、`message_thread_id`、`disable_notification`、`protect_content` | `Message` |
| `sendPhoto` | `chat_id`、`photo`（或别名 `file_path`） | `caption`、`parse_mode`、`caption_entities`、`reply_markup`、回复/线程/通知/保护内容选项、`show_caption_above_media`、`has_spoiler`、`file_name`、`mime_type` | `Message` |
| `sendDocument` | `chat_id`、`document`（或 `file_path`） | 同媒体通用选项，另支持 `disable_content_type_detection` | `Message` |
| `sendVideo` | `chat_id`、`video`（或 `file_path`） | 同媒体通用选项，另支持 `show_caption_above_media`、`has_spoiler` | `Message` |
| `sendAudio` | `chat_id`、`audio`（或 `file_path`） | 同媒体通用选项 | `Message` |
| `sendVoice` | `chat_id`、`voice`（或 `file_path`） | 同媒体通用选项 | `Message` |
| `sendVideoNote` | `chat_id`、`video_note`（或 `file_path`） | 同媒体通用选项（无 caption） | `Message` |
| `sendAnimation` | `chat_id`、`animation`（或 `file_path`） | 同媒体通用选项，另支持 `show_caption_above_media`、`has_spoiler` | `Message` |
| `sendMediaGroup` | `chat_id`、`media`（2–10 项 JSON 数组） | 顶层：`message_thread_id`、`disable_notification`、`protect_content`、`reply_to_message_id` / `reply_parameters`、`parse_mode`（作为条目的默认 caption 解析模式）。条目字段：`type`、`media`、`caption`、`parse_mode`、`caption_entities`、`show_caption_above_media`、`has_spoiler`、`disable_content_type_detection`、`file_name`、`mime_type` | `Message[]` |
| `sendSticker` | `chat_id`、`sticker` | `emoji`、`sticker_width` / `width`、`sticker_height` / `height`、`mime_type`、`file_name`、`reply_markup`、回复/线程/通知选项 | `Message` |
| `sendDice` | `chat_id` | `emoji`（默认 `🎲`）、通用发送选项 | `Message` |
| `sendLocation` | `chat_id`、`latitude`、`longitude` | `horizontal_accuracy`、通用发送选项 | `Message` |
| `sendVenue` | `chat_id`、`latitude`、`longitude`、`title`、`address` | `foursquare_id`、`foursquare_type`、通用发送选项 | `Message` |
| `sendContact` | `chat_id`、`phone_number`、`first_name` | `last_name`、`vcard`、通用发送选项 | `Message` |
| `sendPoll` | `chat_id`、`question`、`options` | `type`（`regular`/`quiz`）、`is_anonymous`（默认 `true`）、`allows_multiple_answers`、`allows_revoting`、`shuffle_options`、`hide_results`、`open_period`、`close_date`、`question_entities`、`parse_mode`、`correct_option_id`（quiz 必填）、`explanation`、`explanation_parse_mode`、`explanation_entities`、通用发送选项；`options` 为 2–10 个字符串或 `{"text":"...","text_parse_mode":"...","text_entities":[...]}` | `Message` |
| `stopPoll` | `chat_id`、`message_id` | `reply_markup` | `Poll` 或 `null` |
| `sendInvoice` | `chat_id`、`title`、`description`、`currency`、`prices` | `payload`、`provider_token`、`provider_data`、`start_parameter`、`photo_url`、`photo_size`、`photo_width`、`photo_height`、`max_tip_amount`、`suggested_tip_amounts`、`need_name`、`need_phone_number`、`need_email`、`need_shipping_address`、`send_phone_number_to_provider`、`send_email_address_to_provider`、`is_flexible`、通用发送选项；`prices` 为 `[{label, amount}]`；当前固定 `is_test: true` | `Message` |
| `answerShippingQuery` | `shipping_query_id`、`ok` | `ok=true` 时必填 `shipping_options: [{id,title,prices:[{label,amount}]}]`；`ok=false` 时必填 `error_message` | `true` |
| `answerPreCheckoutQuery` | `pre_checkout_query_id`、`ok` | `ok=false` 时必填 `error_message` | `true` |
| `refundStarPayment` | `user_id`、`telegram_payment_charge_id` | 无 | `true` |

**`sendPoll` 约束**：`question` 1–300 字符；选项 1–100 字符；quiz 必须提供 `correct_option_id`；`explanation` 最多 200 字符；`open_period` 与 `close_date` 不能同时使用，`open_period` 有效范围 0–600 秒（通常 5–600）。

**`sendInvoice` 说明**：`prices` 中 `label` 不能为空且 `amount >= 0`；`payload` 会由服务转为 Base64 传给 TDLib；支付流程属于兼容子集，实际支付能力取决于 Bot 与 Telegram 账户环境。

**媒体消息大小与相册限制**：

- 单文件最大 2 GB；`sendPhoto` 图片超过 10 MB 会返回 `400`（提示改用 document），超过时请调用 `sendDocument`。
- 相册每册 2–10 项，同一册必须是同一类：photo 和 video 可混合；audio 只能和 audio；document 只能和 document。voice、video_note、animation 不能放进相册（会返回 `400`）。
- API 中 `sendMessage` 的 `text` 超过 4096 字符、caption 超过 1024 字符时返回 `400`；App 内工作目录/手动发送超长文案会截断后发送。

### 5.3 媒体来源格式（`photo`/`document`/`media[].media` 等字段）

以下写法都可用于媒体字段：

| 写法 | 示例 | 说明 |
| --- | --- | --- |
| multipart 上传 | `curl -F photo=@a.jpg ...` | 字段名与媒体参数同名即可 |
| `attach://` | `photo=attach://f0` 且同时上传 `f0` 文件 | 适合 `sendMediaGroup` 多个文件 |
| 工作目录 | `workdir:photo.jpg` | 读取当前 Bot 工作目录中的文件（不能带路径） |
| HTTP(S) URL | `https://example.com/a.jpg` | 服务端先下载到缓存再上传；超时/非 2xx 返回 `400` |
| 复用 file_id | `td_...` | 使用更新或发送结果中返回的 `file_id`，无需重复上传 |
| 本地绝对路径 | `/sdcard/.../a.jpg` | 仅限应用可读的手机本地路径 |

### 5.4 消息编辑、转发与删除

| 方法 | 必填参数 | 可选参数与说明 | 返回 |
| --- | --- | --- | --- |
| `editMessageText` | `text`；以及 `chat_id` + `message_id`，或 `inline_message_id` | `parse_mode`、`entities`、`link_preview_options`、`disable_web_page_preview`、`reply_markup`。使用 `inline_message_id` 时返回 `true`，否则返回 `Message` | `Message` / `true` |
| `editMessageCaption` | `chat_id`、`message_id`、`caption` | `parse_mode`、`caption_entities`、`show_caption_above_media`、`reply_markup`；不支持 `inline_message_id` | `Message` |
| `editMessageReplyMarkup` | `chat_id`、`message_id` | `reply_markup`；不支持 `inline_message_id` | `Message` |
| `deleteMessage` | `chat_id`、`message_id` | 无 | `true` |
| `deleteMessages` | `chat_id`、`message_ids` | `message_ids` 为 ID 数组（1–100） | `true` |
| `forwardMessage` | `chat_id`、`from_chat_id`、`message_id` | `disable_notification`、`protect_content`；目标会话发送到主线程，不接收 `message_thread_id` | `Message` |
| `copyMessage` | `chat_id`、`from_chat_id`、`message_id` | `disable_notification`、`protect_content`；返回 `{"message_id": ...}` | `MessageId` |
| `sendChatAction` | `chat_id`、`action` | `message_thread_id`；`action` 支持 `typing`、`upload_photo`、`record_video`、`upload_video`、`record_voice`、`upload_voice`、`upload_document`、`choose_sticker`、`find_location`、`record_video_note`、`upload_video_note` | `true` |

### 5.5 回调、Inline 查询与 Web App

| 方法 | 必填参数 | 可选参数与说明 | 返回 |
| --- | --- | --- | --- |
| `answerCallbackQuery` | `callback_query_id` | `text`、`show_alert`、`url`、`cache_time`。`callback_query_id` 使用更新里的 ID；App 内聊天合成点击的 ID 也可直接使用 | `true` |
| `answerInlineQuery` | `inline_query_id`、`results` | `results` 最多 50 项，支持 `type`：`article`、`photo`、`gif`/`mpeg4_gif`/`animation`、`video`、`audio`、`voice`、`document`、`sticker`、`location`、`contact`；`input_message_content` 支持文本（`message_text`/`text`）或图片（`photo`）；可选 `is_personal`、`cache_time`（默认 300）、`next_offset`、`button`（Web App 或 `start_parameter`） | `true` |
| `answerWebAppQuery` | `web_app_query_id`、`result` | `result` 为单个 inline 结果对象（结构同 `answerInlineQuery` 的结果项） | `inline_message_id` 字符串 |

回调/Inline/Shipping/PreCheckout 的查询 ID 来自对应 Update，过期或无效时通常返回 `400`（`query is too old...`）。

### 5.6 聊天信息、头像、置顶与文件

| 方法 | 必填参数 | 可选参数与说明 | 返回 |
| --- | --- | --- | --- |
| `getChat` | `chat_id` | 返回字段子集：`id`、`type`（`private`/`group`/`supergroup`/`channel`）、`title`、`username`、`first_name`、`last_name`、`description`、`is_forum` | `Chat` |
| `getChatMemberCount` | `chat_id` | 超级群/频道和基本群返回成员数；其他类型回退为 2 | `Integer` |
| `getChatMember` | `chat_id`、`user_id` | 返回简化成员：`user` + `status`（`creator`/`administrator`/`member`/`restricted`/`kicked`/`left`）等 | `ChatMember` |
| `getChatAdministrators` | `chat_id` | 返回管理员数组（含所有者、`custom_title`） | `ChatMember[]` |
| `getUserProfilePhotos` | `user_id` | `offset`（默认 0）、`limit`（1–100，默认 100）；返回 `total_count` 与 `photos` 尺寸数组 | `UserProfilePhotos` |
| `getFile` | `file_id` | 仅接受本服务生成的 `td_...` file_id；返回 `file_id`、`file_unique_id`、`file_size`、`file_path`（格式 `td/<数字ID>`） | `File` |
| `leaveChat` | `chat_id` | 无 | `true` |
| `setChatTitle` | `chat_id`、`title` | `title` 不能为空 | `true` |
| `setChatDescription` | `chat_id` | `description`（可为空字符串） | `true` |
| `pinChatMessage` | `chat_id`、`message_id` | `disable_notification`（`only_for_self` 固定为 false） | `true` |
| `unpinChatMessage` | `chat_id`、`message_id` | 无 | `true` |
| `unpinAllChatMessages` | `chat_id` | 无 | `true` |

### 5.7 机器人命令菜单

| 方法 | 必填参数 | 可选参数与说明 | 返回 |
| --- | --- | --- | --- |
| `setMyCommands` | `commands` | `commands: [{command, description}]`；`scope`、`language_code` | `true` |
| `deleteMyCommands` | 无 | `scope`、`language_code` | `true` |
| `getMyCommands` | 无 | `scope`、`language_code`；返回 `[{command, description}]` | `BotCommand[]` |

`scope.type` 支持：`default`（省略时默认）、`all_private_chats`、`all_group_chats`、`all_chat_administrators`、`chat`（配 `chat_id`）、`chat_administrators`（配 `chat_id`）、`chat_member`（配 `chat_id`、`user_id`）。

### 5.8 成员管理、权限与邀请链接

| 方法 | 必填参数 | 可选参数与说明 | 返回 |
| --- | --- | --- | --- |
| `banChatMember` / `kickChatMember` | `chat_id`、`user_id`（或 `sender_chat_id`） | `until_date`（Unix 秒；1–29 秒按 0 处理） | `true` |
| `unbanChatMember` | `chat_id`、`user_id`（或 `sender_chat_id`） | `only_if_banned` | `true` |
| `restrictChatMember` | `chat_id`、`user_id`（或 `sender_chat_id`）、`permissions` | `until_date`；`permissions` 键：`can_send_messages`、`can_send_audios`、`can_send_documents`、`can_send_photos`、`can_send_videos`、`can_send_video_notes`、`can_send_voice_notes`、`can_send_polls`、`can_send_other_messages`、`can_add_web_page_previews`/`can_add_link_previews`、`can_change_info`、`can_invite_users`、`can_pin_messages`、`can_manage_topics` | `true` |
| `promoteChatMember` | `chat_id`、`user_id`（或 `sender_chat_id`）、`permissions` | `custom_title`（截断至 16 字符）。**注意：权限字段需放在 `permissions` 对象内**（不是官方的扁平参数），可用：`can_manage_chat`、`can_change_info`、`can_post_messages`、`can_edit_messages`、`can_delete_messages`、`can_invite_users`、`can_restrict_members`、`can_pin_messages`、`can_manage_topics`、`can_promote_members`、`can_manage_video_chats`、`can_post_stories`、`can_edit_stories`、`can_delete_stories`、`can_manage_direct_messages`、`can_manage_tags`、`can_send_welcome_messages`、`is_anonymous`。没有任何权限为 true 时降级为普通成员 | `true` |
| `setChatPermissions` | `chat_id`、`permissions` | 权限键同 `restrictChatMember` | `true` |
| `approveChatJoinRequest` | `chat_id`、`user_id` | 无 | `true` |
| `declineChatJoinRequest` | `chat_id`、`user_id` | 无 | `true` |
| `exportChatInviteLink` | `chat_id` | 返回主邀请链接字符串；没有时自动创建 | `String` |
| `createChatInviteLink` | `chat_id` | `name`、`expire_date`（Unix 秒）、`member_limit`、`creates_join_request` | `ChatInviteLink` |
| `editChatInviteLink` | `chat_id`、`invite_link` | `name`、`expire_date`、`member_limit`、`creates_join_request`；未提供的字段保留原值 | `ChatInviteLink` |
| `revokeChatInviteLink` | `chat_id`、`invite_link` | 返回被撤销的链接信息（`is_revoked:true`） | `ChatInviteLink` |

### 5.9 论坛话题

| 方法 | 必填参数 | 可选参数与说明 | 返回 |
| --- | --- | --- | --- |
| `createForumTopic` | `chat_id`、`name` | `icon_color`（默认 `0x6FB9F0`）；暂不支持自定义 emoji 图标 | `ForumTopic {message_thread_id, name, icon_color}` |
| `editForumTopic` | `chat_id`、`message_thread_id` | `name`、`icon_custom_emoji_id`；可同时修改名称和图标 | `true` |
| `closeForumTopic` | `chat_id`、`message_thread_id` | 无 | `true` |
| `reopenForumTopic` | `chat_id`、`message_thread_id` | 无 | `true` |
| `deleteForumTopic` | `chat_id`、`message_thread_id` | 无 | `true` |
| `getForumTopicIconStickers` | 无 | 返回可用于话题图标的 custom emoji 列表（含 `file_id`、`emoji`、`width`、`height`） | `Sticker[]` |

> 论坛话题方法里的 `message_thread_id` 均为话题 ID（`forum_topic_id`）；发送消息到话题时同样传 `message_thread_id`。

### 5.10 回调与查询应答补充

- `answerCallbackQuery` 的 `callback_query_id` 直接使用 `Update.callback_query.id`。
- `answerInlineQuery` 的 `inline_query_id`、`answerShippingQuery` 的 `shipping_query_id`、`answerPreCheckoutQuery` 的 `pre_checkout_query_id` 需传更新里的数字字符串；非数字或过期会返回 `400`。
- `chosen_inline_result` 事件用于告知 Bot 用户选择了哪个 inline 结果。

## 6. 文件下载

1. 从消息（`Message`）或发送结果中取得 `file_id`（或自行保存的媒体 `file_id`）。
2. 调用 `getFile`：

```bash
curl -s -X POST "$BASE/bot$TOKEN/getFile" \
  -H "Content-Type: application/json" \
  -d '{"file_id":"td_..."}'
```

3. 返回值中的 `file_path` 形如 `td/123456`，拼接到下载地址：

```bash
curl -s -o downloaded_file "$BASE/file/bot$TOKEN/td/123456"
```

- 下载按需触发 TDLib `downloadFile`，服务端等待最长 30 分钟；文件不存在或不可用返回 `404`。
- `/file/bot<token>/tg/<urlencoded_file_id>` 是给 App 内部云端历史媒体使用的兼容路由：会用官方 `api.telegram.org` 的 `getFile` 下载并缓存；第三方一般不需要使用。
- `getFile` 仅支持本服务生成的 `td_...` file_id；官方 Bot API 的 file_id 不属于有效输入。

## 7. 工作目录发送 `/local/send`

`POST /local/send` 会立即扫描当前活动 Bot 配置的工作目录并同步发送，body 可为空或 `{}`。

认证规则：

| 来源 | 要求 |
| --- | --- |
| 本机（`127.*` / `::1`） | 直接允许 |
| 局域网/其他 IP | 必须配置「本地访问密钥」，并在请求头 `X-Secret: <密钥>` 或查询参数 `?secret=<密钥>` 中提供；未配置或错误返回 `403` |
| 正在切换 Bot | 返回 `503`（`error_code: 503`） |
| 已有发送任务（含手动发送/目录发送） | 返回 HTTP `400`，响应体 `error_code: 409`、`description: Another send is already running` |

成功响应：

```json
{
  "ok": true,
  "files": 3,
  "albums": 1,
  "text_message": false
}
```

工作目录规则：

- 按文件名自然排序发送；忽略隐藏文件、文案文件和 `sent/` 目录。
- 文案默认读取工作目录的 `message.md`（可在设置中改名）；有附件时作为最后一条媒体消息的 caption，没有附件时单独作为文本消息发送。
- 照片/视频、文档、音频分组成相册（每册 2–10 个，超量自动分册）；照片超过 10 MB 自动按 document 发送；单文件上限 2 GB。
- 成功发送后若开启「发送后归档」，文件与文案会移动到 `sent/`。

```
# 示例：读取「message.md」并连同目录内所有未发送文件一起发送
curl -X POST "http://127.0.0.1:8081/local/send"
```

## 8. 错误处理

所有错误返回：

```json
{
  "ok": false,
  "error_code": 400,
  "description": "Bad Request: chat_id is required"
}
```

触发限流等错误时可能额外包含 `parameters`（例如 `{"retry_after": 30}`）。

| `error_code` | HTTP 状态（通常相同） | 含义 |
| --- | --- | --- |
| `400` | 400 | 参数缺失/格式错误、文件超限、文件无法下载、不支持的媒体组合等 |
| `401` | 401 | token 不匹配 `/bot<token>` 或 `/file/bot<token>` |
| `403` | 403 | `/local/send` 缺少或错误的本地访问密钥；Bot token 未配置 |
| `404` | 404 | 方法未实现、路由不存在或文件不可用 |
| `409` | 409（`/local/send` 为 HTTP 400） | `getUpdates` 与 Webhook 冲突、重复 `getUpdates` 轮询、已有发送任务 |
| `429` | 429 | Telegram/TDLib 触发限流；带 `parameters.retry_after` 和 `Retry-After` 响应头 |
| `500` | 500 | 服务内部错误；`description` 为异常信息 |
| `503` | 503 | 服务正在切换 Bot（`bot_switch_in_progress`）、token 属于已配置但非当前激活 Bot（`bot_not_active`）、TDLib 未连接或未就绪 |

补充：

- 非当前活动 Bot 的 token：若该 token 存在于应用配置中，返回 `503` 和 `bot_not_active`；完全不认识的 token 返回 `401 Unauthorized`。
- 切换 Bot 期间（服务状态为 `CONNECTING`）：`/local/send` 和 `/bot*` 返回 `503 bot_switch_in_progress`；`/health` 仍可访问。
- `429` 时请按 `retry_after` 等待后重试；其他 `4xx` 不应盲目重试。

## 9. 兼容性与已知限制

- **完整方法范围**：以第 5 节列出的方法为准；其余 Bot API 方法（例如 `sendGame`、`setChatPhoto`、`editMessageMedia`、`getChatHistory`、`getStarTransactions`、`createInvoiceLink` 等）未实现，返回 `404`。
- **字段子集**：`Message`、`Chat`、`User`、`ChatMember` 等对象只返回本服务映射的常用字段，不保证包含官方 Bot API 的全部字段。返回对象中嵌套的 `reply_markup` 仅尽力回填常见类型。
- **`getUpdates` 窗口**：更新队列保存在本地 SQLite 中，最多保留最近约 1000 条；Bot 账号无法通过 Bot API 读取完整聊天历史。`message_thread_id` 省略时不沿用 App 里选中的 Thread。
- **相册与支付**：相册仅支持 photo/video、audio、document 三类组合；voice/video_note/animation 不能进相册。`sendInvoice` 固定 `is_test: true`，支付相关流程是兼容子集，不能替代完整的 Telegram 支付机器人流程。
- **文件与媒体**：`getFile` 仅识别 `td_...` file_id；`sendPhoto` 超过 10 MB 不会自动转 document（`sendDocument` 可发送至 2 GB）；HTTP URL 下载超时为连接 20 秒、读取 120 秒。
- **安全**：服务仅 HTTP，无 TLS；`/health` 无认证且会返回当前凭据标签、Bot 用户名、Chat ID 等信息。不要直接暴露到公网；局域网使用时请设置并保护 `localSecret`，定期更换 Bot token 与密钥。
- **并发**：`getUpdates` 每 Bot 只允许一个长轮询连接；Webhook 投递单线程逐条发送；`/local/send` 与 App 手动发送共享同一发送互斥锁，避免重复发送同一批文件。