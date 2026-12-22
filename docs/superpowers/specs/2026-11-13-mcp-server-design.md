# SaaSForge 入站 MCP Server

首批调用方是内部 Agent 或自有客户端。验收工具 `saasforge_add` 只做两数相加，不读取或写入业务数据。

选择在 SaaSForge 应用内提供 `/api/v1/mcp`，使用无会话的 Streamable HTTP 和现有 IAM。独立代理适用于以后需要独立部署的场景，但现在会引入额外的凭据传递和服务跳转。stdio 适用于由桌面客户端启动的本机进程，与首批网络调用方不匹配。

MCP Java SDK 负责协议握手、工具描述、调用和 schema 校验。SaaSForge MVC 入口继续使用原认证拦截器，每个请求恢复真实 SYS_USER、App 与租户；仅接收 Bearer 或显式授权的 API Key。内部端点拒绝带 Origin 的请求；不提供浏览器跨域、OAuth 发现、长连接或会话 ID。首批必须能与仓库现有 MCP 客户端的 2025-06-18 版本握手。

工具逐个注册，显式声明名称、输入和输出 schema、允许的认证方式及 IAM 权限。发现和调用分别检查授权；API Key 必须持有 IAM 计算出的有效权限，即使其用户具有管理员角色。未知和无权访问的工具使用相同错误。工具收到显式可信 SecurityContext；业务资源的归属、授权和状态仍由原服务校验。不会自动导出 HTTP API、Agent Capability 或 Spring Bean。示例权限 `mcp:tool:add` 是一条 GLOBAL API 目录项，允许低风险 API Key；不附加普通角色授权。不新增表和业务数据。

验收覆盖真实 HTTP 握手、发现、执行、权限撤销、不同 App/租户上下文、异常输入及 API Key 最小权限。不接入真实业务或改动现有出站 MCP。
