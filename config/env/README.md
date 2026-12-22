# Environment Files

Create editable files from the committed templates:

```bash
scripts/local-test-service.sh --env local env-init
scripts/local-test-service.sh --env test env-init
scripts/local-test-service.sh --env prod env-init
```

Edit `.env.local`, `.env.test`, or `.env.prod`, then restart the matching environment. Git tracks the `.example` templates and ignores the editable files. For existing files or deployed Secrets, apply the [variable migration table](../../docs/scope/environment-variables.md#更新已有环境文件) before restarting.

See [SaaSForge 多环境变量配置](../../docs/scope/environment-variables.md) for variable descriptions, precedence, security rules, and email configuration.
