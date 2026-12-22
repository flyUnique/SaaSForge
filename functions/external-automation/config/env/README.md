# External Automation Environment Files

Copy one committed template to a local runtime file:

```bash
cp functions/external-automation/config/env/.env.local.example functions/external-automation/config/env/.env.local
```

Actual `.env.local`, `.env.test`, and `.env.prod` files are ignored by Git. Do not commit real transport encryption keys, Redis credentials, LLM API keys, or external-site credentials.

Select an environment:

```bash
scripts/external-automation/start-local-function.sh --env local
```

Use a custom file:

```bash
scripts/external-automation/start-local-function.sh --env-file /secure/path/external-automation.env
```

Runtime environment variables injected by the shell, CI, or cloud platform override values from env files.

## Cloud runtime entrypoints

The same container serves all supported cloud-function entrypoints:

| Provider/runtime | Port | Entrypoints |
|---|---:|---|
| Local and direct HTTP | `9000` by default | `POST /invoke` |
| Alibaba Cloud Function Compute custom container | `9000` | `POST /invoke`, `POST /initialize` |
| Tencent Cloud SCF WebServer event function | `9000` | `POST /event-invoke`; extracts the SaaSForge invocation envelope from the vendor event `body` field |
| Huawei FunctionGraph custom image event function | `8000` | `POST /invoke`, `POST /init` |

Build the default image for Alibaba Cloud, Tencent Cloud, local direct HTTP, and most
tests:

```bash
docker build --platform linux/amd64 \
  -t registry.example.invalid/saasforge/external-automation:dev \
  functions/external-automation
```

Build a Huawei FunctionGraph image with the required container port:

```bash
docker build --platform linux/amd64 \
  --build-arg FUNCTION_PORT=8000 \
  -t registry.example.invalid/saasforge/external-automation:huawei-dev \
  functions/external-automation
```

For Huawei deployments also set `PORT=8000` in the platform environment. Do not
publish the direct HTTP endpoint to the public Internet; expose it only through a
cloud function runtime, private network, or a controlled internal gateway.

## Variables

| Variable | Required when | Description |
|---|---|---|
| `HOST` | Always | HTTP bind address. Keep `0.0.0.0` in cloud containers. |
| `PORT` | Always | Runtime port. Use `9000` for Alibaba Cloud/Tencent/direct HTTP and `8000` for Huawei FunctionGraph. |
| `EXTERNAL_AUTOMATION_LOG_LEVEL` | Optional | JSON log level: `DEBUG`, `INFO`, `WARNING`, `ERROR`, or `CRITICAL`. |
| `EXTERNAL_AUTOMATION_FUNCTION_TRANSPORT_ENCRYPTION_KEY` | Always | Base64-encoded 32-byte credential lease transport key. Must match the Java backend. |
| `EXTERNAL_AUTOMATION_REPLAY_REDIS_ENABLED` | Optional | Enables Redis-backed nonce replay protection for synchronous execution requests inside invocation envelopes. |
| `EXTERNAL_AUTOMATION_REPLAY_REDIS_URL` | Replay Redis enabled | Redis URL for nonce replay checks. Required when replay Redis is enabled. |
| `EXTERNAL_AUTOMATION_ASYNC_ENABLED` | Optional | Enables event-style async invocation handling and async-job writeback. Defaults to `false`. |
| `EXTERNAL_AUTOMATION_RECEIPT_STORE` | Async enabled | Receipt store type. Defaults to `redis`; set `inmemory` only for local single-process manual tests. |
| `EXTERNAL_AUTOMATION_RECEIPT_REDIS_URL` | Async enabled with Redis store | Redis URL for execution receipt state. Shared by all function instances of the same environment. |
| `EXTERNAL_AUTOMATION_RECEIPT_KEY_PREFIX` | Async enabled | Redis key prefix for receipts. Use environment-specific prefixes. |
| `EXTERNAL_AUTOMATION_RECEIPT_TTL_SECONDS` | Optional | Receipt TTL; defaults to `7200` and must cover the in-progress lease plus all writeback retries. |
| `EXTERNAL_AUTOMATION_RECEIPT_IN_PROGRESS_LEASE_SECONDS` | Optional | Short lease used while one instance is executing an accepted event. Defaults to `300`. |
| `EXTERNAL_AUTOMATION_WRITEBACK_CONNECT_TIMEOUT_SECONDS` | Optional | HTTP connect timeout for async-job writeback. Defaults to `2`. |
| `EXTERNAL_AUTOMATION_WRITEBACK_TOTAL_TIMEOUT_SECONDS` | Optional | Per-attempt total timeout for async-job writeback. Defaults to `5`. |
| `EXTERNAL_AUTOMATION_WRITEBACK_MAX_RETRIES` | Optional | Retry count for transient async-job writeback failures. Defaults to `2`. |
| `EXTERNAL_AUTOMATION_LLM_BASE_URL` | LLM CAPTCHA solver enabled | OpenAI-compatible base URL. Leave empty to keep CAPTCHA solving disabled. |
| `EXTERNAL_AUTOMATION_LLM_API_KEY` | LLM CAPTCHA solver enabled | LLM API key. Sensitive. |
| `EXTERNAL_AUTOMATION_LLM_MODEL` | LLM CAPTCHA solver enabled | Model name. |
| `EXTERNAL_AUTOMATION_LLM_TIMEOUT_SECONDS` | Optional | LLM request timeout. |
| `AI_FUNCTION_LLM_BASE_URL` | `ai.chat-completion` enabled | OpenAI-compatible HTTP(S) base URL for AI use-case inference. Prefer HTTPS outside private test networks. Do not reuse captcha LLM variables. |
| `AI_FUNCTION_LLM_API_KEY` | `ai.chat-completion` enabled | AI inference API key. Sensitive. |
| `AI_FUNCTION_LLM_TIMEOUT_SECONDS` | Optional | AI inference timeout. Defaults to `50`. |
| `AI_FUNCTION_LLM_TRUST_ENV` | Optional | Whether the AI inference HTTP client reads proxy and other settings from process environment. Defaults to `true`; set `false` for local gateways that must bypass host proxies. |
| `AI_FUNCTION_ALLOWED_MODELS` | Optional | Comma-separated model allowlist; empty means no extra restriction. |

Async mode writes back only through the existing SaaSForge async-job APIs:

- `PATCH /api/v1/async-jobs/{jobId}/progress`
- `PUT /api/v1/async-jobs/{jobId}/steps/{stepName}/result`
- `PUT /api/v1/async-jobs/{jobId}/result`

There is no separate cloud-function callback API and no separate invocation table.
The writeback token is task scoped and is supplied inside the invocation envelope by
the Java backend; it must never be configured as a static environment variable.

Progress and step writebacks are best-effort status reports. The function runtime
encapsulates them behind the invocation progress reporter and logs writeback
failures without failing the main execution or the final result writeback.
Each progress/step report has a short best-effort timeout of 0.5 seconds by
default, so a slow status report is abandoned instead of holding the main flow.
The final result writeback remains strict: transient failures are retried and,
after retry exhaustion, the receipt remains pending for provider redelivery.

For local manual tests, an ASYNC invocation envelope may omit `writeback`. In that
mode the function executes and returns `COMPLETED_NO_WRITEBACK` or
`FAILED_NO_WRITEBACK` directly to the provider/test client, and no async-job API is
called. Java backend generated ASYNC invocations still require writeback
configuration so real async jobs are not left without a state update path.

## Logs

The function writes one JSON log object per line to standard output. Set
`EXTERNAL_AUTOMATION_LOG_LEVEL` to `DEBUG`, `INFO`, `WARNING`,
`ERROR`, or `CRITICAL`; the default is `INFO`.

Logs include only operational metadata such as the job ID, site and operation,
outcome, duration, result count, and error type. They never include request or
response bodies, credential leases, passwords, cookies, API keys, CAPTCHA
images or text, writeback tokens, or identity document data.
