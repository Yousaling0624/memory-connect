# MCP 接入指南

Memory Connect 提供一个只读的远程 MCP 服务，支持 Streamable HTTP 传输，供 Claude、ChatGPT、Claude Code、MCP Inspector 以及其他兼容客户端读取用户获授权的记忆。

## 1. 启动与地址

1. 打开 Memory Connect 的「共享」页。
2. 在「MCP 服务」中启动服务。默认监听 `0.0.0.0:8765`，接口地址为：

   ```text
   http://<手机局域网 IP>:8765/mcp
   ```

3. 同一局域网内的客户端可以直接使用该地址；本机调试也可以执行：

   ```bash
   adb reverse tcp:8765 tcp:8765
   ```

   随后使用 `http://127.0.0.1:8765/mcp`。

4. 公网客户端（例如 ChatGPT 网页版或 Claude 的远程连接器）必须能访问一个公开 HTTPS 地址。本应用不托管隧道，请自行使用 Cloudflare Tunnel、Tailscale Funnel、反向代理等方案，并在「共享 → 配置」中把「公网基础地址」填为外部 HTTPS 根地址，例如：

   ```text
   https://memory.example.com
   ```

   反向代理必须把 `/mcp`、`/oauth/*` 和 `/.well-known/*` 原样转发到手机端口。应用暂时不支持子路径部署。

> 默认连接是局域网 HTTP。不要把 `8765` 端口直接映射到公网；公网部署必须由反向代理或隧道终止 TLS。

## 2. 两种认证方式

### 方式 A：OAuth 2.1 + PKCE（推荐给浏览器与云端连接器）

客户端只需填写 MCP 地址，应用提供以下发现与 OAuth 端点：

| 端点 | 用途 |
|---|---|
| `GET /.well-known/oauth-protected-resource` | Protected Resource Metadata |
| `GET /.well-known/oauth-protected-resource/mcp` | 同上（路径形式） |
| `GET /.well-known/oauth-authorization-server` | Authorization Server Metadata |
| `GET /.well-known/oauth-authorization-server/mcp` | 同上（路径形式） |
| `GET /.well-known/openid-configuration` | Authorization Server Metadata 别名 |
| `POST /oauth/register` | 动态客户端注册（DCR） |
| `GET /oauth/authorize` | 发起授权并返回等待确认页面 |
| `GET /oauth/authorize/status` | 浏览器页面轮询待授权状态 |
| `POST /oauth/token` | 用授权码或 refresh token 换取访问令牌 |
| `POST /oauth/revoke` | 撤销令牌 |

流程：

1. 客户端请求 `/mcp`，收到 `401` 与 `WWW-Authenticate` 后读取受保护资源元数据。
2. 客户端调用 `/oauth/register` 注册回调地址，或使用已注册的客户端。
3. 浏览器打开 `/oauth/authorize`，参数必须包含 `response_type=code`、`code_challenge`、`code_challenge_method=S256`、`client_id`、`redirect_uri`，可选 `scope`、`state`、`resource`。
4. 浏览器提示“等待手机端确认”；用户在手机 **Memory Connect → 共享 → 应用授权 → 待批准的 OAuth 请求** 中逐项选择权限并批准或拒绝。
5. 浏览器自动收到回调并携带授权码；客户端用授权码和 `code_verifier` 调用 `/oauth/token`。

规则与限制：

- 只支持授权码模式与 PKCE `S256`，不支持隐式模式。
- `redirect_uri` 已注册且必须使用 `https://`，或 HTTP loopback（`127.0.0.1`、`localhost`、`[::1]`）；不允许 fragment 与 userinfo。
- `resource` 可选，若客户端提供，必须匹配服务地址的 `/mcp` 资源标识；授权码、token 交换与 refresh 流程都必须携带相同 resource。
- 待授权请求 10 分钟过期，最多同时保留 128 条；客户端最多 256 个；授权码一次性使用。
- Access token 有效期 1 小时；refresh token 有效期 30 天，刷新时自动轮换旧 refresh token，且不能扩大原 scope。
- 动态注册支持 `token_endpoint_auth_method`：`none`、`client_secret_basic`、`client_secret_post`。
- 应用数据库只保存令牌的 SHA-256 摘要；在「共享 → 应用授权」可以整体停用或撤销 OAuth 客户端。
- 如果反向代理改写了对外域名，请正确设置 `公网基础地址`，确保授权、resource 与回调地址一致。

### 方式 B：配对 Token（推荐给支持静态请求头的客户端）

1. 在 **共享 → MCP 服务 → 配对令牌** 点击「创建」。
2. 选择名称与 scope，生成 `mc_pat_...` Token 和通用 JSON 配置。
3. 客户端每次请求携带：

   ```http
   Authorization: Bearer mc_pat_...
   ```

配对 Token 是长期凭据，不随 OAuth access token 过期；可在应用内停用、撤销或重新查看。它在数据库中仅保存 SHA-256 哈希用于校验，同时使用 Android Keystore 的 AES-256-GCM 密钥加密保存一份，以便用户之后再次查看。

## 3. Claude 接入

### Claude Code

在 `.mcp.json` 或 Claude Code 的用户配置中加入 HTTP 服务器。使用配对 Token：

```json
{
  "mcpServers": {
    "memory-connect": {
      "type": "http",
      "url": "https://memory.example.com/mcp",
      "headers": {
        "Authorization": "Bearer mc_pat_替换成你的Token"
      }
    }
  }
}
```

也可以使用命令行：

```bash
claude mcp add --transport http --scope user memory-connect \
  https://memory.example.com/mcp \
  --header "Authorization: Bearer mc_pat_替换成你的Token"
```

若客户端支持 OAuth，可省略 `headers`，只保留 `type` 与 `url`；首次连接时按提示打开浏览器，并在手机端批准。

### Claude 网页版 / 桌面版自定义连接器

在 Claude 的自定义连接器（Custom Connector / Add custom connector）界面填写：

- URL：`https://memory.example.com/mcp`
- 认证：选择 OAuth / Connect；按浏览器流程在手机端批准

Claude 的云端服务无法访问 `127.0.0.1` 或手机局域网 IP，因此必须提供公开 HTTPS 地址。部分桌面版本对静态请求头支持不同；如果界面没有自定义 Header 选项，请使用 OAuth，或通过仅支持 stdio 的 `mcp-remote` 做桥接。

## 4. ChatGPT 接入

ChatGPT 的自定义 MCP 连接器（当前通常位于「插件 / Apps → 新建自定义 MCP 服务器」）需要网页版可访问的公开 HTTPS 地址：

1. 将 `https://memory.example.com/mcp` 暴露到公网。
2. 在 ChatGPT 自定义 MCP 界面选择 Streamable HTTP（若需手动选择）。
3. 认证优先选择 OAuth：ChatGPT 会通过动态客户端注册与 PKCE 打开授权页面。
4. 浏览器显示“等待手机端确认”时，在手机上打开 **Memory Connect → 共享 → 应用授权** 批准。

ChatGPT 的菜单名称、可用套餐与区域策略会变化，以界面实际显示为准。如果当前工作区提供静态凭据字段，也可以创建配对 Token 后填入 `Authorization: Bearer ...`。ChatGPT 不能直接使用 `127.0.0.1` 或仅局域网可达的地址。

## 5. 通用客户端配置

支持 Streamable HTTP 的客户端通常可以使用：

```json
{
  "mcpServers": {
    "memory-connect": {
      "type": "http",
      "url": "https://memory.example.com/mcp",
      "headers": {
        "Authorization": "Bearer mc_pat_替换成你的Token"
      }
    }
  }
}
```

部分客户端把 `type` 命名为 `streamable-http` 或 `streamableHttp`，请按其文档调整。`type: "sse"` 不适用于本服务：本服务支持在 `POST /mcp` 中处理 Streamable HTTP，但不提供 `GET /mcp` 的独立 SSE 事件流（返回 `405`）。

仅支持 stdio 的客户端可以使用 `mcp-remote` 桥接。Token 建议通过环境变量传入，避免进入 shell 历史：

```json
{
  "mcpServers": {
    "memory-connect": {
      "command": "npx",
      "args": [
        "-y",
        "mcp-remote",
        "https://memory.example.com/mcp",
        "--header",
        "Authorization:${MEMORY_AUTH}"
      ],
      "env": {
        "MEMORY_AUTH": "Bearer mc_pat_替换成你的Token"
      }
    }
  }
}
```

## 6. Scope

| Scope | 可读取内容 |
|---|---|
| `memories.basic` | 记忆摘要、原文、时间、来源、关键词、标签、合集名称与 ID、统计总数；始终包含 |
| `memories.sensitive` | 账单、待办/日程、取件码、地址、实体、洞察、卡片信息与个人记录数据集 |
| `memories.media` | 截图、图片附件与其元数据；`get_memory_media` 会内联返回图片 |

`memories.sensitive` 与 `memories.media` 不能绕过基础范围单独存在。用户可以在批准 OAuth 请求或创建配对 Token 时缩小客户端申请的 scope。

## 7. 工具

所有工具都带有 `readOnlyHint=true`、`destructiveHint=false`。不存在写入、更新、删除工具。

| 工具 | 必填参数 | 可选参数 | Scope | 说明 |
|---|---|---|---|---|
| `search_memories` | 无 | `query`、`collection_id`、`from`、`to`、`limit`（1–50，默认 10）、`offset` | basic | 按关键词、合集与时间范围搜索；时间支持 ISO-8601、Unix 秒/毫秒和 `yyyy-MM-dd`（按 Asia/Shanghai 解析） |
| `list_recent_memories` | 无 | `limit`（1–50）、`offset` | basic | 按时间倒序返回最近记忆 |
| `get_memory` | `memory_id` | 无 | basic；敏感字段需 sensitive，媒体引用需 media | 返回完整记忆详情，未授权字段会被移除 |
| `list_collections` | 无 | 无 | basic | 返回合集列表、数量与所含记忆 ID |
| `get_collection_memories` | `collection_id` | `limit`（1–50，默认 20）、`offset` | basic | 分页读取某合集内记忆 |
| `get_memory_stats` | 无 | 无 | basic | 返回记忆与合集总数；敏感统计和媒体数量只在拥有对应 scope 时出现 |
| `list_personal_records` | `dataset` | `limit`（1–100，默认 20）、`offset` | sensitive | 读取固定数据集：`bills`、`schedule_todos`、`pickup_codes`、`memory_address`、`entities`、`insight_record` |
| `get_memory_media` | `memory_id` | `media_id` | media | 返回截图或图片附件；仅支持 `image/*`，单张上限 8 MB |

每次工具调用都会记录调用方、工具名、目标 ID、分页参数与结果状态；不会记录 `query` 文本或记忆正文。访问记录最多保留 1,500 条。

## 8. 协议版本与 HTTP 行为

- **现代协议**：`2026-07-28`，支持 `server/discover`、`tools/list`、`tools/call`。请求需要在 `params._meta` 中提供 `io.modelcontextprotocol/protocolVersion` 与 `io.modelcontextprotocol/clientCapabilities` 对象，并携带相同版本的 `MCP-Protocol-Version`、`Mcp-Method` 请求头；`tools/call` 还必须携带匹配的 `Mcp-Name`。协议版本不受支持返回 JSON-RPC `-32022`，请求头缺失或不匹配返回 `-32020`，未知方法返回 HTTP `404`。
- **旧版握手**：支持 `2025-11-25`、`2025-06-18`、`2025-03-26`、`2024-11-05`。客户端先发送 `initialize`，使用响应头 `Mcp-Session-Id` 继续后续请求；旧会话有效期 24 小时。
- `POST /mcp` 请求体最大 2 MiB；OAuth 请求体最大 128 KiB。
- `Content-Type` 必须为 `application/json`；`Accept` 为空、`*/*`、包含 `application/json` 或 `text/event-stream` 时允许。
- 通过 HTTPS 公网基础地址访问时，授权回调按 RFC 9207 附带并声明 `iss`；HTTP loopback/局域网开发地址不声明该能力。
- `GET /mcp` 返回 `405 Method Not Allowed`，本服务不提供独立 SSE 流。
- 导入、修改或打开媒体以外的 ContentProvider 操作不会暴露到 MCP。
- 除 `/health` 与 OAuth 元数据外，MCP 与 OAuth 管理端点都需要有效认证。`/health` 只返回 `{"status":"ok"}`。

## 9. 快速自检

```bash
# 健康检查
curl http://127.0.0.1:8765/health

# 未认证访问 /mcp 应返回 401 和 WWW-Authenticate
curl -i -X POST http://127.0.0.1:8765/mcp \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'

# 使用配对 Token 调用旧版握手
curl -i -X POST http://127.0.0.1:8765/mcp \
  -H "Authorization: Bearer mc_pat_..." \
  -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'
```

后续请求需带上一次 `initialize` 响应中的 `Mcp-Session-Id` 与匹配的 `MCP-Protocol-Version`。

## 10. 常见问题

- **401 invalid_token**：检查 Token 是否撤销、OAuth access token 是否过期、是否访问了与注册时不同的域名，或配对 Token 是否带上了 `Bearer ` 前缀。
- **403 invalid_origin**：浏览器请求的 `Origin` 不在服务地址、`127.0.0.1`、`localhost`、`[::1]` 白名单中。请检查公网基础地址和反向代理的 `Host` / `Origin`。
- **415 / 406**：请求必须使用 `Content-Type: application/json`，且 `Accept` 不要只写不兼容的类型。
- **404 旧版会话**：服务重启后内存中的旧会话会失效，重新 `initialize` 即可；配对 Token 与 OAuth 客户端配置不受影响。
- **手机锁屏后连接失败**：保持 MCP 前台服务通知存在，并按系统电池策略允许应用后台运行。
