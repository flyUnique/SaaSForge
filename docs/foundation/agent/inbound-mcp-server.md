# 入站 MCP Server

内部 Agent 或自有客户端通过 `POST /api/v1/mcp/{serverCode}` 调用 SaaSForge Server 选中的本地工具。该地址使用 [MCP Streamable HTTP](https://modelcontextprotocol.io/specification/2025-06-18/basic/transports)，响应为 MCP JSON-RPC。支持 `initialize`、`notifications/initialized`、`ping`、`tools/list` 和 `tools/call`；支持协议版本 `2025-06-18` 和 `2025-11-25`。不创建 MCP 会话或 SSE 长连接，GET/DELETE 返回 405。已有 [Agent MCP 客户端](runtime-integration.md#mcp-和外部能力接入)继续负责出站调用。

每个请求都必须带上有效的 SaaSForge SYS_USER Bearer 或允许的 API Key，并在该工具的授权范围内。真实部署使用 HTTPS，从秘密存储读取凭据。Server 拒绝携带 `Origin` 的请求，只面向服务端客户端；不提供 MCP OAuth 发现。HTTP 401/403 表示入口认证或拒绝；JSON-RPC `Tool unavailable` 同时用于未知工具和无权使用的工具。

固定联调地址 `POST /api/v1/mcp` 只提供 `saasforge_add`。该工具接收 `a`、`b` 两个 -1000000 到 1000000 之间的整数，返回 `structuredContent.sum` 和等价文本。在平台配置的角色功能权限中，从「Agent 控制台」为调用者分配「MCP 加法工具调用」(`mcp:tool:add`)；若使用 Key，还要给该 Key 分配这个精确权限。迁移只登记权限目录，普通角色没有自动授权。对接自有客户端时，可以用以下请求检查完整链路：

```bash
export MCP_URL=https://saasforge.example.invalid/api/v1/mcp
# MCP_AUTH 由秘密存储设置，格式为 “ApiKey <key>” 或 “Bearer <access-token>”。
mcp() {
  curl -sS --fail-with-body "$MCP_URL" \
    -H "Authorization: $MCP_AUTH" \
    -H 'Accept: application/json, text/event-stream' \
    -H 'Content-Type: application/json' \
    "$@"
}
mcp --data '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"internal-smoke","version":"1"}}}'
mcp -H 'MCP-Protocol-Version: 2025-06-18' --data '{"jsonrpc":"2.0","method":"notifications/initialized"}'
mcp -H 'MCP-Protocol-Version: 2025-06-18' --data '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'
mcp -H 'MCP-Protocol-Version: 2025-06-18' --data '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"saasforge_add","arguments":{"a":17,"b":25}}}'
```

最后一个请求应返回 `"structuredContent":{"sum":42}`。客户端应使用握手返回的协议版本；其他客户端需支持每次请求带认证 Header。

## 管理 Server 和工具

在「平台配置 → 运行与集成 → MCP Server」打开管理页。组织租户从「运行中心 → 运行与集成 → MCP Server」进入。工具目录展示后端已注册的本地工具、输入输出 Schema、所需 IAM 权限、支持的认证方式及自定义 Server 使用情况。

在「Server 管理」新建时填写名称、标识并勾选工具。新建的 Server 默认停用，保存后可在列表的「操作」列启用或停用。标识保存后用于稳定连接地址，例如 `sandbox` 对应 `/api/v1/mcp/sandbox`。不同 Server 可以选中同一个工具。同一标识可在不同 App 或租户复用，服务端按凭据所属 App 和租户解析。普通角色需要 `mcp:server:read` 查看，并另外具备 `mcp:server:manage` 才能维护，两者要求 `mcp:server` 的 `ALL` 数据范围。管理 API 只允许后台用户 Bearer。

`tools/list` 只返回同时满足 Server 清单和工具授权的注册项，`tools/call` 重新执行同样的校验。停用或不存在的 Server 返回 404。增删工具或停用后，新请求立即使用最新配置。已停用的 Server 可以移除。创建、修改工具清单、启停和移除都会记录操作人、时间和当时的工具清单。已下线的本地工具会从发现和执行中排除，其选中项可在后台移除。客户端可以用已复制的地址联调，将上述 `MCP_URL` 替换为自定义地址。

## 注册本地能力

1. 在宿主中显式注册 [McpTool](../../../backend/saasforge-app/src/main/java/io/saasforge/app/mcp/McpTool.java) Bean。可参照 [SaaSForgeAddMcpTool](../../../backend/saasforge-app/src/main/java/io/saasforge/app/mcp/SaaSForgeAddMcpTool.java)。工具声明唯一名称、本地输入和输出 JSON Schema、现有 IAM 动作、数据范围及允许的认证方式。
2. 在 `execute` 中把收到的可信 `SecurityContext` 传给已有应用服务。业务资源的归属、数据范围和状态仍由所属服务核验；输入不能覆盖主体、App 或租户。API Key 的工具权限必须是其有效的精确授权，且不会继承超管旁路。已有 Bearer 专用动作保持 Bearer 专用。
3. 返回最小结构化结果。64 KiB 请求预算由入口执行，工具在独立执行线程收到显式身份和原请求追踪 ID，应限制输出规模、数据库/网络调用超时；HTTP 等待超时不能当作业务取消或回滚。写入类工具需要另行设计幂等、审批和审计后再注册。

列表按工具名稳定排序，列表与调用分别按当前认证上下文检查权限。工具目录随应用部署，不自动发布 REST API 或 Agent Capability。
