# 凭据与外部账号

从平台配置或运行中心的「运行与集成」进入「凭据与外部账号」（`/platform/credentials`）。页面默认打开第一个有权访问的区域，也可通过 `?tab=tenant|app|platform|site` 直达对应页签。

## 权限

| 区域 | 记录 API | 访问要求 |
| --- | --- | --- |
| 租户凭据 | `/api/v1/credentials` | 当前会话的 App 和租户；`credential:record:*` 对应的单项权限 |
| App 凭据 | `/api/v1/app-credentials` | ADMIN 租户的当前 App；`credential:app-record:*` 对应的单项权限 |
| 平台全局凭据 | `/api/v1/platform-credentials` | ADMIN 租户及 `SUPER_ADMIN`；使用 `credential:platform-record` 权限资源和显式 GLOBAL 归属 |
| 外部站点账号 | `/api/v1/external-site-accounts` | 当前 App 和租户；`external-automation:account:read` 与实际账号归属校验 |

各记录资源的 `read` 只读取安全元数据；创建/改名、整体替换材料、启用停用、永久撤销分别使用 `write`、`rotate`、`disable`、`revoke`。管理 API 校验对应资源的 ALL 数据范围。材料绑定、使用权限按归属分别登记为 `credential:binding:write`、`credential:material:use`，以及 `app-binding`/`app-material` 和 `platform-binding`/`platform-material` 的相应动作。OAuth 仅支持租户凭据；授权/撤销使用 `credential:oauth:authorize`，配置私网 Token 端点另需 `credential:oauth:private-network`。

这些权限以显式 GLOBAL 能力目录注册，不自动授予任何角色，也不允许 API Key 调用管理入口。后端重新核对真实会话与当前 IAM 权限，App 和租户从会话取得；平台归属由专用 API 指定。请求不能覆盖归属和操作主体。通用绑定 POST 只接受已注册 OAuth 客户端的 TLS 用途；HTTP 和外部账号通过各自保存 API 原子更新凭据引用与绑定代次。消费者所属的绑定在对应资源中修改或解除。

## 材料与版本

支持用户名密码、Bearer Token、API Key、OAuth2 客户端、客户端证书、签名密钥、AES-256-GCM 密钥、AWS Access Key、云服务 Access Key 和 RocketMQ ACL。创建时使用对应字段；不接受用户编写任意秘密 JSON。PKCS12 使用 Base64，PEM 证书和私钥分别输入；证书与私钥匹配和有效期由后端验证。签名类型和 OAuth 客户端认证方式必须与使用策略一致。

云服务 Access Key 需选择 ALIYUN、TENCENT、VOLCENGINE 或 HUAWEI。使用临时材料时，必须同时输入 STS Session Token 和签发方给出的到期时间。记录可另设更早的到期时间。整体替换沿用原厂商，厂商和有效到期时间可在详情中查看。RocketMQ ACL 使用单独的 Access Key 和 Secret Key。HTTP 端点的 SigV4 继续使用 AWS Access Key。

读取 API 不返回秘密或密文。名称修改不提交材料；“整体替换材料”生成新版本，采用当前 CAS 防止覆盖并发修改。停用可恢复，永久撤销是终态。输入仅留在当前表单，失败可重试，关闭、切换对象/会话或材料类型后清理，不写浏览器存储。

## HTTP 与外部账号引用

HTTP 端点分别选择认证凭据和可选 mTLS 证书，按认证方式配置 API Header、签名内容、AWS 区域/服务或 OAuth Scope/Audience。授权码模式必须指定授权连接。服务端校验真实消费者、类型、当前状态、目标 origin、策略代次与使用权限。

外部账号继续维护站点、归属、登录显示信息和站点参数，通过租户凭据引用取代账号内长期密文。凭据详情只向具备实际账号读取权限的会话显示站点引用；直达账号时再次使用站点业务 API 校验。只有站点读取和验证权限的人员可以查询并验证已绑定账号；新增及换绑仍需原有凭据选择和绑定权限。运营方须在 `saasforge.external-automation.credentials.sites` 显式登记已注册的 `app-code`、`site-code`、`origin` 及允许的 `modes`；OAuth 站点可另声明 `scopes` 与 `audience`。账号状态和当前身份验证分别展示：凭据轮换或换绑后，需重新验证新身份。

## OAuth 配置与授权连接

1. 创建 OAuth2 客户端材料，选择 `CLIENT_SECRET_BASIC`、`CLIENT_SECRET_POST`、`PRIVATE_KEY_JWT` 或授权码公共客户端的 `NONE`。
2. 在详情的 OAuth2 页保存客户端配置、受控 HTTPS 端点、允许的 Scope/Audience 及 Token 策略。授权码回调地址由服务端基于真实 registration ID 和配置的公开 HTTPS origin 生成；将返回的精确地址登记在提供方。
3. Client Credentials 在真实用途请求中自动获取 Token。授权码模式创建明确命名的连接，再从该连接开始授权。授权页面被浏览器拦截时，可点击页面保留的“打开授权页面”链接。
4. 授权完成后原页面查询安全状态；提供方返回、浏览器双 Cookie 证明、原始会话/权限和当前配置均通过后，后台才执行交换。`SUCCEEDED`、失败或过期后停止轮询。授权状态更新不会覆盖尚未保存的公开配置。提供方不返回 Refresh Token 时，在现有 Access Token 硬过期前仍可使用，全部可用 Token 过期后连接转为需重新授权。
5. 连接 READY 后在 HTTP 或外部账号选择该连接；自动刷新由连接唯一的 Refresh Grant 围栏串行处理。需要重新授权时显式重新开始；UNKNOWN 的代码交换/刷新不会自动重发。明确的 scope/target 请求拒绝保留已知刷新族及其他消费者缓存，该错误配置再次请求时直接拒绝，须先修正配置。

配置变更使旧消费者绑定和授权家族失效，需重新绑定和授权。在途原生操作期间拒绝配置变更。Token 端点 mTLS 先为已注册客户端建立精确用途的证书绑定，再保存该绑定 ID；撤销端点跨 origin 时需单独建立同一证书的撤销用途绑定。启用证书绑定 Token 时，资源端还必须选择匹配的证书身份。

授权回调部署要求及日志清理见[已批准设计](../superpowers/specs/2026-11-06-generic-credential-capability-design.md)；材料销毁、密文重包与根密钥退役见[材料生命周期](credential-material-lifecycle.md)。凭据秘密不支持法律保留，控制台不提供其 Hold 操作。

## 初始化与已有材料

新部署使用[空库初始化](../scope/database-initialization.md)，然后在控制台登记材料、选择用途并授权。确需使用已准备的现有配置或材料时，按支持的消费者批次执行[离线采用](credential-upgrade.md)。
