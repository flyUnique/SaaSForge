# 外部自动化本地函数

本目录启动外部自动化云函数，供本地联调。具体外部站点适配由后续业务模块注册，脚手架只保留 `mock` 站点。

## 本地云函数服务

默认使用 `functions/external-automation/config/env/.env.local`，并监听 `9000` 端口：

```bash
scripts/external-automation/start-local-function.sh
```

指定环境文件或端口：

```bash
scripts/external-automation/start-local-function.sh --env-file /secure/path/external-automation.env --port 9100
```

调试模式会强制 `EXTERNAL_AUTOMATION_LOG_LEVEL=DEBUG`，并通过 `debugpy` 暴露本地 attach 端口。`debugpy` 只需要安装在本地 Python 环境中，不加入云函数运行依赖：

```bash
python3 -m pip install debugpy
scripts/external-automation/start-local-function.sh --debug
```

需要先挂上 IDE 断点再启动函数逻辑时：

```bash
scripts/external-automation/start-local-function.sh --debug --debug-wait
```

默认调试地址是 `127.0.0.1:5678`，可通过 `--debug-host` 和 `--debug-port` 覆盖。

## 异步运行时

函数端开启异步执行时需要这些配置，否则 ASYNC envelope 会返回 `ASYNC_INVOCATION_UNAVAILABLE`：

| 变量 | 说明 |
|---|---|
| `EXTERNAL_AUTOMATION_ASYNC_ENABLED=true` | 启用事件式异步执行和写回。 |
| `EXTERNAL_AUTOMATION_RECEIPT_STORE` | receipt store 类型，默认 `redis`；本地单进程手工测试可显式设置为 `inmemory`。 |
| `EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL` | `RECEIPT_STORE=redis` 时必填，用于重复事件去重和写回续传。 |
| `EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS` | 可选覆盖，默认 `7200`。 |
| `EXTERNAL_AUTOMATION_RECEIPT_IN_PROGRESS_LEASE_SECONDS` | 可选覆盖，默认 `300`。 |
| `EXTERNAL_AUTOMATION_WRITEBACK_CONNECT_TIMEOUT_SECONDS` | 可选覆盖，默认 `2`。 |
| `EXTERNAL_AUTOMATION_WRITEBACK_TOTAL_TIMEOUT_SECONDS` | 可选覆盖，默认 `5`。 |
| `EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES` | 可选覆盖，默认 `2`。 |

本地不想启动 Redis 时：

```bash
export EXTERNAL_AUTOMATION_ASYNC_ENABLED=true
export EXTERNAL_AUTOMATION_RECEIPT_STORE=inmemory
```

`inmemory` 只适合本地单进程手工测试。生产、云厂商异步调用和接近真实的联调使用默认 `redis`。

## 当前凭据协议

当前后端与函数使用 V3 加密租约，完整身份为 credentialId/materialVersion/accountBindingGeneration，所有内部 ID 与计数在 wire 中使用规范十进制字符串。结果由框架回传同一身份；旧 V2 租约与缺少身份的旧回执不执行。升级窗口、旧执行排空与导入步骤见[凭据升级手册](../../docs/security/credential-upgrade.md)。
