# SaaSForge Admin Web

React/TypeScript 管理后台宿主，负责登录、会话、IAM、权限和共享平台控制台接入。新增业务页面由宿主或独立业务前端拥有。

## 运行与验证

在 admin-web 目录运行：

```bash
corepack pnpm install
corepack pnpm start
corepack pnpm lint
corepack pnpm typecheck
corepack pnpm test
corepack pnpm build
```

仓库根目录可运行 `scripts/start-admin-web.sh`。本地默认地址 `http://127.0.0.1:15173/`，`APP_ENV_FILE` 可指定与后端相同的环境文件，显式环境变量优先；监听端口冲突会失败。Vite 代理 `/api/v1/**` 到配置后端，默认 `http://127.0.0.1:19080`。

依赖版本和脚本以 [package.json](./package.json) 为准。pnpm-workspace.yaml 位于本应用目录内，用于本应用安装策略；平台包通过 Vite/TypeScript alias 接入。共享包测试也需使用宿主测试配置运行，不能只用 `pnpm test` 的宿主目录范围代替。

## 代码与包边界

```text
src/app/       入口、Provider、路由
src/pages/     页面组合
src/features/  用例与交互
src/entities/  稳定对象模型
src/shared/    API、UI、hooks、工具
../packages/platform-console/  可复用的平台能力
```

页面不手写 URL，API 和 DTO 在 shared/api 集中维护。规划中的 api-client/shared-types/ui 尚未创建；未来稳定后再生成或提取。共享平台包不 import 宿主源码，宿主只注入公开会话、品牌和导航契约。

## 认证与导航

认证请求使用注册 clientCode，当前宿主使用初始化基线中显式注册的 `platform-admin-web`，所属 App 为 `platform`（Platform Console）。新入口通过 `VITE_AUTH_CLIENT_CODE` 配置自己的注册客户端。单租户直接建立会话，多租户完成专用选择动作后建立；普通请求只附加凭据，不发送 App/Tenant 覆盖值。

权限菜单、按钮和数据范围以后端为事实源。切换租户换发 Token，暂停新请求并丢弃旧会话在途响应；同浏览器标签页同步会话。后端始终执行资源授权，前端权限只控制展示。

新增页面同步菜单、路由权限、API、测试，并处理加载、空态、错误、无权限、重复提交和清晰的返回出口。敏感正文和凭据不进入 URL、普通日志或持久化缓存。完整规范见 [前端编码范围](../docs/scope/frontend-coding-scope.md)。
