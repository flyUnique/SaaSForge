# IM Agent 集成与启用

日期：2026-10-22。范围：当前 IM/Agent 集成与外部服务接入契约。启用能力按下文配置和当前可信身份校验，不因历史实现曾通过审查而跳过部署验证。

```mermaid
flowchart LR
    UI[控制台 / 原生 Bearer] --> Facade[App: 当前 IAM / App / tenant / 数据范围]
    Channel[签名 HTTP 渠道] --> Ingress[验签 / 绑定 / 当前真实身份]
    Ingress --> IM[IM: 会话 / 消息 / FIFO / 接管 / delivery]
    Facade --> IM
    IM --> Guard[同库 submission guard / 原子 Run 关联]
    Guard --> Agent[Agent: Thread / Run / 审批 / 工具 / canonical]
    Timer[ScheduledTaskBootstrap / Spring fixedDelay] --> Async[通用 AsyncJobScheduler / 有界 contributor]
    Async --> IM
    Async --> Agent
    Agent --> AI[AI governed invocation / usage / 外部 provider]
    Agent --> Context[外部上下文 / 当前来源 / 结果接受端口]
    Context -. 接入方实现 .-> External[外部知识与长期记忆服务]
    Agent --> IM
    IM --> SSE[受保护 provisional / 当前授权 replay]
    IM --> Delivery[原生接受或签名回执 / UNKNOWN]
    IM --> Facts[诊断 / 实际 resource usage / 原生动作事实]
```

IM 拥有通信和投递，Agent 拥有执行；会话不是 Agent Thread。每个 conversation/sender 绑定独立 Thread，默认 FIFO，不借用别人的权限。App 适配端口连接基础模块，基础 IM/Agent 不依赖具体 SaaSForge 业务。当前原生入口仅 SYS_USER/Bearer；普通 BUSINESS 租户只经显式启用的 IM facade 使用能力，既有 raw Agent API 保持 ADMIN 限制。

## 默认关闭与最小配置

[配置示例](../../../config/im-agent-platform.example.yml) 可作为额外配置加载，包含批准的签名渠道来源、附件类型与调度参数。基础应用启动使用既有数据库、IAM 和 File 配置。回归脚本为验收启动独立测试库。

1. 在目标环境创建真实 App/tenant、ACTIVE 用户成员与 Bearer refresh session，使用既有 IAM 管理界面显式授予角色权限和数据范围。禁止由请求 body/header 覆盖 actor/App/tenant；API Key 不适用于这些新增入口。所有内部 ID 为十进制字符串。
2. 配置实际 AI provider/model profile、Agent 运行配置与内容摘要校验 并发布目标 Agent definition/release/alias，平台 hard policy 允许执行。IM 同时要求实际 Agent handler、通用 AsyncJobScheduler、durable work scheduler/handlers；availability 是当前作用域的 readiness，不能因一个 Bean 存在就宣称可执行。
3. 在渠道管理中创建目标渠道。NATIVE 直接选择已发布的 Agent 路由。SIGNED_HTTP 配置受批准的 HTTPS 来源，并从当前租户绑定入站和出站签名凭据。渠道的路由和目标地址在创建时确定，更换需要新建渠道与会话。
4. 原生发送同时要求 `im:message:send`、`agent:thread:run` 和 `im ALL`；只读要求 `im:conversation:read`、im ALL 及实际当前成员。channel/member/binding/handler/delivery/feedback/operations 权限各自独立，不自动授予角色。完整原生、附件、签名和审批权限见 [HTTP 契约](./im-http-protocol.md) 与[运维契约](./im-operations.md)。 第三方接入方式和账号绑定见 [IM 平台渠道](./im-provider-channels.md)。
5. 打开 `/platform/im`，从实际返回的当前可用渠道创建会话；channel 管理在 `/platform/im/channels`，本人绑定在 `/platform/im/bindings`。管理员提议的外部绑定为 PENDING，必须由目标用户自己的当前会话激活；self-bind 使用外部颁发的 scope/principal-bound proof，浏览器从不持有签名密钥。

本地确定性运行用 `scripts/check-im-agent-regressions.sh`，或全量 `scripts/check-im-agent-regressions.sh --full-backend`。脚本要求 Java21、Maven、pnpm、Docker、Python3，自动隔离 Testcontainers PG。测试生成自身 IAM/Agent 发布配置，外部 HTTP 只到拥有的 loopback fixture；这不是生产初始化脚本。不要导入 `.env.e2e`、复用现有后端或发往示例公网地址。

全量脚本还会运行[工作流 HTTP 双角色浏览器验收](../../../scripts/check-workflow-http-browser.sh)。须先安装管理端依赖和 Playwright Chromium，或通过 `PW_CHROMIUM_EXECUTABLE_PATH` 指向本机 Chrome，并留出 `127.0.0.1:18963`。单独复验用 `scripts/check-workflow-http-browser.sh`。脚本在临时目录构建管理端，由 JUnit 启动独立后端、生成一次性测试凭据。受限编辑者不能读取端点，管理员选择端点、发布并启动后，应看到工作流完成，且本地 HTTPS 服务只收到一次调用。普通 `mvn clean test` 默认跳过该浏览器用例，不能代替全量脚本。IM 业务操作的浏览器验收仍需单独进行。

仅重验XML分类器可运行 `python3 -m unittest discover -s scripts/tests -p 'test_im_agent_reports.py' -v`。实际脚本调用 [check_im_agent_reports.py](../../../scripts/check_im_agent_reports.py)，独立入口为 `python3 scripts/check_im_agent_reports.py --root . --since-marker <运行前时间标记文件>`；`--reports-root <保留XML的backend目录>` 只重读历史快照，不执行 Maven/UI，不产生新的执行证据。快照/标记的来源和时间必须随结果说明；正常完整脚本使用本次Maven之前创建的标记。

## 外部上下文、引用与评测

SaaSForge 不内置知识库、长期记忆或评测，Studio 不提供这些服务的配置 UI。知识与记忆使用已有的上下文补充、来源校验和结果接受端口，IM 引用使用 `AgentOutputReferencePort`；评测只保留 `AgentEvaluationPort`。职责、精确 Release、可信作用域、未知结果恢复以及事务边界见[外部服务契约](./external-services-contract.md)。

已正式发布且独立通过 IM 可见性授权的历史文字保留。引用详情仍需当前来源授权；投递前核验完整来源，即使模型未输出引用标记。缺失来源校验器或已接受引用的适配器时拒绝继续读取/投递，暂时故障保留失败语义，不能伪装成来源撤权。文件附件仍通过 File 校验 App/租户、精确绑定及资产状态，IM 消息可见性和成员权限由 IM 保持。

## 普通审批与运维

Agent/IM 普通审批继续使用原审批服务、权限、真实动作人、独立决定事实与恢复唤醒。内置评测工作台、评测专用审核页和草稿评测路径已移除；外部评测服务自行负责执行编排和评分，不能绕过实际 Agent 调用所需的当前权限与执行治理。

`/platform/im/operations` 是选定授权会话的事实视图。按真实 message/dispatch/Run/invocation/tool/approval/delivery 追踪，不从最新 N 项猜 canonical 或时间。重试投递仅重试 delivery，不再调用 Agent；UNKNOWN 不被 HTTP200 或“未报错”替代。resource usage 按实测单位显示 settled/pending/unknown/known-zero。缺少可信价格或货币账本时 money=`NOT_RECORDED`，不是金额零或供应商账单核对。

## 调度、重启与关闭

默认通用 scanner 为30秒 Spring fixedDelay，CODE_REGISTERED/ENABLED；已有持久 schedule 配置优先。IM work 以 `im-work:<app>:<kind>:<id>:<generation>` 关联真实 SCHEDULED AsyncJob，受 claim/version/identity fence 约束。有界 DB-only contributor 修复 orphan/missing/terminal job，不发网络，不新增私有定时器。

`ImUnattendedRecoveryTest` 使用支持的5秒隔离 schedule，并检查实际持久 delay。A 实际接收、执行至签名 RETRYABLE，另接收 QUEUED 输入后完全关闭；确认 PG 仍活、dispatch QUEUED/job PENDING 才启动 B。B 不调用 API/worker/scanner触发，只观察真实 fixedDelay 完成第二个 Agent Run/canonical/native delivery 及原 signed delivery 的相同 key 接受。它证明新应用上下文重启，未模拟进程强杀、网络分区或 live vendor。

SSE 每次新只读 READ_COMMITTED replay 有5秒 statement/transaction timeout，连接获取沿用 datasource 独立界限。共享10秒 shutdown drain 成功要求 reader 真退出；超时显式 IM_STREAM_SHUTDOWN_INCOMPLETE 并保留活动 ownership，不能称为干净关闭。详见[流式协议](./im-streaming.md)。本地 HTTP fixtures 显式绑定127.0.0.1并断言 Tomcat acceptor/pool 在容器停止前退出，未改变生产 bind address。
